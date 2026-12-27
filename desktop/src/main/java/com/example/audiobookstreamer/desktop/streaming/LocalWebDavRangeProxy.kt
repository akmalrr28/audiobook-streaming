package com.example.audiobookstreamer.desktop.streaming

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.player.lazymp4.CallCancellationToken
import com.example.audiobookstreamer.player.lazymp4.LazyMp4Header
import com.example.audiobookstreamer.player.lazymp4.LazyMp4SampleIndex
import com.example.audiobookstreamer.player.lazymp4.PagedByteRangeReader
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min

/**
 * Loopback-only (`127.0.0.1`) HTTP/1.1 streaming proxy feeding `libmpv` from [DesktopDiskRangeCache].
 *
 * Supports two endpoints:
 * 1. `/lazy-aac/<token>/<bookKey>?startMs=<pos>&gen=<n>` — Cloud-only Lazy MP4 ADTS AAC stream
 *    bypassing multi-megabyte `moov`/`stsz` downloads (matches Android's `LazyM4bMediaSource`).
 * 2. `/stream/<token>/<bookKey>` — General HTTP `206 Partial Content` Range proxy backed by 3 MB
 *    coalesced streaming fetches (used for `.mp3` and non-AAC MP4 fallback).
 *
 * Aborts active upstream OkHttp calls immediately whenever `libmpv` seeks or closes a socket.
 */
