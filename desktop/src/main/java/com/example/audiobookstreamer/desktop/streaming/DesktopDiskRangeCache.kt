package com.example.audiobookstreamer.desktop.streaming

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.model.BookIdentity
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.webdav.WebDavNetworkPool
import com.example.audiobookstreamer.player.BasicAuthInterceptor
import com.example.audiobookstreamer.player.CacheConfig
import com.example.audiobookstreamer.player.RangeDiagnostics
import com.example.audiobookstreamer.player.RangeTrackingInterceptor
import com.example.audiobookstreamer.player.RetryBackoffPolicy
import com.example.audiobookstreamer.player.TransferStats
import com.example.audiobookstreamer.player.TransferThroughputMeter
import com.example.audiobookstreamer.player.lazymp4.CallCancellationToken
import com.example.audiobookstreamer.player.lazymp4.CancellableCallFactory
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Bounded block-based LRU disk cache (`100–200 MB`, default `150 MB`) for Windows Desktop
 * WebDAV audiobook streaming.
 *
 * Key performance properties:
 * - **Coalesced 3 MB streaming fetches** (`streamRange`) eliminate per-512 KB Koofr RTT / TCP
 *   slow-start overhead while delivering every 32 KB wire packet immediately to `libmpv` and
 *   persisting completed 512 KB blocks to disk.
 * - **Immediate upstream cancellation** via [CancellableCallFactory] aborts stale HTTP transfers
 *   the moment a seek or stop closes the downstream socket.
 * - **Exact bounded small reads** (`readExactDirect`) keep Lazy MP4 header/stsz/cover probes tiny
 *   (64–128 KB) instead of inflating them to 512 KB blocks.
 */
