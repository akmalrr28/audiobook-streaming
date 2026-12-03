package com.example.audiobookstreamer.player

import com.example.audiobookstreamer.data.model.BookChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChapterNavigatorTest {

    private val chapters = listOf(
        BookChapter(index = 0, title = "Opening Credits", startMs = 0L, endMs = 45_000L),
        BookChapter(index = 1, title = "Chapter 1", startMs = 45_000L, endMs = 1_850_000L),
        BookChapter(index = 2, title = "Chapter 2", startMs = 1_850_000L, endMs = 3_600_000L)
    )

    @Test
    fun findsActiveChapterAtBoundariesAndInsideRanges() {
        assertEquals(0, ChapterNavigator.findActiveChapterIndex(chapters, 0L))
        assertEquals(0, ChapterNavigator.findActiveChapterIndex(chapters, 44_999L))
        assertEquals(1, ChapterNavigator.findActiveChapterIndex(chapters, 45_000L))
        assertEquals(1, ChapterNavigator.findActiveChapterIndex(chapters, 500_000L))
        assertEquals(2, ChapterNavigator.findActiveChapterIndex(chapters, 1_850_000L))
        assertNull(ChapterNavigator.findActiveChapterIndex(emptyList(), 1_000L))
    }

    @Test
    fun computesPreviousAndNextChapterStartTimestamps() {
        assertNull(ChapterNavigator.previousChapterStartMs(chapters, 10_000L))
        assertEquals(45_000L, ChapterNavigator.nextChapterStartMs(chapters, 10_000L))

        assertEquals(0L, ChapterNavigator.previousChapterStartMs(chapters, 50_000L))
        assertEquals(1_850_000L, ChapterNavigator.nextChapterStartMs(chapters, 50_000L))

        assertEquals(45_000L, ChapterNavigator.previousChapterStartMs(chapters, 2_000_000L))
        assertNull(ChapterNavigator.nextChapterStartMs(chapters, 2_000_000L))
    }
}
