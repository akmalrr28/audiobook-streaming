package com.example.audiobookstreamer.player.lazymp4

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import java.io.EOFException
import java.io.IOException
import kotlin.math.min

/**
 * Abstraction for bounded random-access byte reads over an MP4/M4B file.
 * Pure Kotlin contract so box parsing and sample indexing are 100% JVM unit-testable.
 */
interface ByteRangeReader {
    /** Total file length in bytes if known, or [UNKNOWN_LENGTH] (`-1L`). */
    val totalLength: Long

    /**
     * Reads up to [length] bytes starting at [offset].
     * Implementations MUST issue bounded reads (never open-ended streams) so HTTP/1.1 sockets
     * remain reusable in the connection pool.
     */
    @Throws(IOException::class)
    fun readRange(offset: Long, length: Int): ByteArray

    companion object {
        const val UNKNOWN_LENGTH: Long = -1L
    }
}

/**
 * Reads exact bytes or throws [EOFException] if fewer bytes than requested are available.
 */
@Throws(IOException::class)
fun ByteRangeReader.readFully(offset: Long, length: Int): ByteArray {
    if (length == 0) return ByteArray(0)
    val bytes = readRange(offset, length)
    if (bytes.size < length) {
        throw EOFException("Unexpected EOF at offset=$offset (wanted=$length, got=${bytes.size})")
    }
    return bytes
}

/**
 * Unaligned read-ahead span cache (default 64 KB spans, max 16 spans = ~1 MB RAM) wrapping a
 * [ByteRangeReader].
 *
 * Unlike fixed `0 mod 64KB` paging (which splits unaligned `stco`/`stsz` reads into 2 HTTP
 * requests), each cache miss fetches a bounded window starting directly at the requested `offset`
 * so `stco` + trailing chapter track + `udta` header are coalesced into ONE HTTP Range request.
 */
class PagedByteRangeReader(
    private val delegate: ByteRangeReader,
    val pageSizeBytes: Int = DEFAULT_PAGE_SIZE_BYTES,
    private val maxCachedPages: Int = DEFAULT_MAX_CACHED_PAGES
) : ByteRangeReader {

    private data class CachedSpan(
        val startOffset: Long,
        val bytes: ByteArray
    ) {
        val endOffset: Long get() = startOffset + bytes.size
    }

    // Most-recently-used spans kept at the end of the deque.
    private val spans = ArrayDeque<CachedSpan>(maxCachedPages + 1)

    override val totalLength: Long
        get() = delegate.totalLength

    /**
     * Reads [length] bytes starting at [offset] ONLY if already completely covered by an in-RAM
     * read-ahead span; returns `null` without issuing any network call otherwise.
     */
    @Synchronized
    fun readFromCacheOnly(offset: Long, length: Int): ByteArray? {
        if (length <= 0) return ByteArray(0)
        val span = findContainingSpanLocked(offset, length) ?: return null
        val relStart = (offset - span.startOffset).toInt()
        return span.bytes.copyOfRange(relStart, relStart + length)
    }

    /**
     * Issues a single exact bounded read directly to [delegate] when not already cached,
     * avoiding splitting a contiguous table read (e.g. a 64 KB `stsz` page) across two HTTP calls.
     */
    @Synchronized
    @Throws(IOException::class)
    fun readExactSingleShot(offset: Long, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        readFromCacheOnly(offset, length)?.let { return it }
        return delegate.readRange(offset, length)
    }

    @Synchronized
    override fun readRange(offset: Long, length: Int): ByteArray {
        require(offset >= 0L) { "offset must be non-negative: $offset" }
        require(length >= 0) { "length must be non-negative: $length" }
        if (length == 0) return ByteArray(0)

        val knownTotal = totalLength
        val effectiveLength = if (knownTotal >= 0L) {
            val remaining = (knownTotal - offset).coerceAtLeast(0L)
            min(length.toLong(), remaining).toInt()
        } else {
            length
        }
        if (effectiveLength == 0) return ByteArray(0)

        // Large single-shot reads bypass the span cache to avoid evicting hot header spans.
        if (effectiveLength > pageSizeBytes * 2) {
            return delegate.readRange(offset, effectiveLength)
        }

        // Fast path: fully contained in an existing read-ahead span.
        findContainingSpanLocked(offset, effectiveLength)?.let { span ->
            val relStart = (offset - span.startOffset).toInt()
            return span.bytes.copyOfRange(relStart, relStart + effectiveLength)
        }

        // Cache miss: fetch one bounded read-ahead span starting right at `offset`.
        val desiredFetch = maxOf(effectiveLength, pageSizeBytes)
        val clampedFetch = if (knownTotal > 0L) {
            min(desiredFetch.toLong(), (knownTotal - offset).coerceAtLeast(0L)).toInt()
        } else {
            desiredFetch
        }
        if (clampedFetch <= 0) return ByteArray(0)

        val fetched = delegate.readRange(offset, clampedFetch)
        if (fetched.isNotEmpty()) {
            addSpanLocked(CachedSpan(offset, fetched))
        }
        val copyLen = min(effectiveLength, fetched.size)
        return if (copyLen == fetched.size) fetched else fetched.copyOf(copyLen)
    }

    private fun findContainingSpanLocked(offset: Long, length: Int): CachedSpan? {
        val reqEnd = offset + length.toLong()
        for (i in spans.lastIndex downTo 0) {
            val span = spans[i]
            if (offset >= span.startOffset && reqEnd <= span.endOffset) {
                if (i != spans.lastIndex) {
                    spans.removeAt(i)
                    spans.addLast(span)
                }
                return span
            }
        }
        return null
    }

    private fun addSpanLocked(span: CachedSpan) {
        if (spans.size >= maxCachedPages) {
            spans.removeFirst()
        }
        spans.addLast(span)
    }

    companion object {
        const val DEFAULT_PAGE_SIZE_BYTES = 128 * 1024
        const val DEFAULT_MAX_CACHED_PAGES = 16
    }
}

/**
 * Media3 [DataSource]-backed [ByteRangeReader] that issues strictly bounded [DataSpec] requests
 * through `CacheDataSource` -> `OkHttpDataSource` so HTTP/1.1 sockets stay alive and every
 * fetched header/table page is automatically cached in `SimpleCache`.
 */
@OptIn(UnstableApi::class)
class DataSourceByteRangeReader(
    private val dataSourceFactory: DataSource.Factory,
    private val uri: Uri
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
        val dataSpec = DataSpec.Builder()
            .setUri(uri)
            .setPosition(offset)
            .setLength(clampedLength)
            .build()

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
        // Fallback: if server returned 200 OK from offset 0 with full Content-Length.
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