class DesktopDiskRangeCache(
    private val cacheDir: File,
    private val settingsProvider: () -> WebDavSettings,
    private val baseOkHttpClient: OkHttpClient = WebDavNetworkPool.baseClient,
    private val blockSizeBytes: Int = DEFAULT_BLOCK_SIZE_BYTES,
    private val maxCoalescedFetchBytes: Int = DEFAULT_COALESCED_FETCH_BYTES,
    private val onRangeDiagnostics: (RangeDiagnostics) -> Unit = {},
    private val onTransferStats: (TransferStats) -> Unit = {},
    private val onTransientError: (attempt: Int, delayMs: Long) -> Unit = { _, _ -> }
) {
    private data class InFlightBlock(
        val latch: CountDownLatch,
        val token: CallCancellationToken?
    )

    private val contentLengthByUrl = ConcurrentHashMap<String, Long>()
    private val blockLocks = ConcurrentHashMap<String, Any>()
    private val inFlightBlockLatches = ConcurrentHashMap<String, InFlightBlock>()
    private val evictionLock = Any()

    // Small in-RAM LRU cache for exact metadata / stsz pages (max 24 entries ~= 6 MB)
    // so pause-rewind, seeks, and book reopens never re-download the same 256 KB stsz slice.
    private val directSpanCacheLock = Any()
    private val directSpanCache = object : LinkedHashMap<String, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean {
            return size > MAX_DIRECT_SPAN_ENTRIES
        }
    }

    @Volatile
    private var maxCacheBytes: Long = CacheConfig.toBytes(CacheConfig.DEFAULT_CACHE_MB)

    private val throughputMeter = TransferThroughputMeter(onStatsUpdated = onTransferStats)

    private val httpClient: OkHttpClient by lazy {
        baseOkHttpClient.newBuilder()
            .addInterceptor(BasicAuthInterceptor(settingsProvider))
            .addNetworkInterceptor(RangeTrackingInterceptor(onDiagnosticsUpdated = onRangeDiagnostics))
            .build()
    }

    // Tighter timeouts for small direct metadata/stsz reads (<=256 KB) so a stalled Koofr edge
    // socket fails over & retries in ~8s instead of hanging playback for 30+ seconds.
    private val metadataHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(14, TimeUnit.SECONDS)
            .build()
    }

    val cancellableCallFactory: CancellableCallFactory by lazy {
        CancellableCallFactory(httpClient)
    }

    init {
        cacheDir.mkdirs()
    }

    fun reconfigureLimit(maxCacheMb: Int) {
        maxCacheBytes = CacheConfig.toBytes(maxCacheMb)
        evictIfNeeded()
    }

    fun resetTransferStats() {
        throughputMeter.reset()
    }

    fun currentCacheSizeBytes(): Long {
        if (!cacheDir.exists()) return 0L
        return cacheDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(BLOCK_EXT) }
            .sumOf { it.length() }
    }

    fun clearAll() {
        synchronized(evictionLock) {
            contentLengthByUrl.clear()
            synchronized(directSpanCacheLock) { directSpanCache.clear() }
            if (cacheDir.exists()) {
                cacheDir.listFiles()?.forEach { child ->
                    runCatching { child.deleteRecursively() }
                }
            }
            cacheDir.mkdirs()
        }
    }

    @Throws(IOException::class)
    fun getContentLength(
        url: String,
        accountId: String = WebDavAccount.PRIMARY_ID
    ): Long {
        val scopedKey = BookIdentity.buildBookId(accountId, url)
        contentLengthByUrl[scopedKey]?.let { if (it > 0L) return it }
        val bookDir = bookDirFor(scopedKey)
        readPersistedLength(bookDir)?.let { len ->
            contentLengthByUrl[scopedKey] = len
            return len
        }
        val probed = probeContentLength(url, accountId)
        if (probed > 0L) {
            contentLengthByUrl[scopedKey] = probed
            persistLength(bookDir, probed)
        }
        return probed
    }

    /**
     * Exact bounded read used by Lazy MP4 metadata/stsz/chapter/cover probes so small 64–128 KB
     * reads never waste bandwidth fetching full 512 KB audio blocks, while still serving hits
     * instantaneously if already cached on disk.
     */
    @Throws(IOException::class)
    fun readExactDirect(
        url: String,
        offset: Long,
        length: Int,
        token: CallCancellationToken? = null,
        accountId: String = WebDavAccount.PRIMARY_ID
    ): ByteArray {
        require(offset >= 0L) { "offset must be non-negative: $offset" }
        if (length <= 0) return ByteArray(0)

        val scopedKey = BookIdentity.buildBookId(accountId, url)

        // Fast path 1: in-RAM metadata / stsz span cache hit (0 ms, 0 network I/O).
        val spanKey = "${sha256Hex(scopedKey)}:$offset:$length"
        synchronized(directSpanCacheLock) {
            directSpanCache[spanKey]?.let { return it.copyOf() }
        }

        // Fast path 2: if every covering 512 KB block is already on disk, serve with 0 network I/O.
        tryReadFullyFromDisk(scopedKey, offset, length)?.let { return it }

        val knownTotal = contentLengthByUrl[scopedKey] ?: readPersistedLength(bookDirFor(scopedKey))?.also {
            contentLengthByUrl[scopedKey] = it
        }
        val endOffset = if (knownTotal != null && knownTotal > 0L) {
            if (offset >= knownTotal) return ByteArray(0)
            min(offset + length.toLong() - 1L, knownTotal - 1L)
        } else {
            offset + length.toLong() - 1L
        }

        val fetched = fetchRangeWithRetry(url, accountId, offset, endOffset, token)
        if (fetched.totalLength > 0L) {
            contentLengthByUrl[scopedKey] = fetched.totalLength
            persistLength(bookDirFor(scopedKey), fetched.totalLength)
        }
        if (fetched.bytes.isNotEmpty() && fetched.bytes.size <= MAX_DIRECT_SPAN_BYTES) {
            synchronized(directSpanCacheLock) {
                directSpanCache[spanKey] = fetched.bytes.copyOf()
            }
        }
        return fetched.bytes
    }

    /**
     * Streams `[startOffset, endOffsetInclusive]` directly to [onChunk] as bytes arrive off disk
     * or the network. Contiguous uncached blocks are coalesced into single 3 MB HTTP/1.1 Range
     * requests (eliminating per-block RTT & TCP slow-start) and persisted as 512 KB blocks on disk.
     */
    @Throws(IOException::class)
    fun streamRange(
        url: String,
        startOffset: Long,
        endOffsetInclusive: Long,
        token: CallCancellationToken? = null,
        accountId: String = WebDavAccount.PRIMARY_ID,
        onChunk: (bytes: ByteArray, length: Int) -> Unit
    ) {
        if (startOffset > endOffsetInclusive) return
        val scopedKey = BookIdentity.buildBookId(accountId, url)
        val bookHash = sha256Hex(scopedKey)
        val bookDir = File(cacheDir, bookHash)
        var cursor = startOffset

        while (cursor <= endOffsetInclusive) {
            if (token?.isCanceled == true) return
            val blockIndex = cursor / blockSizeBytes.toLong()
            val blockFile = File(bookDir, "$blockIndex$BLOCK_EXT")

            if (!blockFile.isFile || blockFile.length() <= 0L) {
                // Only wait briefly for an active, NON-canceled worker fetching this exact block
                // (never wait 15s behind an abandoned seek/pause stream!).
                val existing = inFlightBlockLatches["$bookHash:$blockIndex"]
                if (existing != null && existing.token?.isCanceled != true) {
                    runCatching { existing.latch.await(1_500L, TimeUnit.MILLISECONDS) }
                }
            }

            if (blockFile.isFile && blockFile.length() > 0L) {
                blockFile.setLastModified(System.currentTimeMillis())
                val blockBytes = blockFile.readBytes()
                val inBlockOffset = (cursor % blockSizeBytes.toLong()).toInt()
                if (inBlockOffset >= blockBytes.size) return
                val available = blockBytes.size - inBlockOffset
                val want = min(available.toLong(), endOffsetInclusive - cursor + 1L).toInt()
                if (inBlockOffset == 0 && want == blockBytes.size) {
                    onChunk(blockBytes, want)
                } else {
                    onChunk(blockBytes.copyOfRange(inBlockOffset, inBlockOffset + want), want)
                }
                cursor += want
                if (blockBytes.size < blockSizeBytes) return
                continue
            }

            // Uncached block: coalesce up to maxCoalescedFetchBytes (3 MB) of consecutive uncached blocks
            // into ONE continuous HTTP/1.1 Range request, streaming directly to onChunk as packets arrive!
            // If cursor sits deep inside an uncached block (>64 KB past the block start), start the
            // HTTP Range request at the exact cursor offset so the very first TCP packet delivers
            // immediately playable audio instead of downloading & discarding up to 512 KB of prefix.
            val maxBlocksInRun = (maxCoalescedFetchBytes / blockSizeBytes).coerceAtLeast(1)
            val runStartBlock = blockIndex
            var runEndBlock = blockIndex
            val lastNeededBlock = endOffsetInclusive / blockSizeBytes.toLong()
            while (runEndBlock - runStartBlock + 1 < maxBlocksInRun && runEndBlock < lastNeededBlock) {
                val candidate = runEndBlock + 1
                val candidateFile = File(bookDir, "$candidate$BLOCK_EXT")
                if (candidateFile.isFile && candidateFile.length() > 0L) break
                runEndBlock = candidate
            }

            val alignedStart = runStartBlock * blockSizeBytes.toLong()
            val inBlockOffset = cursor - alignedStart
            val unalignedThreshold = min(UNALIGNED_SEEK_THRESHOLD_BYTES.toLong(), (blockSizeBytes / 2).toLong())
            val startExactUnaligned = inBlockOffset > unalignedThreshold
            val fetchStart = if (startExactUnaligned) cursor else alignedStart
            val knownTotal = contentLengthByUrl[scopedKey]
            val rawFetchEnd = (runEndBlock + 1L) * blockSizeBytes.toLong() - 1L
            val fetchEnd = if (knownTotal != null && knownTotal > 0L) {
                min(rawFetchEnd, knownTotal - 1L)
            } else {
                rawFetchEnd
            }
            if (fetchStart > fetchEnd) return

            val firstCacheableBlock = if (startExactUnaligned) runStartBlock + 1L else runStartBlock
            val registeredLatches = ArrayList<Pair<String, InFlightBlock>>()
            for (b in firstCacheableBlock..runEndBlock) {
                val k = "$bookHash:$b"
                val entry = InFlightBlock(CountDownLatch(1), token)
                val prev = inFlightBlockLatches.putIfAbsent(k, entry)
                if (prev == null) {
                    registeredLatches.add(k to entry)
                } else if (prev.token?.isCanceled == true && inFlightBlockLatches.replace(k, prev, entry)) {
                    prev.latch.countDown()
                    registeredLatches.add(k to entry)
                }
            }
            val streamedBytes = try {
                streamAndCacheRun(
                    url = url,
                    accountId = accountId,
                    scopedKey = scopedKey,
                    bookDir = bookDir,
                    fetchStart = fetchStart,
                    fetchEnd = fetchEnd,
                    deliverFrom = cursor,
                    deliverEndInclusive = endOffsetInclusive,
                    token = token,
                    onChunk = onChunk
                )
            } finally {
                for ((k, entry) in registeredLatches) {
                    inFlightBlockLatches.remove(k, entry)
                    entry.latch.countDown()
                }
            }
            if (streamedBytes <= 0L) return
            val deliveredUpTo = min(endOffsetInclusive + 1L, fetchStart + streamedBytes)
            if (deliveredUpTo <= cursor) return
            cursor = deliveredUpTo
            if (streamedBytes < (fetchEnd - fetchStart + 1L)) {
                // Reached remote EOF
                return
            }
        }
    }

    /**
     * Convenience buffered read returning a single [ByteArray] backed by [streamRange].
     */
    @Throws(IOException::class)
    fun readRange(
        url: String,
        offset: Long,
        length: Int,
        token: CallCancellationToken? = null,
        accountId: String = WebDavAccount.PRIMARY_ID
    ): ByteArray {
        require(offset >= 0L) { "offset must be non-negative: $offset" }
        if (length <= 0) return ByteArray(0)
        val scopedKey = BookIdentity.buildBookId(accountId, url)
        val knownTotal = contentLengthByUrl[scopedKey] ?: readPersistedLength(bookDirFor(scopedKey))?.also {
            contentLengthByUrl[scopedKey] = it
        }
        val effectiveLen = if (knownTotal != null && knownTotal >= 0L) {
            min(length.toLong(), (knownTotal - offset).coerceAtLeast(0L)).toInt()
        } else {
            length
        }
        if (effectiveLen <= 0) return ByteArray(0)
        val out = ByteArrayOutputStream(effectiveLen)
        streamRange(url, offset, offset + effectiveLen - 1L, token, accountId) { bytes, len ->
            out.write(bytes, 0, len)
        }
        return out.toByteArray()
    }

    @Throws(IOException::class)
    private fun streamAndCacheRun(
        url: String,
        accountId: String,
        scopedKey: String,
        bookDir: File,
        fetchStart: Long,
        fetchEnd: Long,
        deliverFrom: Long,
        deliverEndInclusive: Long,
        token: CallCancellationToken?,
        onChunk: (bytes: ByteArray, length: Int) -> Unit
    ): Long {
        var attempt = 0
        var nextDeliverOffset = deliverFrom
        var nextAlignedBlockOffset = if (fetchStart % blockSizeBytes.toLong() == 0L) {
            fetchStart
        } else {
            ((fetchStart / blockSizeBytes.toLong()) + 1L) * blockSizeBytes.toLong()
        }
        var highestFetchedExclusive = fetchStart

        while (true) {
            attempt++
            if (token?.isCanceled == true) return (highestFetchedExclusive - fetchStart).coerceAtLeast(0L)
            val attemptFetchStart = min(nextAlignedBlockOffset, nextDeliverOffset).coerceAtLeast(fetchStart)
            if (attemptFetchStart > fetchEnd) {
                return (highestFetchedExclusive - fetchStart).coerceAtLeast(0L)
            }
            val t0 = System.nanoTime()
            try {
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .header(BasicAuthInterceptor.HEADER_ACCOUNT_ID, accountId)
                    .header("Range", "bytes=$attemptFetchStart-$fetchEnd")
                    .build()

                throughputMeter.recordTransferStart()
                val call = httpClient.newCall(request)
                token?.attach(call)
                try {
                    call.execute().use { response ->
                    val code = response.code
                    if (code == 416) {
                        val parsedTotal = parseTotalLengthFromContentRange(response.header("Content-Range"))
                        if (parsedTotal > 0L) {
                            contentLengthByUrl[scopedKey] = parsedTotal
                            persistLength(bookDir, parsedTotal)
                        }
                        throughputMeter.recordTransferEnd()
                        return (highestFetchedExclusive - fetchStart).coerceAtLeast(0L)
                    }
                    if (code == 401 || code == 403 || code == 404) {
                        throw PermanentHttpException(code, "WebDAV HTTP $code for range $attemptFetchStart-$fetchEnd")
                    }
                    if (code != 206 && code != 200) {
                        throw IOException("Unexpected WebDAV HTTP $code")
                    }

                    val totalLen = parseTotalLengthFromContentRange(response.header("Content-Range"))
                        .takeIf { it > 0L }
                        ?: if (code == 200) response.header("Content-Length")?.toLongOrNull() ?: -1L else -1L
                    if (totalLen > 0L) {
                        contentLengthByUrl[scopedKey] = totalLen
                        persistLength(bookDir, totalLen)
                    }

                    val stream = response.body.byteStream()
                    val wireBuf = ByteArray(32 * 1024)
                    val blockBuf = ByteArray(blockSizeBytes)
                    var blockFill = 0
                    val attemptAlignedStart = nextAlignedBlockOffset
                    var currentBlockIndex = attemptAlignedStart / blockSizeBytes.toLong()
                    var absolutePos = if (code == 200) 0L else attemptFetchStart
                    var firstByteLogged = false

                    while (true) {
                        if (token?.isCanceled == true) {
                            call.cancel()
                            return (highestFetchedExclusive - fetchStart).coerceAtLeast(0L)
                        }
                        val read = stream.read(wireBuf)
                        if (read <= 0) break

                        if (!firstByteLogged) {
                            firstByteLogged = true
                            val ttfbMs = (System.nanoTime() - t0) / 1_000_000L
                            CoreLogger.d(
                                TAG,
                                "HTTP $code TTFB=${ttfbMs}ms range=${attemptFetchStart / 1024}KB-${fetchEnd / 1024}KB (${(fetchEnd - attemptFetchStart + 1) / 1024}KB)"
                            )
                        }

                        throughputMeter.recordBytesTransferred(read)

                        // Handle rare 200 OK full-body server by skipping bytes before attemptFetchStart.
                        var srcOff = 0
                        var srcLen = read
                        if (absolutePos + srcLen <= attemptFetchStart) {
                            absolutePos += srcLen
                            continue
                        }
                        if (absolutePos < attemptFetchStart) {
                            val skip = (attemptFetchStart - absolutePos).toInt()
                            srcOff += skip
                            srcLen -= skip
                            absolutePos = attemptFetchStart
                        }

                        // Clamp if server sent beyond fetchEnd.
                        val maxRemainingInRun = (fetchEnd - absolutePos + 1L).coerceAtLeast(0L)
                        if (maxRemainingInRun <= 0L) {
                            call.cancel()
                            break
                        }
                        if (srcLen > maxRemainingInRun) {
                            srcLen = maxRemainingInRun.toInt()
                        }

                        // 1. Accumulate aligned 512 KB disk blocks (skipping any partial leading block
                        // when we started mid-block for instant seek) and flush completed blocks FIRST.
                        if (absolutePos + srcLen > attemptAlignedStart) {
                            val skipToAligned = (attemptAlignedStart - absolutePos).coerceAtLeast(0L).toInt()
                            var remOff = srcOff + skipToAligned
                            var remLen = srcLen - skipToAligned
                            while (remLen > 0) {
                                val space = blockSizeBytes - blockFill
                                val copy = min(space, remLen)
                                System.arraycopy(wireBuf, remOff, blockBuf, blockFill, copy)
                                blockFill += copy
                                remOff += copy
                                remLen -= copy
                                if (blockFill == blockSizeBytes) {
                                    writeBlockAtomically(bookDir, currentBlockIndex, blockBuf, blockSizeBytes)
                                    inFlightBlockLatches.remove("${bookDir.name}:$currentBlockIndex")?.latch?.countDown()
                                    currentBlockIndex++
                                    nextAlignedBlockOffset += blockSizeBytes.toLong()
                                    blockFill = 0
                                }
                            }
                        }

                        // 2. Immediately stream ONLY undelivered bytes (>= nextDeliverOffset) to downstream
                        // listener (libmpv), guaranteeing zero duplicate bytes across mid-stream retries!
                        val sliceStart = absolutePos
                        val sliceEndInclusive = absolutePos + srcLen - 1L
                        if (sliceEndInclusive >= nextDeliverOffset && sliceStart <= deliverEndInclusive) {
                            val dStart = maxOf(sliceStart, nextDeliverOffset)
                            val dEnd = min(sliceEndInclusive, deliverEndInclusive)
                            val dOffsetInWire = srcOff + (dStart - sliceStart).toInt()
                            val dLen = (dEnd - dStart + 1L).toInt()
                            try {
                                if (dOffsetInWire == 0) {
                                    onChunk(wireBuf, dLen)
                                } else {
                                    onChunk(wireBuf.copyOfRange(dOffsetInWire, dOffsetInWire + dLen), dLen)
                                }
                                nextDeliverOffset = dEnd + 1L
                            } catch (downstreamClosed: IOException) {
                                // libmpv closed socket (seek/stop) -> abort upstream HTTP immediately!
                                call.cancel()
                                throw downstreamClosed
                            }
                        }

                        absolutePos += srcLen
                        if (absolutePos > highestFetchedExclusive) {
                            highestFetchedExclusive = absolutePos
                        }
                        if (absolutePos > fetchEnd) {
                            break
                        }
                    }

                    // Detect premature TCP FIN truncation before fetchEnd (and before remote EOF)
                    // so the retry loop seamlessly resumes from nextDeliverOffset without losing bytes.
                    val expectedEndExclusive = if (totalLen > 0L) {
                        min(fetchEnd + 1L, totalLen)
                    } else {
                        fetchEnd + 1L
                    }
                    if (token?.isCanceled != true && absolutePos < expectedEndExclusive) {
                        if (nextDeliverOffset > deliverEndInclusive) {
                            throughputMeter.recordTransferEnd()
                            evictIfNeeded()
                            return (highestFetchedExclusive - fetchStart).coerceAtLeast(0L)
                        }
                        throw EOFException(
                            "Truncated WebDAV range at $absolutePos (expected $expectedEndExclusive)"
                        )
                    }

                    // Persist final partial EOF block if we reached exact end of file.
                    if (blockFill > 0 && (totalLen <= 0L || absolutePos >= totalLen)) {
                        writeBlockAtomically(bookDir, currentBlockIndex, blockBuf, blockFill)
                    }
                    throughputMeter.recordTransferEnd()
                    evictIfNeeded()
                    return (highestFetchedExclusive - fetchStart).coerceAtLeast(0L)
                }
                } finally {
                    token?.clearActiveCall()
                }
            } catch (e: PermanentHttpException) {
                throw e
            } catch (e: IOException) {
                if (token?.isCanceled == true) return (highestFetchedExclusive - fetchStart).coerceAtLeast(0L)
                // If downstream closed the socket, don't retry!
                if (e.message?.contains("Socket closed", ignoreCase = true) == true ||
                    e.message?.contains("Broken pipe", ignoreCase = true) == true ||
                    e.message?.contains("aborted", ignoreCase = true) == true
                ) {
                    throw e
                }
                // If all caller-requested bytes were already delivered and only trailing cache-ahead failed, return cleanly.
                if (nextDeliverOffset > deliverEndInclusive) {
                    throughputMeter.recordTransferEnd()
                    return (highestFetchedExclusive - fetchStart).coerceAtLeast(0L)
                }
                val delayMs = RetryBackoffPolicy.calculateRetryDelayMs(attempt, isPermanentError = false)
                if (delayMs == RetryBackoffPolicy.NO_RETRY_MS) throw e
                CoreLogger.w(
                    TAG,
                    "Streaming range retry #$attempt after ${delayMs}ms (${e.javaClass.simpleName}, resumeAt=${nextDeliverOffset / 1024}KB)"
                )
                onTransientError(attempt, delayMs)
                try {
                    Thread.sleep(delayMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                }
            }
        }
    }

    private fun tryReadFullyFromDisk(url: String, offset: Long, length: Int): ByteArray? {
        val bookDir = bookDirFor(url)
        if (!bookDir.isDirectory) return null
        val startBlock = offset / blockSizeBytes.toLong()
        val endBlock = (offset + length.toLong() - 1L) / blockSizeBytes.toLong()
        for (idx in startBlock..endBlock) {
            val f = File(bookDir, "$idx$BLOCK_EXT")
            if (!f.isFile || f.length() <= 0L) return null
        }
        val out = ByteArrayOutputStream(length)
        var cursor = offset
        var remaining = length
        while (remaining > 0) {
            val idx = cursor / blockSizeBytes.toLong()
            val f = File(bookDir, "$idx$BLOCK_EXT")
            val bytes = runCatching { f.readBytes() }.getOrNull() ?: return null
            val inBlock = (cursor % blockSizeBytes.toLong()).toInt()
            if (inBlock >= bytes.size) break
            val copy = min(bytes.size - inBlock, remaining)
            out.write(bytes, inBlock, copy)
            cursor += copy
            remaining -= copy
            if (bytes.size < blockSizeBytes) break
        }
        return out.toByteArray()
    }

    private fun writeBlockAtomically(bookDir: File, blockIndex: Long, data: ByteArray, length: Int) {
        val lockKey = "${bookDir.name}:$blockIndex"
        val lock = blockLocks.computeIfAbsent(lockKey) { Any() }
        try {
            synchronized(lock) {
                bookDir.mkdirs()
                val target = File(bookDir, "$blockIndex$BLOCK_EXT")
                if (target.isFile && target.length() == length.toLong()) return
                val tmp = File(bookDir, "$blockIndex$BLOCK_EXT.tmp")
                tmp.outputStream().use { it.write(data, 0, length) }
                if (!tmp.renameTo(target)) {
                    target.outputStream().use { it.write(data, 0, length) }
                    tmp.delete()
                }
            }
        } catch (t: Throwable) {
            CoreLogger.w(TAG, "Failed writing cache block $blockIndex: ${t.message}")
        } finally {
            blockLocks.remove(lockKey, lock)
        }
    }

    private data class FetchedRange(val bytes: ByteArray, val totalLength: Long)

    @Throws(IOException::class)
    private fun fetchRangeWithRetry(
        url: String,
        accountId: String,
        startOffset: Long,
        endOffset: Long,
        token: CallCancellationToken?
    ): FetchedRange {
        var attempt = 0
        while (true) {
            attempt++
            if (token?.isCanceled == true) return FetchedRange(ByteArray(0), -1L)
            try {
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .header(BasicAuthInterceptor.HEADER_ACCOUNT_ID, accountId)
                    .header("Range", "bytes=$startOffset-$endOffset")
                    .build()

                throughputMeter.recordTransferStart()
                val call = metadataHttpClient.newCall(request)
                token?.attach(call)
                try {
                    call.execute().use { response ->
                    val code = response.code
                    if (code == 416) {
                        val parsedTotal = parseTotalLengthFromContentRange(response.header("Content-Range"))
                        throughputMeter.recordTransferEnd()
                        return FetchedRange(ByteArray(0), parsedTotal)
                    }
                    if (code == 401 || code == 403 || code == 404) {
                        throw PermanentHttpException(code, "WebDAV HTTP $code for range $startOffset-$endOffset")
                    }
                    if (code != 206 && code != 200) {
                        throw IOException("Unexpected WebDAV HTTP $code")
                    }
                    val totalLen = parseTotalLengthFromContentRange(response.header("Content-Range"))
                        .takeIf { it > 0L }
                        ?: if (code == 200) response.header("Content-Length")?.toLongOrNull() ?: -1L else -1L
                    val bytes = readStreamWithProgress(
                        response.body.byteStream(),
                        (endOffset - startOffset + 1L).toInt()
                    )
                    throughputMeter.recordTransferEnd()
                    val sliced = if (code == 200 && startOffset > 0L) {
                        val s = startOffset.toInt().coerceAtMost(bytes.size)
                        val e = (endOffset.toInt() + 1).coerceAtMost(bytes.size)
                        if (s < e) bytes.copyOfRange(s, e) else ByteArray(0)
                    } else {
                        bytes
                    }
                    return FetchedRange(sliced, totalLen)
                }
                } finally {
                    token?.clearActiveCall()
                }
            } catch (e: PermanentHttpException) {
                throw e
            } catch (e: IOException) {
                if (token?.isCanceled == true) return FetchedRange(ByteArray(0), -1L)
                val delayMs = RetryBackoffPolicy.calculateRetryDelayMs(attempt, isPermanentError = false)
                if (delayMs == RetryBackoffPolicy.NO_RETRY_MS) throw e
                CoreLogger.w(TAG, "Direct range retry #$attempt after ${delayMs}ms (${e.javaClass.simpleName})")
                onTransientError(attempt, delayMs)
                try {
                    Thread.sleep(delayMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                }
            }
        }
    }

    @Throws(IOException::class)
    private fun probeContentLength(url: String, accountId: String): Long {
        val headReq = Request.Builder()
            .url(url)
            .head()
            .header(BasicAuthInterceptor.HEADER_ACCOUNT_ID, accountId)
            .build()
        runCatching {
            httpClient.newCall(headReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val len = resp.header("Content-Length")?.toLongOrNull()
                    if (len != null && len > 0L) return len
                }
            }
        }
        val rangeReq = Request.Builder()
            .url(url)
            .get()
            .header(BasicAuthInterceptor.HEADER_ACCOUNT_ID, accountId)
            .header("Range", "bytes=0-0")
            .build()
        httpClient.newCall(rangeReq).execute().use { resp ->
            val fromRange = parseTotalLengthFromContentRange(resp.header("Content-Range"))
            if (fromRange > 0L) return fromRange
            return resp.header("Content-Length")?.toLongOrNull() ?: -1L
        }
    }

    private fun readStreamWithProgress(input: InputStream, hintCapacity: Int): ByteArray {
        val out = ByteArrayOutputStream(hintCapacity.coerceIn(4096, maxCoalescedFetchBytes))
        val buf = ByteArray(16 * 1024)
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            out.write(buf, 0, read)
            throughputMeter.recordBytesTransferred(read)
        }
        return out.toByteArray()
    }

    private fun evictIfNeeded() {
        val limit = maxCacheBytes
        if (limit <= 0L) return
        synchronized(evictionLock) {
            val blockFiles = cacheDir.walkTopDown()
                .filter { it.isFile && it.name.endsWith(BLOCK_EXT) }
                .toMutableList()
            var totalBytes = blockFiles.sumOf { it.length() }
            if (totalBytes <= limit) return

            val targetBytes = (limit * 9L) / 10L
            blockFiles.sortBy { it.lastModified() }
            for (file in blockFiles) {
                if (totalBytes <= targetBytes) break
                val len = file.length()
                if (file.delete()) {
                    totalBytes -= len
                }
            }
        }
    }

    private fun bookDirFor(url: String): File = File(cacheDir, sha256Hex(url))

    private fun readPersistedLength(bookDir: File): Long? {
        val meta = File(bookDir, META_FILE)
        if (!meta.isFile) return null
        return runCatching { meta.readText(Charsets.UTF_8).trim().toLongOrNull() }.getOrNull()
    }

    private fun persistLength(bookDir: File, length: Long) {
        runCatching {
            bookDir.mkdirs()
            File(bookDir, META_FILE).writeText(length.toString(), Charsets.UTF_8)
        }
    }

    private fun parseTotalLengthFromContentRange(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        val slash = header.lastIndexOf('/')
        if (slash < 0 || slash + 1 >= header.length) return -1L
        return header.substring(slash + 1).trim().toLongOrNull() ?: -1L
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    class PermanentHttpException(val statusCode: Int, message: String) : IOException(message)

    companion object {
        private const val TAG = "DesktopDiskRangeCache"
        const val DEFAULT_BLOCK_SIZE_BYTES = 512 * 1024 // 512 KB on-disk LRU blocks
        const val DEFAULT_COALESCED_FETCH_BYTES = 3 * 1024 * 1024 // 3 MB streaming HTTP fetch (matches Android 49ffef8)
        private const val BLOCK_EXT = ".blk"
        private const val META_FILE = "meta.txt"
        private const val MAX_DIRECT_SPAN_ENTRIES = 24
        private const val MAX_DIRECT_SPAN_BYTES = 512 * 1024
        private const val UNALIGNED_SEEK_THRESHOLD_BYTES = 64 * 1024
    }
}
