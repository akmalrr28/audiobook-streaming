package com.example.audiobookstreamer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackRewindConfigTest {

    @Test
    fun pauseRewindClampsToMinAndMax() {
        assertEquals(0, PlaybackRewindConfig.clampPauseRewindSec(-5))
        assertEquals(0, PlaybackRewindConfig.clampPauseRewindSec(0))
        assertEquals(3, PlaybackRewindConfig.clampPauseRewindSec(3))
        assertEquals(15, PlaybackRewindConfig.clampPauseRewindSec(15))
        assertEquals(15, PlaybackRewindConfig.clampPauseRewindSec(42))
    }

    @Test
    fun pauseRewindSnapsAndFormatsOffAtZero() {
        assertEquals(4, PlaybackRewindConfig.snapPauseRewindSec(3.6f))
        assertEquals("Off", PlaybackRewindConfig.formatPauseRewindLabel(0))
        assertEquals("3s", PlaybackRewindConfig.formatPauseRewindLabel(3))
        assertEquals("15s", PlaybackRewindConfig.formatPauseRewindLabel(20))
    }

    @Test
    fun skipIntervalsClampAndSnapInFiveSecondSteps() {
        assertEquals(5, PlaybackRewindConfig.clampSkipSec(1))
        assertEquals(60, PlaybackRewindConfig.clampSkipSec(120))
        assertEquals(15, PlaybackRewindConfig.snapSkipSec(14.2f))
        assertEquals(20, PlaybackRewindConfig.snapSkipSec(18.1f))
        assertEquals(5, PlaybackRewindConfig.snapSkipSec(0.5f))
        assertEquals(60, PlaybackRewindConfig.snapSkipSec(75f))
        assertEquals("30s", PlaybackRewindConfig.formatSkipLabel(30))
    }

    @Test
    fun computeSkipTargetNeverGoesBelowZeroOnPauseRewind() {
        val target = PlaybackPositionHelper.computeSkipTargetMs(
            currentPositionMs = 2_000L,
            deltaMs = -5_000L,
            durationMs = 600_000L
        )
        assertEquals(0L, target)
    }
}
