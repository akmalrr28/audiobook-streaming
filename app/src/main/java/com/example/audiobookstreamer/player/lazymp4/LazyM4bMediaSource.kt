package com.example.audiobookstreamer.player.lazymp4

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.Loader
import com.example.audiobookstreamer.data.model.BookChapter
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * [CompositeMediaSource] that probes an unmodified `.m4b` using bounded HTTP Range reads
 * (~64–128 KB instead of downloading the entire 4–15 MB `moov` atom).
 *
 * - If the file is a standard AAC `.m4b`, serves [LazyM4bMediaPeriod] immediately and loads
 *   embedded chapters asynchronously AFTER the first audio frame is queued.
 * - If the file is unsupported (non-AAC, fragmented MP4, complex edit list, etc.), transparently
 *   delegates to [fallbackMediaSource] (standard Media3 `Mp4Extractor`).
 */
@OptIn(UnstableApi::class)
class LazyM4bMediaSource(
    private val mediaItem: MediaItem,
    private val dataSourceFactory: DataSource.Factory,
    private val fallbackMediaSource: MediaSource,
    private val loadErrorHandlingPolicy: LoadErrorHandlingPolicy,
    private val shouldLoadChapters: (bookId: String) -> Boolean,
    private val onChaptersLoaded: (bookId: String, chapters: List<BookChapter>) -> Unit,
    private val headerCache: LazyMp4HeaderCache? = null,
    private val onBackgroundMetadataHook: ((bookId: String, header: LazyMp4Header, reader: ByteRangeReader) -> Unit)? = null,
    private val cancellableCallFactory: CancellableCallFactory? = null
) : CompositeMediaSource<Int>() {

    private val uri: Uri = requireNotNull(mediaItem.localConfiguration?.uri) {
        "LazyM4bMediaSource requires a MediaItem with a URI"
    }
    private val bookId: String = mediaItem.mediaId.ifBlank { uri.toString() }

    private var probeLoader: Loader? = null
    private var pagedReader: PagedByteRangeReader? = null
    private var sampleIndex: LazyMp4SampleIndex? = null
    private var usingFallback: Boolean = false
    private var fatalProbeError: IOException? = null

    private var chapterExecutor: ExecutorService? = null
    private var chapterFuture: Future<*>? = null
    @Volatile
    private var chapterLoadTriggered: Boolean = false
    @Volatile
    private var needsBackgroundChapterLoad: Boolean = false

    override fun getMediaItem(): MediaItem = mediaItem

    override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
        super.prepareSourceInternal(mediaTransferListener)
        usingFallback = false
        fatalProbeError = null
        sampleIndex = null
        chapterLoadTriggered = false
        needsBackgroundChapterLoad = false

        val cacheKey = bookId.takeIf { it != uri.toString() }
        val rawReader = DataSourceByteRangeReader(dataSourceFactory, uri, cacheKey = cacheKey)
        val reader = PagedByteRangeReader(rawReader)
        pagedReader = reader

        // Instant zero-RTT path when this book's MP4 header + stco index is already cached on disk.
        val cachedHeader = headerCache?.get(bookId)
        if (cachedHeader != null) {
            onHeaderReady(
                header = cachedHeader,
                reader = reader,
                loadDurationMs = 0L,
                fromPersistentCache = true
            )
            return
        }

        val loader = Loader("LazyM4bHeaderProbe")
        probeLoader = loader
        loader.startLoading(
            HeaderProbeLoadable(reader, cancellableCallFactory),
            probeCallback,
            loadErrorHandlingPolicy.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA)
        )
    }

    override fun maybeThrowSourceInfoRefreshError() {
        if (usingFallback) {
            super.maybeThrowSourceInfoRefreshError()
            return
        }
        fatalProbeError?.let { throw it }
        probeLoader?.maybeThrowError()
    }

    override fun onChildSourceInfoRefreshed(
        childSourceId: Int,
        mediaSource: MediaSource,
        newTimeline: Timeline
    ) {
        refreshSourceInfo(newTimeline)
    }

    override fun createPeriod(
        id: MediaSource.MediaPeriodId,
        allocator: Allocator,
        startPositionUs: Long
    ): MediaPeriod {
        if (usingFallback) {
            return fallbackMediaSource.createPeriod(id, allocator, startPositionUs)
        }
        val index = requireNotNull(sampleIndex) {
            "createPeriod called before lazy header probe completed"
        }
        return LazyM4bMediaPeriod(
            uri = uri,
            dataSourceFactory = dataSourceFactory,
            sampleIndex = index,
            loadErrorHandlingPolicy = loadErrorHandlingPolicy,
            allocator = allocator,
            onFirstAudioFrameQueued = ::triggerBackgroundChapterLoadIfNeeded,
            cancellableCallFactory = cancellableCallFactory,
            cacheKey = bookId.takeIf { it != uri.toString() }
        )
    }

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        if (mediaPeriod is LazyM4bMediaPeriod) {
            mediaPeriod.release()
        } else {
            fallbackMediaSource.releasePeriod(mediaPeriod)
        }
    }

    override fun releaseSourceInternal() {
        chapterFuture?.cancel(true)
        chapterFuture = null
        chapterExecutor?.shutdownNow()
        chapterExecutor = null
        probeLoader?.release()
        probeLoader = null
        sampleIndex = null
        pagedReader = null
        super.releaseSourceInternal()
    }

    private val probeCallback = object : Loader.Callback<HeaderProbeLoadable> {
        override fun onLoadCompleted(
            loadable: HeaderProbeLoadable,
            elapsedRealtimeMs: Long,
            loadDurationMs: Long
        ) {
            val header = loadable.parsedHeader
            val reader = pagedReader
            if (header == null || reader == null) {
                activateFallback(loadable.unsupportedReason ?: "Header probe produced no result")
                return
            }

            headerCache?.put(bookId, header)
            onHeaderReady(
                header = header,
                reader = reader,
                loadDurationMs = loadDurationMs,
                fromPersistentCache = false
            )
        }

        override fun onLoadCanceled(
            loadable: HeaderProbeLoadable,
            elapsedRealtimeMs: Long,
            loadDurationMs: Long,
            released: Boolean
        ) {
            // Nothing to do when released/canceled.
        }

        override fun onLoadError(
            loadable: HeaderProbeLoadable,
            elapsedRealtimeMs: Long,
            loadDurationMs: Long,
            error: IOException,
            errorCount: Int
        ): Loader.LoadErrorAction {
            val loadEventInfo = LoadEventInfo(
                LoadEventInfo.getNewId(),
                DataSpec(uri),
                uri,
                emptyMap(),
                elapsedRealtimeMs,
                loadDurationMs,
                0L
            )
            val mediaLoadData = MediaLoadData(C.DATA_TYPE_MEDIA)
            val retryDelayMs = loadErrorHandlingPolicy.getRetryDelayMsFor(
                LoadErrorHandlingPolicy.LoadErrorInfo(loadEventInfo, mediaLoadData, error, errorCount)
            )
            if (retryDelayMs == C.TIME_UNSET) {
                fatalProbeError = error
                return Loader.DONT_RETRY_FATAL
            }
            return Loader.createRetryAction(/* resetErrorCount= */ false, retryDelayMs)
        }
    }

    private fun onHeaderReady(
        header: LazyMp4Header,
        reader: PagedByteRangeReader,
        loadDurationMs: Long,
        fromPersistentCache: Boolean
    ) {
        sampleIndex = LazyMp4SampleIndex(header = header, reader = reader)
        needsBackgroundChapterLoad = shouldLoadChapters(bookId)
        val sourceLabel = if (fromPersistentCache) "disk-cache" else "remote"
        Log.i(
            TAG,
            "Lazy M4B ready in ${loadDurationMs}ms [$sourceLabel] " +
                "(dur=${header.durationUs / 1_000_000L}s, samples=${header.audioTrack.sampleCount}, " +
                "chunks=${header.audioTrack.chunkCount}, moov=${header.moovBox.size}B)"
        )

        val timeline = SinglePeriodTimeline(
            /* durationUs= */ header.durationUs,
            /* isSeekable= */ true,
            /* isDynamic= */ false,
            /* useLiveConfiguration= */ false,
            /* manifest= */ null,
            /* mediaItem= */ mediaItem
        )
        refreshSourceInfo(timeline)
    }

    private fun activateFallback(reason: String) {
        if (usingFallback) return
        usingFallback = true
        Log.i(TAG, "Falling back to standard Mp4Extractor: $reason")
        prepareChildSource(CHILD_FALLBACK, fallbackMediaSource)
    }

    private fun triggerBackgroundChapterLoadIfNeeded() {
        if (chapterLoadTriggered) return
        chapterLoadTriggered = true

        val index = sampleIndex ?: return
        val reader = pagedReader ?: return
        val hasHook = onBackgroundMetadataHook != null
        if (!needsBackgroundChapterLoad && !hasHook) {
            Log.d(TAG, "Skipping remote chapter fetch (chapters already cached in Room)")
            return
        }

        val executor = chapterExecutor ?: Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "LazyM4bMetadata").apply { isDaemon = true }
        }.also { chapterExecutor = it }

        chapterFuture = executor.submit {
            if (needsBackgroundChapterLoad) {
                runCatching {
                    LazyMp4ChapterLoader.loadChapters(index.header, reader)
                }.onSuccess { chapters ->
                    Log.i(TAG, "Background lazy chapter load complete (${chapters.size} chapters)")
                    onChaptersLoaded(bookId, chapters)
                }.onFailure { err ->
                    Log.w(TAG, "Background lazy chapter load failed: ${err.javaClass.simpleName}: ${err.message}")
                }
            }
            onBackgroundMetadataHook?.let { hook ->
                runCatching { hook(bookId, index.header, reader) }
            }
        }
    }

    internal class HeaderProbeLoadable(
        private val reader: ByteRangeReader,
        private val cancellableCallFactory: CancellableCallFactory? = null
    ) : Loader.Loadable {

        private val cancelToken = CallCancellationToken()

        @Volatile
        private var canceled: Boolean = false

        @Volatile
        var parsedHeader: LazyMp4Header? = null
            private set

        @Volatile
        var unsupportedReason: String? = null
            private set

        override fun cancelLoad() {
            canceled = true
            cancelToken.cancel()
        }

        @Throws(IOException::class)
        override fun load() {
            val factory = cancellableCallFactory
            if (factory != null) {
                factory.withToken(cancelToken) { loadInternal() }
            } else {
                loadInternal()
            }
        }

        @Throws(IOException::class)
        private fun loadInternal() {
            if (canceled) return
            try {
                parsedHeader = LazyMp4HeaderParser.parse(reader)
            } catch (unsupported: UnsupportedLazyMp4Exception) {
                unsupportedReason = unsupported.message
            }
        }
    }

    private companion object {
        const val TAG = "LazyM4bSource"
        const val CHILD_FALLBACK = 0
    }
}
