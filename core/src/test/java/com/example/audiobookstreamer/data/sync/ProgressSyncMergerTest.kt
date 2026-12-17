package com.example.audiobookstreamer.data.sync

import com.example.audiobookstreamer.data.storage.BookProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressSyncMergerTest {

    @Test
    fun `snapshot json roundtrip normalizes relative paths and clamps playback speed`() {
        val snapshot = ProgressSyncSnapshot(
            updatedAtMs = 5_000L,
            books = mapOf(
                "Fiction/The Safekeep.m4b" to SyncBookEntry(
                    relativePath = "Fiction/The Safekeep.m4b",
                    title = "The Safekeep.m4b",
                    positionMs = 123_456L,
                    durationMs = 9_000_000L,
                    playbackSpeed = 1.25f,
                    updatedAtMs = 5_000L,
                    deviceName = "Windows"
                )
            )
        )
        val raw = snapshot.toJsonString()
        val parsed = ProgressSyncSnapshot.fromJsonString(raw)
        assertEquals(1, parsed.books.size)
        val book = parsed.books["Fiction/The Safekeep.m4b"]!!
        assertEquals(123_456L, book.positionMs)
        assertEquals(1.25f, book.playbackSpeed, 0.001f)
        assertEquals("Windows", book.deviceName)
        assertEquals("Fiction/Book.m4b", ProgressSyncSnapshot.normalizeRelativePath("/Fiction\\Book.m4b"))
    }

    @Test
    fun `merger picks newer remote entry for local and pushes newer local entry to remote`() {
        val local = listOf(
            BookProgress(
                bookId = "https://dav/BookA.m4b",
                title = "BookA.m4b",
                relativePath = "BookA.m4b",
                positionMs = 10_000L,
                durationMs = 600_000L,
                lastPlayedAt = 10_000L,
                playbackSpeed = 1.0f
            ),
            BookProgress(
                bookId = "https://dav/BookB.m4b",
                title = "BookB.m4b",
                relativePath = "BookB.m4b",
                positionMs = 80_000L,
                durationMs = 900_000L,
                lastPlayedAt = 50_000L,
                playbackSpeed = 1.5f
            )
        )
        val remote = ProgressSyncSnapshot(
            updatedAtMs = 40_000L,
            books = mapOf(
                "BookA.m4b" to SyncBookEntry(
                    relativePath = "BookA.m4b",
                    title = "BookA.m4b",
                    positionMs = 45_000L,
                    durationMs = 0L,
                    playbackSpeed = 1.25f,
                    updatedAtMs = 40_000L,
                    deviceName = "Android"
                ),
                "BookB.m4b" to SyncBookEntry(
                    relativePath = "BookB.m4b",
                    title = "BookB.m4b",
                    positionMs = 20_000L,
                    durationMs = 900_000L,
                    playbackSpeed = 1.0f,
                    updatedAtMs = 20_000L,
                    deviceName = "Android"
                )
            )
        )

        val result = ProgressSyncMerger.merge(local, remote, deviceName = "Windows")
        assertTrue(result.needsRemotePush)
        assertEquals(1, result.updatesForLocal.size)
        assertEquals("BookA.m4b", result.updatesForLocal[0].relativePath)
        assertEquals(45_000L, result.updatesForLocal[0].positionMs)
        assertEquals(600_000L, result.updatesForLocal[0].durationMs) // preserves local known duration
        assertEquals(80_000L, result.mergedRemoteBooks["BookB.m4b"]?.positionMs)
        assertEquals(1.5f, result.mergedRemoteBooks["BookB.m4b"]!!.playbackSpeed, 0.001f)
    }

    @Test
    fun `identical local and remote entries do not trigger redundant push`() {
        val local = listOf(
            BookProgress("https://dav/A.m4b", "A.m4b", "A.m4b", 30_000L, 500_000L, 100_000L, 1.2f)
        )
        val remote = ProgressSyncSnapshot(
            updatedAtMs = 100_000L,
            books = mapOf(
                "A.m4b" to SyncBookEntry("A.m4b", "A.m4b", 30_000L, 500_000L, 1.2f, 100_000L, "Android")
            )
        )
        val result = ProgressSyncMerger.merge(local, remote, "Windows")
        assertFalse(result.needsRemotePush)
        assertTrue(result.updatesForLocal.isEmpty())
    }
}
