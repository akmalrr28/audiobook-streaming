package com.example.audiobookstreamer.desktop.streaming

import com.example.audiobookstreamer.player.lazymp4.ByteRangeReader
import com.example.audiobookstreamer.player.lazymp4.CallCancellationToken

/**
 * Pure-JVM [ByteRangeReader] backed by [DesktopDiskRangeCache.readExactDirect] so Lazy MP4
 * header/stsz/chapter/cover probes stay tiny (64–128 KB) instead of inflating to 512 KB blocks,
 * while still hitting on-disk cached blocks at 0 ms when available.
 */
class OkHttpCachedByteRangeReader(
    private val cache: DesktopDiskRangeCache,
    private val url: String,
    private val tokenProvider: () -> CallCancellationToken? = { null }
) : ByteRangeReader {

    constructor(
        cache: DesktopDiskRangeCache,
        url: String,
        token: CallCancellationToken?
    ) : this(cache, url, { token })

    @Volatile
    private var cachedLength: Long = ByteRangeReader.UNKNOWN_LENGTH

    override val totalLength: Long
        get() {
            if (cachedLength > 0L) return cachedLength
            val resolved = runCatching { cache.getContentLength(url) }.getOrDefault(-1L)
            if (resolved > 0L) cachedLength = resolved
            return cachedLength
        }

    override fun readRange(offset: Long, length: Int): ByteArray {
        val bytes = cache.readExactDirect(url, offset, length, tokenProvider())
        if (cachedLength <= 0L) {
            runCatching { cache.getContentLength(url) }.getOrNull()?.takeIf { it > 0L }?.let {
                cachedLength = it
            }
        }
        return bytes
    }
}
