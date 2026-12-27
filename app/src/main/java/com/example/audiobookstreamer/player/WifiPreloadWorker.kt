package com.example.audiobookstreamer.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.audiobookstreamer.AudiobookApplication
import com.example.audiobookstreamer.data.model.BookIdentity
import com.example.audiobookstreamer.data.progress.ResumePositionCalculator
import com.example.audiobookstreamer.data.webdav.WebDavNetworkPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Lightweight Wi-Fi-only [CoroutineWorker] that preloads the initial MP4 header (`moov`)
 * and a small audio window around the resume point of the most recently played audiobook
 * into the app's bounded [SimpleCache], then exits immediately.
 */
@OptIn(UnstableApi::class)
class WifiPreloadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as? AudiobookApplication ?: return@withContext Result.success()
        val settings = app.settingsRepository.settingsFlow.first()

        if (!settings.wifiPreloadEnabled || !settings.hasCredentials) {
            return@withContext Result.success()
        }

        if (isPlaybackBusy(app)) {
            Log.d(TAG, "Skipping Wi-Fi preload while playback is active")
            return@withContext Result.success()
        }

        val targetBook = app.progressRepository.observeLastPlayed().first()
            ?: return@withContext Result.success()
        val bookId = targetBook.bookId
        if (bookId.isBlank()) return@withContext Result.success()
        val accountId = BookIdentity.extractAccountId(bookId)
        val bookUrl = BookIdentity.extractRemoteUrl(bookId)

        val cache = app.mediaCacheManager.getOrCreateCache(settings.maxCacheSizeMb)
        val okHttpClient = WebDavNetworkPool.baseClient.newBuilder()
            .addInterceptor(BasicAuthInterceptor(settingsProvider = { settings }, defaultAccountIdProvider = { accountId }))
            .build()

        val cacheSinkFactory = CacheDataSink.Factory()
            .setCache(cache)
            .setFragmentSize(CacheConfig.CACHE_FRAGMENT_SIZE_BYTES)
            .setBufferSize(CacheConfig.CACHE_SINK_BUFFER_BYTES)

        val cacheDataSource = CacheDataSource.Factory()
            .setCache(cache)
            .setCacheWriteDataSinkFactory(cacheSinkFactory)
            .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(okHttpClient))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSourceForDownloading()

        try {
            val knownTotalBytes = ContentMetadata.getContentLength(cache.getContentMetadata(bookId))
            val headerRange = WifiPreloadPlanner.computeHeaderRange(knownTotalBytes)
            preloadRange(app, cacheDataSource, bookUrl, bookId, headerRange)

            if (isStopped || isPlaybackBusy(app)) {
                return@withContext Result.success()
            }

            val updatedTotalBytes = ContentMetadata.getContentLength(cache.getContentMetadata(bookId))
            val resumeMs = ResumePositionCalculator.computeResumePositionMs(
                savedPositionMs = targetBook.positionMs,
                durationMs = targetBook.durationMs.takeIf { it > 0L }
            )
            val resumeRange = WifiPreloadPlanner.computeResumeRange(
                totalFileBytes = updatedTotalBytes,
                resumePositionMs = resumeMs,
                durationMs = targetBook.durationMs
            )
            if (resumeRange != null) {
                preloadRange(app, cacheDataSource, bookUrl, bookId, resumeRange)
            }

            app.mediaCacheManager.refreshCacheSize()
            Log.i(TAG, "Wi-Fi preload complete for latest book (totalLen=$updatedTotalBytes)")
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.w(TAG, "Wi-Fi preload network/IO failure: ${e.javaClass.simpleName}")
            Result.retry()
        } catch (e: Exception) {
            Log.w(TAG, "Wi-Fi preload aborted: ${e.javaClass.simpleName}")
            Result.success()
        }
    }

    private fun preloadRange(
        app: AudiobookApplication,
        cacheDataSource: CacheDataSource,
        bookUrl: String,
        cacheKey: String,
        range: ByteRangePlan
    ) {
        if (range.lengthBytes <= 0L) return
        val dataSpec = DataSpec.Builder()
            .setUri(Uri.parse(bookUrl))
            .setKey(cacheKey)
            .setPosition(range.offsetBytes)
            .setLength(range.lengthBytes)
            .build()

        var writerRef: CacheWriter? = null
        val writer = CacheWriter(
            cacheDataSource,
            dataSpec,
            ByteArray(PRELOAD_BUFFER_SIZE)
        ) { _, _, _ ->
            if (isStopped || isPlaybackBusy(app)) {
                writerRef?.cancel()
            }
        }
        writerRef = writer
        writer.cache()
    }

    private fun isPlaybackBusy(app: AudiobookApplication): Boolean {
        val state = app.playbackStateStore.current
        return state.isPlaying ||
            state.status == PlaybackStatus.LOADING ||
            state.status == PlaybackStatus.BUFFERING ||
            state.status == PlaybackStatus.RECONNECTING
    }

    private companion object {
        const val TAG = "WifiPreloadWorker"
        const val PRELOAD_BUFFER_SIZE = 64 * 1024
    }
}
