package com.example.audiobookstreamer.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import com.example.audiobookstreamer.data.model.BookChapter
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.webdav.WebDavNetworkPool
import com.example.audiobookstreamer.player.lazymp4.ByteRangeReader
import com.example.audiobookstreamer.player.lazymp4.CancellableCallFactory
import com.example.audiobookstreamer.player.lazymp4.LazyM4bMediaSourceFactory
import com.example.audiobookstreamer.player.lazymp4.LazyMp4Header
import com.example.audiobookstreamer.player.lazymp4.LazyMp4HeaderCache

/**
 * Builds ExoPlayer instances backed by [LazyM4bMediaSourceFactory] (cloud-only lazy MP4 reader
 * with automatic fallback to [Mp4Extractor]), [CacheDataSource] (tuned LRU [SimpleCache]) +
 * single-stream [OkHttpDataSource] sharing [WebDavNetworkPool] (HTTP/1.1 + persistent connections),
 * long-forward [DefaultLoadControl], exponential-backoff retry policy, wake lock, and audio focus.
 */
object StreamingPlayerFactory {

    @OptIn(UnstableApi::class)
    fun create(
        context: Context,
        settingsProvider: () -> WebDavSettings,
        mediaCacheManager: MediaCacheManager,
        transferTracker: NetworkTransferTracker,
        onRangeDiagnostics: (RangeDiagnostics) -> Unit,
        onTransientLoadError: (attempt: Int, delayMs: Long) -> Unit,
        shouldLoadLazyChapters: (bookId: String) -> Boolean,
        onLazyChaptersLoaded: (bookId: String, chapters: List<BookChapter>) -> Unit,
        headerCache: LazyMp4HeaderCache? = null,
        onLazyMetadataHook: ((bookId: String, header: LazyMp4Header, reader: ByteRangeReader) -> Unit)? = null
    ): ExoPlayer {
        val okHttpClient = WebDavNetworkPool.baseClient.newBuilder()
            .addInterceptor(BasicAuthInterceptor(settingsProvider))
            .addNetworkInterceptor(RangeTrackingInterceptor(onDiagnosticsUpdated = onRangeDiagnostics))
            .build()

        val cancellableCallFactory = CancellableCallFactory(okHttpClient)

        val httpDataSourceFactory = OkHttpDataSource.Factory(cancellableCallFactory)
            .setTransferListener(transferTracker)

        // Resolve live SimpleCache lazily on ExoPlayer's background Loader thread so Service.onCreate()
        // never blocks the Main Thread and clearAllCache()/reconfigureIfIdle() stay safe.
        val cacheDataSourceFactory = DataSource.Factory {
            val activeCache = mediaCacheManager.getOrCreateCache(settingsProvider().maxCacheSizeMb)
            val cacheSinkFactory = CacheDataSink.Factory()
                .setCache(activeCache)
                .setFragmentSize(CacheConfig.CACHE_FRAGMENT_SIZE_BYTES)
                .setBufferSize(CacheConfig.CACHE_SINK_BUFFER_BYTES)

            CacheDataSource.Factory()
                .setCache(activeCache)
                .setCacheWriteDataSinkFactory(cacheSinkFactory)
                .setUpstreamDataSourceFactory(httpDataSourceFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .createDataSource()
        }

        val loadErrorPolicy = AudiobookLoadErrorHandlingPolicy(
            onTransientError = onTransientLoadError
        )

        val extractorsFactory = DefaultExtractorsFactory()
            .setMp4ExtractorFlags(Mp4Extractor.FLAG_DISABLE_ARTWORK_METADATA)
            .setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING_ALWAYS)

        val fallbackMediaSourceFactory = DefaultMediaSourceFactory(context, extractorsFactory)
            .setDataSourceFactory(cacheDataSourceFactory)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)

        val mediaSourceFactory = LazyM4bMediaSourceFactory(
            dataSourceFactory = cacheDataSourceFactory,
            fallbackFactory = fallbackMediaSourceFactory,
            loadErrorHandlingPolicy = loadErrorPolicy,
            shouldLoadChapters = shouldLoadLazyChapters,
            onChaptersLoaded = onLazyChaptersLoaded,
            headerCache = headerCache,
            onBackgroundMetadataHook = onLazyMetadataHook,
            cancellableCallFactory = cancellableCallFactory
        )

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

        // Route decoded PCM as 32-bit float through Android's standard shared MIXER thread,
        // bypassing OEM direct_pcm / compress-offload-playback2 paths that deadlock audioserver
        // over Bluetooth A2DP + 2.4 GHz Wi-Fi on Qualcomm/ColorOS devices.
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(true)
                    .setEnableAudioTrackPlaybackParams(false)
                    .setAudioProcessorChain(MixerSafeAudioProcessorChain())
                    .setAudioOffloadSupportProvider { _, _ -> AudioOffloadSupport.DEFAULT_UNSUPPORTED }
                    .build()
            }
        }

        // Use WAKE_MODE_LOCAL (CPU PARTIAL_WAKE_LOCK) rather than WAKE_MODE_NETWORK so Android 10
        // Qualcomm/ColorOS devices do not hold deprecated WIFI_MODE_FULL_HIGH_PERF WifiLocks that
        // starve shared 2.4 GHz Bluetooth A2DP radio slots while AudiobookPlaybackService is
        // already running as a foreground MediaSessionService.
        return ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
    }
}