class LocalWebDavRangeProxy(
    private val cache: DesktopDiskRangeCache
) : Closeable {

    private data class TargetEndpoint(
        val remoteUrl: String,
        val accountId: String
    )

    private val sessionToken: String = ByteArray(24).also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it) }
    private val keySeq = AtomicLong(0L)
    private val targetByKey = ConcurrentHashMap<String, TargetEndpoint>()
    private val keyByTarget = ConcurrentHashMap<String, String>()
    private val lazyHeaderByKey = ConcurrentHashMap<String, LazyMp4Header>()
    private val sampleIndexLock = Any()
    private val sampleIndexByKey = object : LinkedHashMap<String, LazyMp4SampleIndex>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LazyMp4SampleIndex>?): Boolean {
            return size > MAX_CACHED_SAMPLE_INDEXES
        }
    }
    private val activeLazyToken = AtomicReference<CallCancellationToken?>(null)
    private val threadToken = ThreadLocal<CallCancellationToken?>()
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val running = AtomicBoolean(false)

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val workerPool: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "local-range-proxy-worker").apply { isDaemon = true }
    }

    val port: Int
        get() = serverSocket?.localPort ?: -1

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val socket = ServerSocket(0, 16, InetAddress.getLoopbackAddress())
        serverSocket = socket
        acceptThread = Thread({
            while (running.get() && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    workerPool.execute { handleClient(client) }
                } catch (_: SocketException) {
                    if (!running.get()) break
                } catch (t: Throwable) {
                    if (running.get()) {
                        CoreLogger.w(TAG, "Proxy accept error: ${t.message}")
                    }
                }
            }
        }, "local-range-proxy-accept").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Cancels any in-flight Lazy ADTS upstream transfer immediately (called on seek, stop, or book switch).
     */
    fun cancelActiveLazyStream() {
        activeLazyToken.getAndSet(null)?.cancel()
    }

    fun proxyUrlFor(
        remoteUrl: String,
        extensionHint: String = ".m4b",
        accountId: String = WebDavAccount.PRIMARY_ID
    ): String {
        if (!running.get()) start()
        val key = registerKey(remoteUrl, extensionHint, accountId)
        return "http://127.0.0.1:$port/stream/$sessionToken/$key"
    }

    fun lazyAacUrlFor(
        remoteUrl: String,
        header: LazyMp4Header,
        startMs: Long,
        generation: Long,
        accountId: String = WebDavAccount.PRIMARY_ID
    ): String {
        if (!running.get()) start()
        val key = registerKey(remoteUrl, ".aac", accountId)
        val prevHeader = lazyHeaderByKey.put(key, header)
        if (prevHeader != null && prevHeader !== header) {
            synchronized(sampleIndexLock) { sampleIndexByKey.remove(key) }
        }
        val safeStart = startMs.coerceAtLeast(0L)
        return "http://127.0.0.1:$port/lazy-aac/$sessionToken/$key?startMs=$safeStart&gen=$generation"
    }

    private fun getOrCreateSampleIndex(
        bookKey: String,
        remoteUrl: String,
        accountId: String,
        header: LazyMp4Header
    ): LazyMp4SampleIndex {
        synchronized(sampleIndexLock) {
            sampleIndexByKey[bookKey]?.let { existing ->
                if (existing.header === header) return existing
            }
            val reader = PagedByteRangeReader(
                delegate = OkHttpCachedByteRangeReader(cache, remoteUrl, accountId) { threadToken.get() },
                pageSizeBytes = 64 * 1024,
                maxCachedPages = 8
            )
            return LazyMp4SampleIndex(
                header = header,
                reader = reader,
                stszPageSamples = LazyMp4AdtsStreamer.STSZ_PAGE_SAMPLES,
                maxStszPages = LazyMp4AdtsStreamer.MAX_STSZ_PAGES
            ).also { sampleIndexByKey[bookKey] = it }
        }
    }

    private fun registerKey(remoteUrl: String, extensionHint: String, accountId: String): String {
        val ext = extensionHint.trim().lowercase().takeIf { it.startsWith(".") } ?: ".m4b"
        val cleanAcc = accountId.trim().ifEmpty { WebDavAccount.PRIMARY_ID }
        val mapKey = "$cleanAcc|$remoteUrl|$ext"
        val key = keyByTarget.computeIfAbsent(mapKey) {
            "book-${keySeq.incrementAndGet()}$ext"
        }
        targetByKey[key] = TargetEndpoint(remoteUrl = remoteUrl, accountId = cleanAcc)
        return key
    }

    private fun handleClient(socket: Socket) {
        activeSockets.add(socket)
        try {
            socket.use { conn ->
                conn.soTimeout = 30_000
                conn.tcpNoDelay = true
                val reader = BufferedReader(InputStreamReader(conn.getInputStream(), Charsets.ISO_8859_1))
                val rawOut = conn.getOutputStream()

                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) {
                    writeStatus(rawOut, 400, "Bad Request")
                    return
                }
                val method = parts[0].uppercase()
                val fullTarget = parts[1]
                val rawPath = fullTarget.substringBefore('?')
                val queryString = fullTarget.substringAfter('?', "")

                var rangeHeader: String? = null
                while (true) {
                    val headerLine = reader.readLine() ?: break
                    if (headerLine.isEmpty()) break
                    val colon = headerLine.indexOf(':')
                    if (colon > 0) {
                        val name = headerLine.substring(0, colon).trim()
                        if (name.equals("Range", ignoreCase = true)) {
                            rangeHeader = headerLine.substring(colon + 1).trim()
                        }
                    }
                }

                if (method != "GET" && method != "HEAD") {
                    writeStatus(rawOut, 405, "Method Not Allowed")
                    return
                }

                val lazyPrefix = "/lazy-aac/$sessionToken/"
                val streamPrefix = "/stream/$sessionToken/"

                when {
                    rawPath.startsWith(lazyPrefix) -> {
                        val bookKey = rawPath.removePrefix(lazyPrefix)
                        handleLazyAacRequest(method, bookKey, queryString, rawOut)
                    }
                    rawPath.startsWith(streamPrefix) -> {
                        val bookKey = rawPath.removePrefix(streamPrefix)
                        handleRangeStreamRequest(method, bookKey, rangeHeader, rawOut)
                    }
                    else -> {
                        writeStatus(rawOut, 403, "Forbidden")
                    }
                }
            }
        } finally {
            activeSockets.remove(socket)
        }
    }

    private fun handleLazyAacRequest(
        method: String,
        bookKey: String,
        queryString: String,
        rawOut: OutputStream
    ) {
        val target = targetByKey[bookKey]
        val header = lazyHeaderByKey[bookKey]
        if (target == null || header == null) {
            writeStatus(rawOut, 404, "Not Found")
            return
        }
        val remoteUrl = target.remoteUrl
        val accountId = target.accountId

        val startMs = parseQueryLong(queryString, "startMs") ?: 0L
        val responseHeaders = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: audio/aac\r\n")
            append("Cache-Control: no-cache\r\n")
            append("Connection: close\r\n\r\n")
        }
        rawOut.write(responseHeaders.toByteArray(Charsets.ISO_8859_1))
        rawOut.flush()
        if (method == "HEAD") return

        val token = CallCancellationToken()
        activeLazyToken.getAndSet(token)?.cancel()
        val sharedSampleIndex = getOrCreateSampleIndex(bookKey, remoteUrl, accountId, header)

        val bufferedOut = BufferedOutputStream(rawOut, 32 * 1024)
        threadToken.set(token)
        try {
            LazyMp4AdtsStreamer.streamFromMs(
                remoteUrl = remoteUrl,
                header = header,
                cache = cache,
                startMs = startMs,
                token = token,
                output = bufferedOut,
                sharedSampleIndex = sharedSampleIndex,
                accountId = accountId
            )
            runCatching { bufferedOut.flush() }
        } catch (_: IOException) {
            // Normal when libmpv closes socket on seek/stop.
            token.cancel()
        } catch (t: Throwable) {
            token.cancel()
            CoreLogger.w(TAG, "Lazy ADTS stream ended with error: ${t.message}")
        } finally {
            threadToken.remove()
            activeLazyToken.compareAndSet(token, null)
        }
    }

    private fun handleRangeStreamRequest(
        method: String,
        bookKey: String,
        rangeHeader: String?,
        rawOut: OutputStream
    ) {
        val target = targetByKey[bookKey]
        if (target == null) {
            writeStatus(rawOut, 404, "Not Found")
            return
        }
        val remoteUrl = target.remoteUrl
        val accountId = target.accountId

        val totalLength = try {
            cache.getContentLength(remoteUrl, accountId)
        } catch (t: Throwable) {
            CoreLogger.w(TAG, "Failed probing remote length: ${t.message}")
            writeStatus(rawOut, 502, "Bad Gateway")
            return
        }
        if (totalLength <= 0L) {
            writeStatus(rawOut, 502, "Bad Gateway")
            return
        }

        val parsedRange = parseRangeHeader(rangeHeader, totalLength)
        if (rangeHeader != null && parsedRange == null) {
            val headers = buildString {
                append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                append("Content-Range: bytes */$totalLength\r\n")
                append("Content-Length: 0\r\n")
                append("Connection: close\r\n\r\n")
            }
            rawOut.write(headers.toByteArray(Charsets.ISO_8859_1))
            rawOut.flush()
            return
        }

        val start = parsedRange?.first ?: 0L
        val end = parsedRange?.second ?: (totalLength - 1L)
        val responseLength = (end - start + 1L).coerceAtLeast(0L)
        val contentType = contentTypeForKey(bookKey)

        val responseHeaders = buildString {
            if (parsedRange != null) {
                append("HTTP/1.1 206 Partial Content\r\n")
                append("Content-Range: bytes $start-$end/$totalLength\r\n")
            } else {
                append("HTTP/1.1 200 OK\r\n")
            }
            append("Content-Type: $contentType\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $responseLength\r\n")
            append("Connection: close\r\n\r\n")
        }
        rawOut.write(responseHeaders.toByteArray(Charsets.ISO_8859_1))
        rawOut.flush()

        if (method == "HEAD" || responseLength == 0L) return

        val token = CallCancellationToken()
        try {
            cache.streamRange(
                url = remoteUrl,
                startOffset = start,
                endOffsetInclusive = end,
                token = token,
                accountId = accountId
            ) { bytes, len ->
                rawOut.write(bytes, 0, len)
                rawOut.flush()
            }
        } catch (_: IOException) {
            // Client (libmpv) closed socket on seek/stop — cancel upstream OkHttp call immediately.
            token.cancel()
        } catch (t: Throwable) {
            token.cancel()
            CoreLogger.w(TAG, "Range proxy stream error: ${t.message}")
        }
    }

    private fun parseQueryLong(query: String, key: String): Long? {
        if (query.isBlank()) return null
        return query.split('&')
            .firstOrNull { it.startsWith("$key=") }
            ?.substringAfter('=')
            ?.toLongOrNull()
    }

    private fun writeStatus(out: OutputStream, code: Int, reason: String) {
        val resp = "HTTP/1.1 $code $reason\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        runCatching {
            out.write(resp.toByteArray(Charsets.ISO_8859_1))
            out.flush()
        }
    }

    private fun parseRangeHeader(header: String?, totalLength: Long): Pair<Long, Long>? {
        if (header.isNullOrBlank()) return null
        val trimmed = header.trim()
        if (!trimmed.startsWith("bytes=", ignoreCase = true)) return null
        val spec = trimmed.substring(6).substringBefore(',').trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return null

        val startStr = spec.substring(0, dash).trim()
        val endStr = spec.substring(dash + 1).trim()

        return if (startStr.isEmpty()) {
            val suffix = endStr.toLongOrNull() ?: return null
            if (suffix <= 0L) return null
            val start = (totalLength - suffix).coerceAtLeast(0L)
            start to (totalLength - 1L)
        } else {
            val start = startStr.toLongOrNull() ?: return null
            if (start < 0L || start >= totalLength) return null
            val end = if (endStr.isEmpty()) {
                totalLength - 1L
            } else {
                val parsedEnd = endStr.toLongOrNull() ?: return null
                min(parsedEnd, totalLength - 1L)
            }
            if (end < start) return null
            start to end
        }
    }

    private fun contentTypeForKey(key: String): String = when {
        key.endsWith(".mp3", ignoreCase = true) -> "audio/mpeg"
        key.endsWith(".aac", ignoreCase = true) -> "audio/aac"
        else -> "audio/mp4"
    }

    override fun close() {
        running.set(false)
        cancelActiveLazyStream()
        for (sock in activeSockets.toList()) {
            runCatching { sock.close() }
        }
        activeSockets.clear()
        runCatching { serverSocket?.close() }
        workerPool.shutdownNow()
    }

    private companion object {
        const val TAG = "LocalWebDavRangeProxy"
        const val MAX_CACHED_SAMPLE_INDEXES = 6
    }
}
