package com.example.audiobookstreamer.player

import com.example.audiobookstreamer.data.model.BookChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun resolvesChapterScopedSeekerWindowAndMapsPositions() {
        val ch1Window = ChapterNavigator.resolveSeekerWindow(
            chapters = chapters,
            activeChapterIndex = 1,
            totalDurationMs = 3_600_000L
        )
        assertTrue(ch1Window.isChapterScoped)
        assertEquals(45_000L, ch1Window.startMs)
        assertEquals(1_850_000L, ch1Window.endMs)
        assertEquals(1_805_000L, ch1Window.durationMs)
        assertEquals(0L, ch1Window.positionInWindowMs(45_000L))
        assertEquals(902_500L, ch1Window.positionInWindowMs(947_500L))
        assertEquals(0.5f, ch1Window.fractionForBookPosition(947_500L), 0.0001f)
        assertEquals(947_500L, ch1Window.bookPositionForFraction(0.5f))

        val ch2Window = ChapterNavigator.resolveSeekerWindow(
            chapters = chapters,
            activeChapterIndex = 2,
            totalDurationMs = 3_600_000L
        )
        assertTrue(ch2Window.isChapterScoped)
        assertEquals(1_850_000L, ch2Window.startMs)
        assertEquals(3_600_000L, ch2Window.endMs)
        assertEquals(1_750_000L, ch2Window.durationMs)
    }

    @Test
    fun fallsBackToFullBookOrNextChapterWhenEndMissingOrNoChapters() {
        val noChaptersWindow = ChapterNavigator.resolveSeekerWindow(
            chapters = emptyList(),
            activeChapterIndex = null,
            totalDurationMs = 5_000_000L
        )
        assertFalse(noChaptersWindow.isChapterScoped)
        assertEquals(0L, noChaptersWindow.startMs)
        assertEquals(5_000_000L, noChaptersWindow.endMs)
        assertEquals(2_500_000L, noChaptersWindow.bookPositionForFraction(0.5f))

        val openEndedChapters = listOf(
            BookChapter(index = 0, title = "Part 1", startMs = 0L, endMs = 0L),
            BookChapter(index = 1, title = "Part 2", startMs = 600_000L, endMs = 600_000L)
        )
        val firstWindow = ChapterNavigator.resolveSeekerWindow(openEndedChapters, 0, 1_500_000L)
        assertEquals(0L, firstWindow.startMs)
        assertEquals(600_000L, firstWindow.endMs)

        val lastWindow = ChapterNavigator.resolveSeekerWindow(openEndedChapters, 1, 1_500_000L)
        assertEquals(600_000L, lastWindow.startMs)
        assertEquals(1_500_000L, lastWindow.endMs)
    }

    @Test
    fun clampsOvershootingChapterEndToTotalBookDuration() {
        val overshooting = listOf(
            BookChapter(index = 0, title = "Only Chapter", startMs = 10_000L, endMs = 999_000L)
        )
        val window = ChapterNavigator.resolveSeekerWindow(overshooting, 0, 500_000L)
        assertEquals(10_000L, window.startMs)
        assertEquals(500_000L, window.endMs)
        assertEquals(490_000L, window.durationMs)
    }
}
