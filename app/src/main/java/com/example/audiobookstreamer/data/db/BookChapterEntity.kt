package com.example.audiobookstreamer.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * Persisted chapter entry extracted from an .m4b audiobook so chapters load instantaneously
 * even after audio disk cache is cleared.
 */
@Entity(
    tableName = "book_chapters",
    primaryKeys = ["book_id", "chapter_index"]
)
data class BookChapterEntity(
    @ColumnInfo(name = "book_id")
    val bookId: String,
    @ColumnInfo(name = "chapter_index")
    val chapterIndex: Int,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "start_ms")
    val startMs: Long,
    @ColumnInfo(name = "end_ms")
    val endMs: Long
)
