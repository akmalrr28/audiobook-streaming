package com.example.audiobookstreamer.player

import com.example.audiobookstreamer.data.model.BookChapter
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackPositionHelperTest {

    @Test
    fun skipBackClampsToZeroAtStartOfBook() {
        assertEquals(
            0L,
            PlaybackPositionHelper.computeSkipTargetMs(
                currentPositionMs = 5_000L,
                deltaMs = PlaybackPositionHelper.SKIP_BACK_MS,
                durationMs = 3_600_000L
            )
        )
        assertEquals(
            45_000L,
            PlaybackPositionHelper.computeSkipTargetMs(
                currentPositionMs = 60_000L,
                deltaMs = PlaybackPositionHelper.SKIP_BACK_MS,
                durationMs = 3_600_000L
            )
        )
    }

    @Test
    fun skipForwardClampsToDurationAndHandlesUnknownDuration() {
        assertEquals(
            100_000L,
            PlaybackPositionHelper.computeSkipTargetMs(
                currentPositionMs = 90_000L,
                deltaMs = PlaybackPositionHelper.SKIP_FORWARD_MS,
                durationMs = 100_000L
            )
        )
        assertEquals(
            40_000L,
            PlaybackPositionHelper.computeSkipTargetMs(
                currentPositionMs = 10_000L,
                deltaMs = PlaybackPositionHelper.SKIP_FORWARD_MS,
                durationMs = 0L
            )
        )
    }

    @Test
    fun rewindNearStartOfChapterClampsToChapterStartInsteadOfPreviousChapter() {
        val chapters = listOf(
            BookChapter(index = 0, title = "Chapter 1", startMs = 0L, endMs = 600_000L),
            BookChapter(index = 1, title = "Chapter 2", startMs = 600_000L, endMs = 1_200_000L)
        )

        // At 00:03 into Chapter 2 -> pause-rewind (-5s) clamps to 00:00 of Chapter 2 (600_000ms)
        assertEquals(
            600_000L,
            PlaybackPositionHelper.computeSkipTargetMs(
                currentPositionMs = 603_000L,
                deltaMs = -5_000L,
                durationMs = 1_200_000L,
                chapters = chapters
            )
        )

        // At 00:03 into Chapter 2 -> quick rewind (-15s) clamps to 00:00 of Chapter 2 (600_000ms)
        assertEquals(
            600_000L,
            PlaybackPositionHelper.computeSkipTargetMs(
                currentPositionMs = 603_000L,
                deltaMs = -15_000L,
                durationMs = 1_200_000L,
                chapters = chapters
            )
        )

        // At 00:00 of Chapter 2 (including AAC frame snap 18ms before boundary) -> stays at 600_000ms
        assertEquals(
            600_000L,
            PlaybackPositionHelper.computeSkipTargetMs(
                currentPositionMs = 599_982L,
                deltaMs = -15_000L,
                durationMs = 1_200_000L,
                chapters = chapters
            )
        )

        // At 00:30 into Chapter 2 -> quick rewind (-15s) lands at 00:15 of Chapter 2 (615_000ms)
        assertEquals(
            615_000L,
            PlaybackPositionHelper.computeSkipTargetMs(
                currentPositionMs = 630_000L,
                deltaMs = -15_000L,
                durationMs = 1_200_000L,
                chapters = chapters
            )
        )
    }

    @Test
    fun forwardNearEndOfChapterSnapsToStartOfNextChapter() {
        val ch1End = (17 * 60 + 25) * 1_000L // 17:25 = 1_045_000ms
        val ch2End = (35 * 60) * 1_000L
        val chapters = listOf(
            BookChapter(index = 0, title = "Chapter 1", startMs = 0L, endMs = ch1End),
            BookChapter(index = 1, title = "Chapter 2", startMs = ch1End, endMs = ch2End)
        )

        // At 17:23 of 17:25 -> forward +30s snaps to 00:00 of Chapter 2 (ch1End)
        assertEquals(
            ch1End,
            PlaybackPositionHelper.computeSkipTargetMs(
                currentPositionMs = ch1End - 2_000L,
                deltaMs = 30_000L,
                durationMs = ch2End,
                chapters = chapters
            )
        )

        // Once at 00:00 of Chapter 2 -> forward +30s advances normally to 00:30 of Chapter 2
        assertEquals(
            ch1End + 30_000L,
            PlaybackPositionHelper.computeSkipTargetMs(
                currentPositionMs = ch1End,
                deltaMs = 30_000L,
                durationMs = ch2End,
                chapters = chapters
            )
        )

        // Near end of the last chapter -> clamps to book duration
        assertEquals(
            ch2End,
            PlaybackPositionHelper.computeSkipTargetMs(
                currentPositionMs = ch2End - 5_000L,
                deltaMs = 30_000L,
                durationMs = ch2End,
                chapters = chapters
            )
        )
    }
}
