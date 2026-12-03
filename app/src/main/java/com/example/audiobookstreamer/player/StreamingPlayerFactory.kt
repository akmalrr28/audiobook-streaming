package com.example.audiobookstreamer.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.audiobookstreamer.data.model.WebDavSettings
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Builds ExoPlayer instances backed by [CacheDataSource] (LRU [SimpleCache]) + [OkHttpDataSource],
 * long-forward [DefaultLoadControl], exponential-backoff retry policy, wake lock, and audio focus.
 */
object StreamingPlayerFactory {

    @OptIn(UnstableApi::class)
    fun create(
        context: Context,
        settingsProvider: () -> WebDavSettings,
        mediaCacheManager: MediaCacheManager,
        maxCacheSizeMb: Int,
        onRangeDiagnostics: (RangeDiagnostics) -> Unit,
        onTransientLoadError: (attempt: Int, delayMs: Long) -> Unit
    ): ExoPlayer {
        val okHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(BasicAuthInterceptor(settingsProvider))
            .addNetworkInterceptor(RangeTrackingInterceptor(onDiagnosticsUpdated = onRangeDiagnostics))
            .build()

        val httpDataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
        val cache = mediaCacheManager.getOrCreateCache(maxCacheSizeMb)
        val cacheDataSourceFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(httpDataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val loadErrorPolicy = AudiobookLoadErrorHandlingPolicy(
            onTransientError = onTransientLoadError
        )

        val mediaSourceFactory = DefaultMediaSourceFactory(context)
            .setDataSourceFactory(cacheDataSourceFactory)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                CacheConfig.MIN_BUFFER_MS,
                CacheConfig.MAX_BUFFER_MS,
                CacheConfig.BUFFER_FOR_PLAYBACK_MS,
                CacheConfig.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
            )
            .setTargetBufferBytes(CacheConfig.TARGET_BUFFER_BYTES)
            .setPrioritizeTimeOverSizeThresholds(false)
            .setBackBuffer(CacheConfig.BACK_BUFFER_MS, true)
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
    }
}
