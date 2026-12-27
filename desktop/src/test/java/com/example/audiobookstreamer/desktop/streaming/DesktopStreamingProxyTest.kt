package com.example.audiobookstreamer.desktop.streaming

import com.example.audiobookstreamer.data.model.WebDavSettings
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class DesktopStreamingProxyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `local proxy serves HTTP 206 from disk cache, reuses cached blocks, and blocks invalid tokens`() {
        val payload = ByteArray(128 * 1024) { i -> (i * 31 + 7).toByte() }
        val originHits = AtomicInteger(0)
        val running = AtomicBoolean(true)

        val originServer = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        val originPort = originServer.localPort
        val originThread = Thread {
            while (running.get() && !originServer.isClosed) {
                val socket = runCatching { originServer.accept() }.getOrNull() ?: break
                socket.use { conn ->
                    val reader = BufferedReader(InputStreamReader(conn.getInputStream()))
                    val reqLine = reader.readLine() ?: return@use
                    val method = reqLine.substringBefore(' ')
                    var rangeHeader: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Range:", ignoreCase = true)) {
                            rangeHeader = line.substringAfter(':').trim()
                        }
                    }
                    originHits.incrementAndGet()
                    val out = conn.getOutputStream()
                    if (method == "HEAD") {
                        out.write(
                            ("HTTP/1.1 200 OK\r\nAccept-Ranges: bytes\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n")
                                .toByteArray()
                        )
                    } else if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                        val parts = rangeHeader.removePrefix("bytes=").split('-')
                        val start = parts[0].toInt()
                        val end = parts.getOrNull(1)?.takeIf { it.isNotEmpty() }?.toInt()
                            ?.coerceAtMost(payload.lastIndex) ?: payload.lastIndex
                        val slice = payload.copyOfRange(start, end + 1)
                        out.write(
                            (
                                "HTTP/1.1 206 Partial Content\r\n" +
                                    "Accept-Ranges: bytes\r\n" +
                                    "Content-Range: bytes $start-$end/${payload.size}\r\n" +
                                    "Content-Length: ${slice.size}\r\n" +
                                    "Connection: close\r\n\r\n"
                                ).toByteArray()
                        )
                        out.write(slice)
                    } else {
                        out.write(
                            ("HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n")
                                .toByteArray()
                        )
                        out.write(payload)
                    }
                    out.flush()
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val cacheDir = File(tempFolder.root, "audio_cache")
            val remoteUrl = "http://127.0.0.1:$originPort/MyBook.m4b"
            val diskCache = DesktopDiskRangeCache(
                cacheDir = cacheDir,
                settingsProvider = {
                    WebDavSettings(
                        baseUrl = "http://127.0.0.1:$originPort/",
                        username = "u",
                        password = "p"
                    )
                },
                blockSizeBytes = 32 * 1024
            )
            LocalWebDavRangeProxy(diskCache).use { proxy ->
                proxy.start()
                val proxyUrl = proxy.proxyUrlFor(remoteUrl, ".m4b")
                val client = OkHttpClient()

                // 1. Valid range read via proxy
                val req1 = Request.Builder().url(proxyUrl).header("Range", "bytes=1000-2099").build()
                client.newCall(req1).execute().use { resp ->
                    assertEquals(206, resp.code)
                    assertEquals("bytes 1000-2099/${payload.size}", resp.header("Content-Range"))
                    assertArrayEquals(payload.copyOfRange(1000, 2100), resp.body.bytes())
                }
                val hitsAfterFirst = originHits.get()
                assertTrue(hitsAfterFirst >= 1)

                // 2. Second read within the same 32 KB block must come 100% from disk cache (0 new origin hits!)
                val req2 = Request.Builder().url(proxyUrl).header("Range", "bytes=4000-4999").build()
                client.newCall(req2).execute().use { resp ->
                    assertEquals(206, resp.code)
                    assertArrayEquals(payload.copyOfRange(4000, 5000), resp.body.bytes())
                }
                assertEquals(hitsAfterFirst, originHits.get())
                assertTrue(diskCache.currentCacheSizeBytes() >= 32 * 1024L)

                // 3. Invalid session token must be rejected with 403 Forbidden
                val badUrl = "http://127.0.0.1:${proxy.port}/stream/wrong-token/book-1.m4b"
                client.newCall(Request.Builder().url(badUrl).build()).execute().use { resp ->
                    assertEquals(403, resp.code)
                }

                diskCache.clearAll()
                assertEquals(0L, diskCache.currentCacheSizeBytes())
            }
        } finally {
            running.set(false)
            runCatching { originServer.close() }
            originThread.join(1_000L)
        }
    }

    @Test
    fun `mid-block seek starts HTTP Range at exact cursor offset and caches subsequent aligned blocks`() {
        val blockSize = 32 * 1024
        val payload = ByteArray(blockSize * 3) { i -> ((i * 17 + 3) and 0xFF).toByte() }
        val recordedRanges = java.util.Collections.synchronizedList(ArrayList<String>())
        val running = AtomicBoolean(true)

        val originServer = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        val originPort = originServer.localPort
        val originThread = Thread {
            while (running.get() && !originServer.isClosed) {
                val socket = runCatching { originServer.accept() }.getOrNull() ?: break
                socket.use { conn ->
                    val reader = BufferedReader(InputStreamReader(conn.getInputStream()))
                    reader.readLine() ?: return@use
                    var rangeHeader: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Range:", ignoreCase = true)) {
                            rangeHeader = line.substringAfter(':').trim()
                        }
                    }
                    if (rangeHeader != null) recordedRanges.add(rangeHeader)
                    val parts = rangeHeader!!.removePrefix("bytes=").split('-')
                    val start = parts[0].toInt()
                    val end = parts[1].toInt().coerceAtMost(payload.lastIndex)
                    val slice = payload.copyOfRange(start, end + 1)
                    val out = conn.getOutputStream()
                    out.write(
                        ("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $start-$end/${payload.size}\r\nContent-Length: ${slice.size}\r\nConnection: close\r\n\r\n")
                            .toByteArray()
                    )
                    out.write(slice)
                    out.flush()
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val cacheDir = File(tempFolder.root, "unaligned_cache")
            val remoteUrl = "http://127.0.0.1:$originPort/SeekBook.m4b"
            val diskCache = DesktopDiskRangeCache(
                cacheDir = cacheDir,
                settingsProvider = { WebDavSettings("http://127.0.0.1:$originPort/", "u", "p") },
                blockSizeBytes = blockSize,
                maxCoalescedFetchBytes = blockSize * 3
            )
            // Start 24 KB into block 0 (> 16 KB threshold) and read through block 1
            val seekOffset = 24 * 1024L
            val readLen = 40 * 1024
            val result = diskCache.readRange(remoteUrl, seekOffset, readLen)
            assertArrayEquals(payload.copyOfRange(seekOffset.toInt(), seekOffset.toInt() + readLen), result)
            // Must start HTTP Range at exact cursor offset (24576), NOT 0!
            assertTrue("Expected unaligned Range starting at $seekOffset, got $recordedRanges", recordedRanges.first().startsWith("bytes=$seekOffset-"))

            // Block 1 (32KB..64KB) was crossed completely and must now be cached on disk (0 new hits!)
            val hitsBefore = recordedRanges.size
            val cachedBlock1Slice = diskCache.readRange(remoteUrl, blockSize.toLong() + 100L, 2048)
            assertArrayEquals(payload.copyOfRange(blockSize + 100, blockSize + 2148), cachedBlock1Slice)
            assertEquals(hitsBefore, recordedRanges.size)
        } finally {
            running.set(false)
            runCatching { originServer.close() }
            originThread.join(1_000L)
        }
    }

    @Test
    fun `mid-stream TCP drop during coalesced range resumes bit-exactly with zero duplicated bytes`() {
        val blockSize = 32 * 1024
        val payload = ByteArray(blockSize * 4) { i -> ((i * 29 + 11) and 0xFF).toByte() }
        val attemptCount = AtomicInteger(0)
        val running = AtomicBoolean(true)

        val originServer = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        val originPort = originServer.localPort
        val originThread = Thread {
            while (running.get() && !originServer.isClosed) {
                val socket = runCatching { originServer.accept() }.getOrNull() ?: break
                socket.use { conn ->
                    val reader = BufferedReader(InputStreamReader(conn.getInputStream()))
                    reader.readLine() ?: return@use
                    var rangeHeader: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Range:", ignoreCase = true)) {
                            rangeHeader = line.substringAfter(':').trim()
                        }
                    }
                    val parts = rangeHeader!!.removePrefix("bytes=").split('-')
                    val start = parts[0].toInt()
                    val end = parts[1].toInt().coerceAtMost(payload.lastIndex)
                    val fullSlice = payload.copyOfRange(start, end + 1)
                    val out = conn.getOutputStream()
                    out.write(
                        (
                            "HTTP/1.1 206 Partial Content\r\n" +
                                "Content-Range: bytes $start-$end/${payload.size}\r\n" +
                                "Content-Length: ${fullSlice.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            ).toByteArray()
                    )
                    // First attempt drops the TCP connection halfway through block 1 (~44 KB sent out of 128 KB)!
                    if (attemptCount.incrementAndGet() == 1) {
                        out.write(fullSlice, 0, blockSize + 12 * 1024)
                        out.flush()
                    } else {
                        out.write(fullSlice)
                        out.flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val cacheDir = File(tempFolder.root, "retry_exact_cache")
            val remoteUrl = "http://127.0.0.1:$originPort/DropBook.m4b"
            val diskCache = DesktopDiskRangeCache(
                cacheDir = cacheDir,
                settingsProvider = { WebDavSettings("http://127.0.0.1:$originPort/", "u", "p") },
                blockSizeBytes = blockSize,
                maxCoalescedFetchBytes = blockSize * 4
            )
            val received = java.io.ByteArrayOutputStream()
            diskCache.streamRange(
                url = remoteUrl,
                startOffset = 0L,
                endOffsetInclusive = payload.lastIndex.toLong()
            ) { bytes, len ->
                received.write(bytes, 0, len)
            }

            assertTrue("Expected at least 2 origin attempts due to mid-stream drop", attemptCount.get() >= 2)
            assertEquals("Streamed byte count must match payload exactly (no duplicates or gaps)", payload.size, received.size())
            assertArrayEquals(payload, received.toByteArray())

            // Re-reading from disk cache must also be bit-exact with 0 new origin requests
            val hitsAfter = attemptCount.get()
            assertArrayEquals(payload, diskCache.readRange(remoteUrl, 0L, payload.size))
            assertEquals(hitsAfter, attemptCount.get())
        } finally {
            running.set(false)
            runCatching { originServer.close() }
            originThread.join(1_000L)
        }
    }
}
