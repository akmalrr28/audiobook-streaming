package com.example.audiobookstreamer.desktop.data

import com.example.audiobookstreamer.data.model.BookIdentity
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.storage.SecretCipher
import com.example.audiobookstreamer.desktop.streaming.DesktopDiskRangeCache
import com.example.audiobookstreamer.desktop.streaming.LocalWebDavRangeProxy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

class DesktopMultiAccountTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val fakeCipher = object : SecretCipher {
        override fun encrypt(plainText: String): String = "ENC:$plainText"
        override fun decrypt(encryptedPayload: String): String = encryptedPayload.removePrefix("ENC:")
    }

    @Test
    fun `legacy single-account settings migrate cleanly and persist multiple accounts encrypted`() = runBlocking {
        val settingsFile = File(tempFolder.root, "settings.json")
        settingsFile.writeText(
            """
            {
              "base_url": "https://app.koofr.net/dav/Koofr/",
              "username": "first@example.com",
              "password_encrypted": "ENC:pass1"
            }
            """.trimIndent(),
            Charsets.UTF_8
        )

        val repo = DesktopSettingsRepository(settingsFile, fakeCipher)
        val initial = repo.currentSettings()
        assertEquals(1, initial.effectiveAccounts.size)
        assertEquals(WebDavAccount.PRIMARY_ID, initial.effectiveAccounts[0].id)
        assertEquals("pass1", initial.effectiveAccounts[0].password)

        val secondId = WebDavAccount.deterministicId("https://app.koofr.net/dav/Koofr/", "second@example.com")
        repo.upsertAccount(
            WebDavAccount(
                id = secondId,
                name = "Koofr 2",
                baseUrl = "https://app.koofr.net/dav/Koofr/",
                username = "second@example.com",
                password = "pass2",
                enabled = true,
                isPrimary = false
            )
        )

        val rawJson = settingsFile.readText(Charsets.UTF_8)
        assertFalse(rawJson.contains("\"pass1\""))
        assertFalse(rawJson.contains("\"pass2\""))

        val reloaded = DesktopSettingsRepository(settingsFile, fakeCipher).currentSettings()
        assertEquals(2, reloaded.effectiveAccounts.size)
        assertEquals("first@example.com", reloaded.findAccount(WebDavAccount.PRIMARY_ID)?.username)
        assertEquals("second@example.com", reloaded.findAccount(secondId)?.username)
        assertEquals("pass2", reloaded.findAccount(secondId)?.password)
    }

    @Test
    fun `two accounts sharing identical URL stay isolated in cache and send distinct Basic Auth`() = runBlocking {
        val payloadA = ByteArray(16 * 1024) { 0x11 }
        val payloadB = ByteArray(16 * 1024) { 0x22 }
        val running = AtomicBoolean(true)

        val server = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        val port = server.localPort
        val authA = Credentials.basic("userA", "passA")
        val authB = Credentials.basic("userB", "passB")
        val thread = Thread {
            while (running.get() && !server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { conn ->
                    val reader = BufferedReader(InputStreamReader(conn.getInputStream()))
                    val reqLine = reader.readLine() ?: return@use
                    val method = reqLine.substringBefore(' ')
                    var auth: String? = null
                    var rangeHeader: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Authorization:", ignoreCase = true)) {
                            auth = line.substringAfter(':').trim()
                        }
                        if (line.startsWith("Range:", ignoreCase = true)) {
                            rangeHeader = line.substringAfter(':').trim()
                        }
                    }
                    val body = when (auth) {
                        authA -> payloadA
                        authB -> payloadB
                        else -> {
                            conn.getOutputStream().write("HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            conn.getOutputStream().flush()
                            return@use
                        }
                    }
                    val out = conn.getOutputStream()
                    if (method == "HEAD") {
                        out.write("HTTP/1.1 200 OK\r\nAccept-Ranges: bytes\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    } else if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                        val parts = rangeHeader.removePrefix("bytes=").split('-')
                        val start = parts[0].toInt()
                        val end = parts[1].toInt().coerceAtMost(body.lastIndex)
                        val slice = body.copyOfRange(start, end + 1)
                        out.write("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $start-$end/${body.size}\r\nContent-Length: ${slice.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        out.write(slice)
                    }
                    out.flush()
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val baseUrl = "http://127.0.0.1:$port/dav/"
            val sameFileUrl = "${baseUrl}Book.m4b"
            val accA = WebDavAccount(WebDavAccount.PRIMARY_ID, "Koofr 1", baseUrl, "userA", "passA", true, true)
            val accB = WebDavAccount("acct_b", "Koofr 2", baseUrl, "userB", "passB", true, false)
            val settings = WebDavSettings(accounts = listOf(accA, accB))

            val cache = DesktopDiskRangeCache(
                cacheDir = File(tempFolder.root, "multi_cache"),
                settingsProvider = { settings },
                blockSizeBytes = 8 * 1024
            )
            LocalWebDavRangeProxy(cache).use { proxy ->
                proxy.start()
                val proxyA = proxy.proxyUrlFor(sameFileUrl, ".m4b", accA.id)
                val proxyB = proxy.proxyUrlFor(sameFileUrl, ".m4b", accB.id)
                assertTrue(proxyA != proxyB)

                val client = OkHttpClient()
                val bytesA = client.newCall(
                    Request.Builder().url(proxyA).header("Range", "bytes=0-1023").build()
                ).execute().use { it.body.bytes() }
                val bytesB = client.newCall(
                    Request.Builder().url(proxyB).header("Range", "bytes=0-1023").build()
                ).execute().use { it.body.bytes() }

                assertArrayEquals(payloadA.copyOfRange(0, 1024), bytesA)
                assertArrayEquals(payloadB.copyOfRange(0, 1024), bytesB)
            }

            // Also verify SqliteLibraryBookStore stores both books without colliding
            val db = DesktopDatabase(File(tempFolder.root, "multi.db"))
            val store = SqliteLibraryBookStore(db)
            store.replaceCachedBooks(
                listOf(
                    WebDavItem("Book.m4b", sameFileUrl, "Book.m4b", false, 16384L, accA.id, BookIdentity.buildBookId(accA.id, sameFileUrl)),
                    WebDavItem("Book.m4b", sameFileUrl, "Book.m4b", false, 16384L, accB.id, BookIdentity.buildBookId(accB.id, sameFileUrl))
                )
            )
            val savedBooks = store.observeCachedBooks().first()
            assertEquals(2, savedBooks.size)
            assertEquals(setOf(accA.id, accB.id), savedBooks.map { it.accountId }.toSet())
            db.close()
        } finally {
            running.set(false)
            runCatching { server.close() }
            thread.join(1_000L)
        }
    }
}
