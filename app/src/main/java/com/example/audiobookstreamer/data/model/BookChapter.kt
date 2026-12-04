package com.example.audiobookstreamer.data.model

/**
 * Single chapter entry extracted from an .m4b audiobook container.
 */
data class BookChapter(
    val index: Int,
    val title: String,
    val startMs: Long,
    val endMs: Long
)
