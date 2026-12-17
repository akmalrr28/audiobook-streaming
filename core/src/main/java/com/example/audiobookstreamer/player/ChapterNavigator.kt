package com.example.audiobookstreamer.player

import com.example.audiobookstreamer.data.model.BookChapter

/**
 * Pure navigation helpers for finding the active chapter and jumping between chapters.
 */
data class SeekerWindow(
    val startMs: Long,
    val endMs: Long,
    val isChapterScoped: Boolean
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)

    fun positionInWindowMs(bookPositionMs: Long): Long {
        val elapsed = (bookPositionMs - startMs).coerceAtLeast(0L)
        return if (durationMs > 0L) elapsed.coerceAtMost(durationMs) else elapsed
    }

    fun fractionForBookPosition(bookPositionMs: Long): Float {
        if (durationMs <= 0L) return 0f
        return (positionInWindowMs(bookPositionMs).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    fun bookPositionForFraction(fraction: Float): Long {
        val clamped = fraction.coerceIn(0f, 1f)
        if (durationMs <= 0L) return startMs
        return (startMs + (clamped * durationMs).toLong()).coerceIn(startMs, endMs)
    }
}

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

    fun resolveSeekerWindow(
        chapters: List<BookChapter>,
        activeChapterIndex: Int?,
        totalDurationMs: Long
    ): SeekerWindow {
        val safeTotal = totalDurationMs.coerceAtLeast(0L)
        val activeChapter = activeChapterIndex?.let { chapters.getOrNull(it) }
        if (activeChapter == null || activeChapterIndex == null) {
            return SeekerWindow(
                startMs = 0L,
                endMs = safeTotal,
                isChapterScoped = false
            )
        }

        val startMs = activeChapter.startMs.coerceAtLeast(0L)
        val nextChapterStart = chapters.getOrNull(activeChapterIndex + 1)?.startMs
        var endMs = when {
            activeChapter.endMs > startMs -> activeChapter.endMs
            nextChapterStart != null && nextChapterStart > startMs -> nextChapterStart
            safeTotal > startMs -> safeTotal
            else -> startMs
        }
        if (safeTotal > startMs && endMs > safeTotal) {
            endMs = safeTotal
        }
        return SeekerWindow(
            startMs = startMs,
            endMs = endMs,
            isChapterScoped = true
        )
    }
}
