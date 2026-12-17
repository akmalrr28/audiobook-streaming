package com.example.audiobookstreamer.data.db

import com.example.audiobookstreamer.data.storage.BookProgress
import com.example.audiobookstreamer.data.storage.BookProgressStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Adapts Android's Room [BookProgressDao] to `:core`'s platform-neutral [BookProgressStore]
 * without modifying any Room schema or migrations.
 */
class RoomProgressStoreAdapter(
    private val dao: BookProgressDao
) : BookProgressStore {

    override fun observeLastPlayed(): Flow<BookProgress?> =
        dao.observeLastPlayed().map { it?.toDomain() }

    override fun observeAllByBookId(): Flow<Map<String, BookProgress>> =
        dao.observeAll().map { list -> list.associate { it.bookId to it.toDomain() } }

    override suspend fun getAll(): List<BookProgress> =
        dao.observeAll().first().map { it.toDomain() }

    override suspend fun getProgress(bookId: String): BookProgress? =
        dao.getByBookId(bookId)?.toDomain()

    override suspend fun upsert(progress: BookProgress) {
        if (progress.bookId.isBlank()) return
        dao.upsert(
            BookProgressEntity(
                bookId = progress.bookId,
                title = progress.title,
                relativePath = progress.relativePath,
                positionMs = progress.positionMs.coerceAtLeast(0L),
                durationMs = progress.durationMs.coerceAtLeast(0L),
                lastPlayedAt = progress.lastPlayedAt,
                playbackSpeed = progress.playbackSpeed
            )
        )
    }

    override suspend fun updatePlaybackSpeed(bookId: String, playbackSpeed: Float) {
        if (bookId.isBlank()) return
        dao.updatePlaybackSpeed(bookId, playbackSpeed)
    }

    override suspend fun resetProgress(bookId: String) {
        val existing = dao.getByBookId(bookId) ?: return
        dao.upsert(existing.copy(positionMs = 0L, lastPlayedAt = System.currentTimeMillis()))
    }

    private fun BookProgressEntity.toDomain() = BookProgress(
        bookId = bookId,
        title = title,
        relativePath = relativePath,
        positionMs = positionMs,
        durationMs = durationMs,
        lastPlayedAt = lastPlayedAt,
        playbackSpeed = playbackSpeed
    )
}
