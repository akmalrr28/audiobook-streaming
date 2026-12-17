package com.example.audiobookstreamer.data.sync

import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.storage.BookProgress
import com.example.audiobookstreamer.data.storage.BookProgressStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class WebDavProgressSyncManagerTest {

    private class InMemoryProgressStore(
        initial: List<BookProgress>
    ) : BookProgressStore {
        private val map = initial.associateBy { it.bookId }.toMutableMap()
        override fun observeLastPlayed(): Flow<BookProgress?> = flowOf(map.values.maxByOrNull { it.lastPlayedAt })
        override fun observeAllByBookId(): Flow<Map<String, BookProgress>> = flowOf(map.toMap())
        override suspend fun getAll(): List<BookProgress> = map.values.toList()
        override suspend fun getProgress(bookId: String): BookProgress? = map[bookId]
        override suspend fun upsert(progress: BookProgress) { map[progress.bookId] = progress }
        override suspend fun updatePlaybackSpeed(bookId: String, playbackSpeed: Float) {
            map[bookId]?.let { map[bookId] = it.copy(playbackSpeed = playbackSpeed) }
        }
        override suspend fun resetProgress(bookId: String) {
            map[bookId]?.let { map[bookId] = it.copy(positionMs = 0L) }
        }
    }

    @Test
    fun `recovers automatically from Koofr HTTP 423 Locked via temp PUT and MOVE Overwrite`() = runBlocking {
        val running = AtomicBoolean(true)
        val moveReceived = AtomicBoolean(false)
        val directPutCount = AtomicInteger(0)

        val server = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        val port = server.localPort
        val thread = Thread {
            while (running.get() && !server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use { conn ->
                    val reader = BufferedReader(InputStreamReader(conn.getInputStream()))
                    val reqLine = reader.readLine() ?: return@use
                    val parts = reqLine.split(' ')
                    val method = parts[0]
                    val path = parts[1]
                    var contentLength = 0
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length:", ignoreCase = true)) {
                            contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                        }
                    }
                    if (contentLength > 0) {
                        val buf = CharArray(contentLength)
                        var read = 0
                        while (read < contentLength) {
                            val n = reader.read(buf, read, contentLength - read)
                            if (n <= 0) break
                            read += n
                        }
                    }

                    val out = conn.getOutputStream()
                    when {
                        method == "GET" && path.endsWith("progress-sync.json") -> {
                            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                        method == "PUT" && path.endsWith("progress-sync.json") -> {
                            directPutCount.incrementAndGet()
                            // Simulate Koofr stale 423 lock on direct overwrite
                            out.write("HTTP/1.1 423 Locked\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                        method == "PUT" && path.endsWith("progress-sync.tmp") -> {
                            out.write("HTTP/1.1 201 Created\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                        method == "MOVE" && path.endsWith("progress-sync.tmp") -> {
                            moveReceived.set(true)
                            out.write("HTTP/1.1 204 No Content\r\nETag: \"v2\"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                        else -> {
                            out.write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                    }
                    out.flush()
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val store = InMemoryProgressStore(
                listOf(
                    BookProgress(
                        bookId = "http://127.0.0.1:$port/Audiobook/Test.m4b",
                        title = "Test.m4b",
                        relativePath = "Audiobook/Test.m4b",
                        positionMs = 60_000L,
                        durationMs = 600_000L,
                        lastPlayedAt = 10_000L,
                        playbackSpeed = 1.25f
                    )
                )
            )
            val manager = WebDavProgressSyncManager(deviceName = "Test-PC")
            val result = manager.sync(
                settings = WebDavSettings("http://127.0.0.1:$port/", "u", "p", progressSyncEnabled = true),
                progressStore = store,
                pushIfDirty = true,
                forcePull = true
            )
            assertTrue("Expected sync to succeed via 423 recovery", result.isSuccess)
            assertTrue("Expected direct PUT to hit 423 first", directPutCount.get() >= 1)
            assertTrue("Expected atomic temp PUT + MOVE recovery", moveReceived.get())
            assertTrue(manager.state.value is SyncState.Synced)
        } finally {
            running.set(false)
            runCatching { server.close() }
            thread.join(1_000L)
        }
    }
}
