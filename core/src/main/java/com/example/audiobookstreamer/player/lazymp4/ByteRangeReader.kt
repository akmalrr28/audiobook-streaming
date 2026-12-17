package com.example.audiobookstreamer.player.lazymp4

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
 * Unaligned read-ahead span cache (default 128 KB spans, max 16 spans = ~2 MB RAM) wrapping a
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

    @Synchronized
    fun readFromCacheOnly(offset: Long, length: Int): ByteArray? {
        if (length <= 0) return ByteArray(0)
        val span = findContainingSpanLocked(offset, length) ?: return null
        val relStart = (offset - span.startOffset).toInt()
        return span.bytes.copyOfRange(relStart, relStart + length)
    }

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

        findContainingSpanLocked(offset, effectiveLength)?.let { span ->
            val relStart = (offset - span.startOffset).toInt()
            return span.bytes.copyOfRange(relStart, relStart + effectiveLength)
        }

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
