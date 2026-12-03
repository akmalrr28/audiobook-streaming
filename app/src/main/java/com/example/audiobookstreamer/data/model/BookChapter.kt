package com.example.audiobookstreamer.data.model

/**
 * Single chapter entry parsed from a book's .chapters.json sidecar file.
 */
data class BookChapter(
    val index: Int,
    val title: String,
    val startMs: Long,
    val endMs: Long
)

/**
 * Book-level chapter sidecar metadata.
 */
data class BookChapters(
    val title: String,
    val durationMs: Long,
    val chapters: List<BookChapter>
)
