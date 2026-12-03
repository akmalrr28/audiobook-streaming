package com.example.audiobookstreamer.player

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
}
