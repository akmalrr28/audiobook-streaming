package com.example.audiobookstreamer.data.model

import com.example.audiobookstreamer.data.storage.BookProgress
import com.example.audiobookstreamer.data.sync.ProgressSyncMerger
import com.example.audiobookstreamer.data.sync.ProgressSyncSnapshot
import com.example.audiobookstreamer.player.BasicAuthInterceptor
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class BookIdentityAndAccountTest {

    @Test
    fun `primary bookId preserves legacy raw url and secondary scopes by deterministic accountId`() {
        val url = "https://app.koofr.net/dav/Koofr/Audiobook/Dune.m4b"
        assertEquals(url, BookIdentity.buildBookId(WebDavAccount.PRIMARY_ID, url))
        assertEquals(WebDavAccount.PRIMARY_ID, BookIdentity.extractAccountId(url))
        assertEquals(url, BookIdentity.extractRemoteUrl(url))

        val idAndroid = WebDavAccount.deterministicId("https://app.koofr.net/dav/Koofr/", "User2@Example.com")
        val idWindows = WebDavAccount.deterministicId("https://app.koofr.net/dav/Koofr", "user2@example.com")
        assertEquals(idAndroid, idWindows)
        assertTrue(idAndroid.startsWith("acct_"))

        val scoped = BookIdentity.buildBookId(idAndroid, url)
        assertTrue(scoped.startsWith("acc://$idAndroid|"))
        assertEquals(idAndroid, BookIdentity.extractAccountId(scoped))
        assertEquals(url, BookIdentity.extractRemoteUrl(scoped))
    }

    @Test
    fun `account codec round-trips encrypted passwords and synthesizes legacy primary`() {
        val legacy = WebDavSettings(
            baseUrl = "https://app.koofr.net/dav/Koofr/",
            username = "first@test.com",
            password = "secret1"
        )
        assertEquals(1, legacy.effectiveAccounts.size)
        assertEquals(WebDavAccount.PRIMARY_ID, legacy.primaryAccount?.id)

        val second = WebDavAccount(
            id = WebDavAccount.deterministicId("https://app.koofr.net/dav/Koofr/", "second@test.com"),
            name = "Koofr 2",
            baseUrl = "https://app.koofr.net/dav/Koofr/",
            username = "second@test.com",
            password = "secret2",
            enabled = true,
            isPrimary = false
        )
        val encoded = WebDavAccountCodec.encodeToJsonString(listOf(legacy.primaryAccount!!, second)) { "enc:${it.reversed()}" }
        assertFalse(encoded.contains("secret1"))
        assertFalse(encoded.contains("secret2"))

        val decoded = WebDavAccountCodec.decodeFromJsonString(encoded) { it.removePrefix("enc:").reversed() }
        assertEquals(2, decoded.size)
        assertEquals("secret1", decoded[0].password)
        assertTrue(decoded[0].isPrimary)
        assertEquals("secret2", decoded[1].password)
        assertFalse(decoded[1].isPrimary)
    }

    @Test
    fun `BasicAuthInterceptor selects per-account credentials on identical host and strips internal header`() {
        val lastAuthHeader = AtomicReference<String?>(null)
        val leakedInternalHeader = AtomicReference<String?>(null)
        val running = AtomicBoolean(true)

        val server = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        val port = server.localPort
        val thread = Thread {
            while (running.get() && !server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { conn ->
                    val reader = BufferedReader(InputStreamReader(conn.getInputStream()))
                    reader.readLine() ?: return@use
                    var auth: String? = null
                    var internal: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Authorization:", ignoreCase = true)) {
                            auth = line.substringAfter(':').trim()
                        }
                        if (line.startsWith(BasicAuthInterceptor.HEADER_ACCOUNT_ID, ignoreCase = true)) {
                            internal = line.substringAfter(':').trim()
                        }
                    }
                    lastAuthHeader.set(auth)
                    leakedInternalHeader.set(internal)
                    conn.getOutputStream().write(
                        "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK".toByteArray()
                    )
                    conn.getOutputStream().flush()
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val baseUrl = "http://127.0.0.1:$port/dav/"
            val acc1 = WebDavAccount(WebDavAccount.PRIMARY_ID, "Acc 1", baseUrl, "user1", "pass1", true, true)
            val acc2 = WebDavAccount("acct_second", "Acc 2", baseUrl, "user2", "pass2", true, false)
            val settings = WebDavSettings(accounts = listOf(acc1, acc2))

            val client = OkHttpClient.Builder()
                .addInterceptor(BasicAuthInterceptor(settingsProvider = { settings }))
                .build()

            client.newCall(Request.Builder().url("${baseUrl}Book.m4b").build()).execute().close()
            assertEquals(Credentials.basic("user1", "pass1"), lastAuthHeader.get())
            assertNull(leakedInternalHeader.get())

            client.newCall(
                Request.Builder()
                    .url("${baseUrl}Book.m4b")
                    .header(BasicAuthInterceptor.HEADER_ACCOUNT_ID, "acct_second")
                    .build()
            ).execute().close()
            assertEquals(Credentials.basic("user2", "pass2"), lastAuthHeader.get())
            assertNull(leakedInternalHeader.get())
        } finally {
            running.set(false)
            runCatching { server.close() }
            thread.join(1_000L)
        }
    }

    @Test
    fun `ProgressSyncMerger keeps identical relativePath separate across primary and secondary accounts`() {
        val acc2Id = WebDavAccount.deterministicId("https://app.koofr.net/dav/Koofr/", "user2@test.com")
        val primaryProgress = BookProgress(
            bookId = "https://app.koofr.net/dav/Koofr/Audiobook/Book.m4b",
            title = "Book.m4b",
            relativePath = "Audiobook/Book.m4b",
            positionMs = 10_000L,
            durationMs = 100_000L,
            lastPlayedAt = 5_000L
        )
        val secondaryProgress = BookProgress(
            bookId = BookIdentity.buildBookId(acc2Id, "https://app.koofr.net/dav/Koofr/Audiobook/Book.m4b"),
            title = "Book.m4b",
            relativePath = "Audiobook/Book.m4b",
            positionMs = 55_000L,
            durationMs = 100_000L,
            lastPlayedAt = 6_000L
        )

        val merged = ProgressSyncMerger.merge(
            localProgress = listOf(primaryProgress, secondaryProgress),
            remoteSnapshot = ProgressSyncSnapshot(),
            deviceName = "Test"
        )
        assertEquals(2, merged.mergedRemoteBooks.size)
        assertEquals(10_000L, merged.mergedRemoteBooks["Audiobook/Book.m4b"]?.positionMs)
        assertEquals(55_000L, merged.mergedRemoteBooks["$acc2Id::Audiobook/Book.m4b"]?.positionMs)

        val roundTripped = ProgressSyncSnapshot.fromJsonString(
            ProgressSyncSnapshot(updatedAtMs = 7_000L, books = merged.mergedRemoteBooks).toJsonString()
        )
        assertEquals(2, roundTripped.books.size)
        assertEquals(WebDavAccount.PRIMARY_ID, roundTripped.books["Audiobook/Book.m4b"]?.accountId)
        assertEquals(acc2Id, roundTripped.books["$acc2Id::Audiobook/Book.m4b"]?.accountId)
    }
}
