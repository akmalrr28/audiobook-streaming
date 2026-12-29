package com.example.audiobookstreamer.player.lazymp4

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.example.audiobookstreamer.data.model.BookChapter
import com.example.audiobookstreamer.data.model.SupportedAudioFormats

/**
 * [MediaSource.Factory] that routes `.m4b`/`.m4a`/`.mp4` HTTP(S) items through
 * [LazyM4bMediaSource] for fast cloud-only cold start while automatically falling back to
 * [fallbackFactory] (`DefaultMediaSourceFactory` + `Mp4Extractor`) for any unsupported format.
 */
@OptIn(UnstableApi::class)
class LazyM4bMediaSourceFactory(
    private val dataSourceFactory: DataSource.Factory,
    private val fallbackFactory: DefaultMediaSourceFactory,
    private val localFactory: DefaultMediaSourceFactory,
    private var loadErrorHandlingPolicy: LoadErrorHandlingPolicy,
    private val shouldLoadChapters: (bookId: String) -> Boolean,
    private val onChaptersLoaded: (bookId: String, chapters: List<BookChapter>) -> Unit,
    private val headerCache: LazyMp4HeaderCache? = null,
    private val onBackgroundMetadataHook: ((bookId: String, header: LazyMp4Header, reader: ByteRangeReader) -> Unit)? = null,
    private val cancellableCallFactory: CancellableCallFactory? = null
) : MediaSource.Factory {

    override fun setDrmSessionManagerProvider(
        drmSessionManagerProvider: DrmSessionManagerProvider
    ): MediaSource.Factory {
        fallbackFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
        localFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(
        loadErrorHandlingPolicy: LoadErrorHandlingPolicy
    ): MediaSource.Factory {
        this.loadErrorHandlingPolicy = loadErrorHandlingPolicy
        fallbackFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        localFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        return this
    }

    override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_OTHER)

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val uri = mediaItem.localConfiguration?.uri ?: return fallbackFactory.createMediaSource(mediaItem)
        val scheme = uri.scheme?.lowercase()
        if (scheme == "file" || scheme == "content") {
            return localFactory.createMediaSource(mediaItem)
        }

        val fallbackSource = fallbackFactory.createMediaSource(mediaItem)
        val path = uri.encodedPath?.lowercase().orEmpty()
        val isHttpMp4 = (scheme == "http" || scheme == "https") &&
            SupportedAudioFormats.isMp4Container(path)

        if (!isHttpMp4) {
            return fallbackSource
        }

        return LazyM4bMediaSource(
            mediaItem = mediaItem,
            dataSourceFactory = dataSourceFactory,
            fallbackMediaSource = fallbackSource,
            loadErrorHandlingPolicy = loadErrorHandlingPolicy,
            shouldLoadChapters = shouldLoadChapters,
            onChaptersLoaded = onChaptersLoaded,
            headerCache = headerCache,
            onBackgroundMetadataHook = onBackgroundMetadataHook,
            cancellableCallFactory = cancellableCallFactory
        )
    }
}
