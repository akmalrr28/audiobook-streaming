package com.example.audiobookstreamer.data.progress

import com.example.audiobookstreamer.data.db.BookProgressDao
import com.example.audiobookstreamer.data.db.BookProgressEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProgressRepositoryTest {

    private class FakeBookProgressDao : BookProgressDao {
        private val entries = MutableStateFlow<Map<String, BookProgressEntity>>(emptyMap())

        override suspend fun upsert(progress: BookProgressEntity) {
            entries.value = entries.value + (progress.bookId to progress)
        }

        override suspend fun getByBookId(bookId: String): BookProgressEntity? {
            return entries.value[bookId]
        }

        override fun observeLastPlayed(): Flow<BookProgressEntity?> {
            return entries.map { map ->
                map.values.maxByOrNull { it.lastPlayedAt }
            }
        }

        override fun observeAll(): Flow<List<BookProgressEntity>> {
            return entries.map { it.values.toList() }
        }

        override suspend fun updatePlaybackSpeed(bookId: String, speed: Float) {
            val current = entries.value[bookId] ?: return
            entries.value = entries.value + (bookId to current.copy(playbackSpeed = speed))
        }

        override suspend fun resetPosition(bookId: String, updatedAtMs: Long) {
            val current = entries.value[bookId] ?: return
            entries.value = entries.value + (bookId to current.copy(positionMs = 0L, lastPlayedAt = updatedAtMs))
        }
    }

    @Test
    fun savesReadsAndTracksMostRecentlyPlayedBook() = runBlocking {
        var now = 1_000L
        val repo = ProgressRepository(FakeBookProgressDao(), clockMs = { now })

        repo.saveProgress(
            bookId = "https://app.koofr.net/dav/Koofr/Book1.m4b",
            title = "Book 1",
            relativePath = "Book1.m4b",
            positionMs = 120_000L,
            durationMs = 600_000L
        )
        now = 2_000L
        repo.saveProgress(
            bookId = "https://app.koofr.net/dav/Koofr/Book2.m4b",
            title = "Book 2",
            relativePath = "Book2.m4b",
            positionMs = 45_000L,
            durationMs = 300_000L
        )

        val lastPlayed = repo.observeLastPlayed().first()
        assertEquals("https://app.koofr.net/dav/Koofr/Book2.m4b", lastPlayed?.bookId)
        assertEquals(45_000L, repo.getProgress("https://app.koofr.net/dav/Koofr/Book2.m4b")?.positionMs)
        assertEquals(2, repo.observeAllByBookId().first().size)
    }

    @Test
    fun ignoresBlankBookIdAndClampsNegativeTimestamps() = runBlocking {
        val repo = ProgressRepository(FakeBookProgressDao(), clockMs = { 5_000L })
        repo.saveProgress("", "Empty", "", 100L, 1000L)
        assertNull(repo.observeLastPlayed().first())

        repo.saveProgress("https://example.com/a.m4b", "Book A", "a.m4b", -25L, -10L)
        val saved = repo.getProgress("https://example.com/a.m4b")
        assertEquals(0L, saved?.positionMs)
        assertEquals(0L, saved?.durationMs)
    }

    @Test
    fun updatesPlaybackSpeedPerBookWithoutAlteringPosition() = runBlocking {
        val repo = ProgressRepository(FakeBookProgressDao(), clockMs = { 5_000L })
        val bookA = "https://example.com/a.m4b"
        val bookB = "https://example.com/b.m4b"

        repo.saveProgress(bookA, "Book A", "a.m4b", 90_000L, 500_000L, playbackSpeed = 1.0f)
        repo.saveProgress(bookB, "Book B", "b.m4b", 12_000L, 500_000L, playbackSpeed = 1.0f)

        repo.updatePlaybackSpeed(bookA, 1.75f)

        assertEquals(1.75f, repo.getProgress(bookA)?.playbackSpeed ?: 0f, 0.001f)
        assertEquals(90_000L, repo.getProgress(bookA)?.positionMs)
        assertEquals(1.0f, repo.getProgress(bookB)?.playbackSpeed ?: 0f, 0.001f)
    }

    @Test
    fun resetsProgressAndMarksBookAsFinished() = runBlocking {
        var now = 10_000L
        val repo = ProgressRepository(FakeBookProgressDao(), clockMs = { now })
        val bookId = "acc://acct_1234567890ab|https://app.koofr.net/dav/Koofr/Audiobook/Dune.m4b"

        repo.saveProgress(bookId, "Dune.m4b", "Audiobook/Dune.m4b", 120_000L, 600_000L, 1.25f)
        now = 20_000L
        repo.resetProgress(bookId)
        assertEquals(0L, repo.getProgress(bookId)?.positionMs)
        assertEquals(20_000L, repo.getProgress(bookId)?.lastPlayedAt)

        now = 30_000L
        repo.markAsFinished(bookId, "Dune.m4b", "Audiobook/Dune.m4b", knownDurationMs = 600_000L)
        val finished = repo.getProgress(bookId)
        assertEquals(600_000L, finished?.positionMs)
        assertEquals(600_000L, finished?.durationMs)
        assertEquals(1.25f, finished?.playbackSpeed ?: 0f, 0.001f)
    }
}
