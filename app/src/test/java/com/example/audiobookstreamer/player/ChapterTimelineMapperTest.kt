package com.example.audiobookstreamer.player

import androidx.media3.session.CommandButton
import com.example.audiobookstreamer.R
import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterTimelineMapperTest {

    @Test
    fun chapterScopedPositionAndDurationReflectActiveChapterOnly() {
        val window = SeekerWindow(
            startMs = 600_000L,   // 10:00
            endMs = 1_500_000L,   // 25:00 (15m chapter)
            isChapterScoped = true
        )
        assertEquals(180_000L, ChapterTimelineMapper.toNotificationPositionMs(780_000L, window))
        assertEquals(0L, ChapterTimelineMapper.toNotificationPositionMs(500_000L, window))
        assertEquals(900_000L, ChapterTimelineMapper.toNotificationPositionMs(1_800_000L, window))
        assertEquals(900_000_000L, ChapterTimelineMapper.toNotificationDurationUs(window, fallbackDurationUs = 36_000_000_000L))
    }

    @Test
    fun chapterScopedSeekTranslatesBackToBookAbsoluteMilliseconds() {
        val window = SeekerWindow(
            startMs = 600_000L,
            endMs = 1_500_000L,
            isChapterScoped = true
        )
        assertEquals(600_000L, ChapterTimelineMapper.toBookAbsoluteSeekMs(0L, window))
        assertEquals(900_000L, ChapterTimelineMapper.toBookAbsoluteSeekMs(300_000L, window))
        assertEquals(1_500_000L, ChapterTimelineMapper.toBookAbsoluteSeekMs(999_999L, window))
        assertEquals(600_000L, ChapterTimelineMapper.toBookAbsoluteSeekMs(-5_000L, window))
    }

    @Test
    fun nonChapterBookFallsBackToFullBookTimeline() {
        val window = SeekerWindow(
            startMs = 0L,
            endMs = 3_600_000L,
            isChapterScoped = false
        )
        assertEquals(1_234_567L, ChapterTimelineMapper.toNotificationPositionMs(1_234_567L, window))
        assertEquals(3_600_000_000L, ChapterTimelineMapper.toNotificationDurationUs(window, fallbackDurationUs = 3_600_000_000L))
        assertEquals(2_000_000L, ChapterTimelineMapper.toBookAbsoluteSeekMs(2_000_000L, window))
    }

    @Test
    fun notificationButtonsProvideSecondaryChapterControlsWithDistinctIcons() {
        val both = NotificationMediaButtonBuilder.describeButtons(
            hasPreviousChapter = true,
            hasNextChapter = true
        )
        assertEquals(2, both.size)
        assertEquals(PlaybackCommands.ACTION_PREVIOUS_CHAPTER, both[0].customAction)
        assertEquals(CommandButton.SLOT_BACK_SECONDARY, both[0].primarySlot)
        assertEquals(R.drawable.ic_notif_prev_chapter, both[0].customIconResId)
        assertEquals(PlaybackCommands.ACTION_NEXT_CHAPTER, both[1].customAction)
        assertEquals(CommandButton.SLOT_FORWARD_SECONDARY, both[1].primarySlot)
        assertEquals(R.drawable.ic_notif_next_chapter, both[1].customIconResId)

        val onlyNext = NotificationMediaButtonBuilder.describeButtons(
            hasPreviousChapter = false,
            hasNextChapter = true
        )
        assertEquals(1, onlyNext.size)
        assertEquals(PlaybackCommands.ACTION_NEXT_CHAPTER, onlyNext[0].customAction)
    }
}
