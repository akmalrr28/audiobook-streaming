package com.example.audiobookstreamer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSpeedConfigTest {

    @Test
    fun clampsAndSnapsSpeedToFiveHundredthsIncrements() {
        assertEquals(0.75f, PlaybackSpeedConfig.clampAndSnap(0.2f), 0.001f)
        assertEquals(3.00f, PlaybackSpeedConfig.clampAndSnap(4.5f), 0.001f)
        assertEquals(1.00f, PlaybackSpeedConfig.clampAndSnap(Float.NaN), 0.001f)
        assertEquals(1.25f, PlaybackSpeedConfig.clampAndSnap(1.24f), 0.001f)
        assertEquals(1.30f, PlaybackSpeedConfig.clampAndSnap(1.28f), 0.001f)
    }

    @Test
    fun stepsAndFormatsSpeedCleanly() {
        assertEquals(0.75f, PlaybackSpeedConfig.stepDown(0.75f), 0.001f)
        assertEquals(1.20f, PlaybackSpeedConfig.stepDown(1.25f), 0.001f)
        assertEquals(1.30f, PlaybackSpeedConfig.stepUp(1.25f), 0.001f)
        assertEquals(3.00f, PlaybackSpeedConfig.stepUp(3.00f), 0.001f)

        assertEquals("0.75x", PlaybackSpeedConfig.formatSpeed(0.75f))
        assertEquals("1.0x", PlaybackSpeedConfig.formatSpeed(1.0f))
        assertEquals("1.25x", PlaybackSpeedConfig.formatSpeed(1.25f))
        assertEquals("1.5x", PlaybackSpeedConfig.formatSpeed(1.5f))
        assertEquals("3.0x", PlaybackSpeedConfig.formatSpeed(3.0f))
    }
}
