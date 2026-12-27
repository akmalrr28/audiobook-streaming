package com.example.audiobookstreamer.data.progress

import com.example.audiobookstreamer.data.db.BookProgressDao
import com.example.audiobookstreamer.data.db.BookProgressEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Repository wrapping [BookProgressDao] for reading and persisting per-book playback state.
 */
class ProgressRepository(
    private val dao: BookProgressDao,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    fun observeLastPlayed(): Flow<BookProgressEntity?> = dao.observeLastPlayed()

    fun observeAllByBookId(): Flow<Map<String, BookProgressEntity>> =
        dao.observeAll().map { entries -> entries.associateBy { it.bookId } }

    suspend fun getProgress(bookId: String): BookProgressEntity? = dao.getByBookId(bookId)

    suspend fun saveProgress(
        bookId: String,
        title: String,
        relativePath: String,
        positionMs: Long,
        durationMs: Long,
        playbackSpeed: Float = 1.0f
    ) {
        if (bookId.isBlank()) return
        val clampedPosition = positionMs.coerceAtLeast(0L)
        val clampedDuration = durationMs.coerceAtLeast(0L)
        dao.upsert(
            BookProgressEntity(
                bookId = bookId,
                title = title,
                relativePath = relativePath,
                positionMs = clampedPosition,
                durationMs = clampedDuration,
                lastPlayedAt = clockMs(),
                playbackSpeed = playbackSpeed
            )
        )
    }

    suspend fun updatePlaybackSpeed(bookId: String, playbackSpeed: Float) {
        if (bookId.isBlank()) return
        dao.updatePlaybackSpeed(bookId, playbackSpeed)
    }

    suspend fun resetProgress(bookId: String) {
        if (bookId.isBlank()) return
        dao.resetPosition(bookId, clockMs())
    }

    suspend fun markAsFinished(
        bookId: String,
        title: String,
        relativePath: String,
        knownDurationMs: Long
    ) {
        if (bookId.isBlank()) return
        val existing = dao.getByBookId(bookId)
        val resolvedDuration = maxOf(existing?.durationMs ?: 0L, knownDurationMs).coerceAtLeast(1_000L)
        dao.upsert(
            BookProgressEntity(
                bookId = bookId,
                title = existing?.title?.takeIf { it.isNotBlank() } ?: title,
                relativePath = existing?.relativePath?.takeIf { it.isNotBlank() } ?: relativePath,
                positionMs = resolvedDuration,
                durationMs = resolvedDuration,
                lastPlayedAt = clockMs(),
                playbackSpeed = existing?.playbackSpeed ?: 1.0f
            )
        )
    }
}
