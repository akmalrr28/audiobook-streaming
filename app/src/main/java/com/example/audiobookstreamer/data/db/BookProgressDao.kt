package com.example.audiobookstreamer.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Data access methods for reading and persisting per-book playback progress.
 */
@Dao
interface BookProgressDao {
    @Upsert
    suspend fun upsert(progress: BookProgressEntity)

    @Query("SELECT * FROM book_progress WHERE book_id = :bookId LIMIT 1")
    suspend fun getByBookId(bookId: String): BookProgressEntity?

    @Query("SELECT * FROM book_progress ORDER BY last_played_at DESC LIMIT 1")
    fun observeLastPlayed(): Flow<BookProgressEntity?>

    @Query("SELECT * FROM book_progress")
    fun observeAll(): Flow<List<BookProgressEntity>>

    @Query("UPDATE book_progress SET playback_speed = :speed WHERE book_id = :bookId")
    suspend fun updatePlaybackSpeed(bookId: String, speed: Float)

    @Query("UPDATE book_progress SET position_ms = 0, last_played_at = :updatedAtMs WHERE book_id = :bookId")
    suspend fun resetPosition(bookId: String, updatedAtMs: Long)
}
