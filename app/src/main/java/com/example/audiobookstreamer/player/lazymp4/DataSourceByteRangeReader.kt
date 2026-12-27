package com.example.audiobookstreamer.player.lazymp4

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import kotlin.math.min

/**
 * Media3 [DataSource]-backed [ByteRangeReader] that issues strictly bounded [DataSpec] requests
 * through `CacheDataSource` -> `OkHttpDataSource` so HTTP/1.1 sockets stay alive and every
 * fetched header/table page is automatically cached in `SimpleCache`.
 */
@OptIn(UnstableApi::class)
class DataSourceByteRangeReader(
    private val dataSourceFactory: DataSource.Factory,
    private val uri: Uri,
    private val cacheKey: String? = null
) : ByteRangeReader {

    @Volatile
    private var cachedTotalLength: Long = ByteRangeReader.UNKNOWN_LENGTH

    override val totalLength: Long
        get() = cachedTotalLength

    override fun readRange(offset: Long, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        val knownTotal = cachedTotalLength
        val clampedLength = if (knownTotal >= 0L) {
            min(length.toLong(), (knownTotal - offset).coerceAtLeast(0L))
        } else {
            length.toLong()
        }
        if (clampedLength <= 0L) return ByteArray(0)

        val dataSource = dataSourceFactory.createDataSource()
        val specBuilder = DataSpec.Builder()
            .setUri(uri)
            .setPosition(offset)
            .setLength(clampedLength)
        if (!cacheKey.isNullOrBlank()) {
            specBuilder.setKey(cacheKey)
        }
        val dataSpec = specBuilder.build()

        try {
            val openLength = dataSource.open(dataSpec)
            extractTotalLengthFromHeaders(dataSource, dataSpec, offset, openLength)

            val expectedSize = if (openLength != C.LENGTH_UNSET.toLong() && openLength >= 0L) {
                min(openLength, clampedLength).toInt()
            } else {
                clampedLength.toInt()
            }
            val buffer = ByteArray(expectedSize)
            var totalRead = 0
            while (totalRead < buffer.size) {
                val read = dataSource.read(buffer, totalRead, buffer.size - totalRead)
                if (read == C.RESULT_END_OF_INPUT) break
                if (read > 0) totalRead += read
            }
            return if (totalRead == buffer.size) buffer else buffer.copyOf(totalRead)
        } finally {
            runCatching { dataSource.close() }
        }
    }

    private fun extractTotalLengthFromHeaders(
        dataSource: DataSource,
        dataSpec: DataSpec,
        requestOffset: Long,
        openLength: Long
    ) {
        if (cachedTotalLength > 0L) return
        val headers = dataSource.responseHeaders
        val contentRange = headers.entries
            .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
            ?.value
            ?.firstOrNull()
        if (contentRange != null) {
            val slashIdx = contentRange.lastIndexOf('/')
            if (slashIdx >= 0 && slashIdx + 1 < contentRange.length) {
                val parsed = contentRange.substring(slashIdx + 1).trim().toLongOrNull()
                if (parsed != null && parsed > 0L) {
                    cachedTotalLength = parsed
                    return
                }
            }
        }
        if (dataSource is CacheDataSource) {
            val cacheKey = dataSource.cacheKeyFactory.buildCacheKey(dataSpec)
            val cachedLen = ContentMetadata.getContentLength(dataSource.cache.getContentMetadata(cacheKey))
            if (cachedLen > 0L) {
                cachedTotalLength = cachedLen
                return
            }
        }
        if (requestOffset == 0L && openLength > 0L && contentRange == null) {
            val contentLength = headers.entries
                .firstOrNull { it.key.equals("Content-Length", ignoreCase = true) }
                ?.value
                ?.firstOrNull()
                ?.trim()
                ?.toLongOrNull()
            if (contentLength != null && contentLength > openLength) {
                cachedTotalLength = contentLength
            }
        }
    }
}
