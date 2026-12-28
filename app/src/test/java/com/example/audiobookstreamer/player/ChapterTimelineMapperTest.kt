package com.example.audiobookstreamer.player

import androidx.media3.session.CommandButton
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
    fun skipIconsMapConfiguredIntervalsAccurately() {
        assertEquals(CommandButton.ICON_SKIP_BACK_5, NotificationMediaButtonBuilder.resolveRewindIcon(5))
        assertEquals(CommandButton.ICON_SKIP_BACK_10, NotificationMediaButtonBuilder.resolveRewindIcon(10))
        assertEquals(CommandButton.ICON_SKIP_BACK_15, NotificationMediaButtonBuilder.resolveRewindIcon(15))
        assertEquals(CommandButton.ICON_SKIP_BACK_30, NotificationMediaButtonBuilder.resolveRewindIcon(30))
        assertEquals(CommandButton.ICON_SKIP_BACK, NotificationMediaButtonBuilder.resolveRewindIcon(20))

        assertEquals(CommandButton.ICON_SKIP_FORWARD_5, NotificationMediaButtonBuilder.resolveForwardIcon(5))
        assertEquals(CommandButton.ICON_SKIP_FORWARD_10, NotificationMediaButtonBuilder.resolveForwardIcon(10))
        assertEquals(CommandButton.ICON_SKIP_FORWARD_15, NotificationMediaButtonBuilder.resolveForwardIcon(15))
        assertEquals(CommandButton.ICON_SKIP_FORWARD_30, NotificationMediaButtonBuilder.resolveForwardIcon(30))
        assertEquals(CommandButton.ICON_SKIP_FORWARD, NotificationMediaButtonBuilder.resolveForwardIcon(45))
    }

    @Test
    fun notificationButtonsProvideSecondaryRewindAndForwardWithoutDuplicatingChapterSkip() {
        val specs = NotificationMediaButtonBuilder.describeButtons(
            skipBackSeconds = 15,
            skipForwardSeconds = 30
        )
        assertEquals(2, specs.size)
        assertEquals(PlaybackCommands.ACTION_SEEK_BACK, specs[0].customAction)
        assertEquals(CommandButton.SLOT_BACK_SECONDARY, specs[0].primarySlot)
        assertEquals(CommandButton.ICON_SKIP_BACK_15, specs[0].iconConstant)
        assertEquals(PlaybackCommands.ACTION_SEEK_FORWARD, specs[1].customAction)
        assertEquals(CommandButton.SLOT_FORWARD_SECONDARY, specs[1].primarySlot)
        assertEquals(CommandButton.ICON_SKIP_FORWARD_30, specs[1].iconConstant)
    }
}
