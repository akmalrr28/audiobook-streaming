package com.example.audiobookstreamer.player

import com.example.audiobookstreamer.data.model.BookChapter

/**
 * Pure navigation helpers for finding the active chapter and jumping between chapters.
 */
object ChapterNavigator {

    fun findActiveChapterIndex(chapters: List<BookChapter>, positionMs: Long): Int? {
        if (chapters.isEmpty() || positionMs < 0L) return null
        val index = chapters.indexOfLast { positionMs >= it.startMs }
        return if (index >= 0) index else null
    }

    fun previousChapterStartMs(chapters: List<BookChapter>, positionMs: Long): Long? {
        val activeIndex = findActiveChapterIndex(chapters, positionMs) ?: return null
        if (activeIndex <= 0) return null
        return chapters[activeIndex - 1].startMs
    }

    fun nextChapterStartMs(chapters: List<BookChapter>, positionMs: Long): Long? {
        if (chapters.isEmpty()) return null
        val activeIndex = findActiveChapterIndex(chapters, positionMs)
        return when {
            activeIndex == null -> chapters.first().startMs
            activeIndex < chapters.lastIndex -> chapters[activeIndex + 1].startMs
            else -> null
        }
    }
}
