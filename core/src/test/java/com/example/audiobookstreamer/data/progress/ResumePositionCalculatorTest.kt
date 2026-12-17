package com.example.audiobookstreamer.data.progress

import org.junit.Assert.assertEquals
import org.junit.Test

class ResumePositionCalculatorTest {

    @Test
    fun rewindsFiveSecondsWithoutGoingBelowZero() {
        assertEquals(0L, ResumePositionCalculator.computeResumePositionMs(0L))
        assertEquals(0L, ResumePositionCalculator.computeResumePositionMs(3_000L))
        assertEquals(0L, ResumePositionCalculator.computeResumePositionMs(5_000L))
        assertEquals(55_000L, ResumePositionCalculator.computeResumePositionMs(60_000L))
        assertEquals(10_000L, ResumePositionCalculator.computeResumePositionMs(15_000L, durationMs = 20_000L))
    }

    @Test
    fun computesBoundedProgressFraction() {
        assertEquals(0f, ResumePositionCalculator.computeProgressFraction(1_000L, 0L), 0.0001f)
        assertEquals(0f, ResumePositionCalculator.computeProgressFraction(-100L, 1_000L), 0.0001f)
        assertEquals(0.25f, ResumePositionCalculator.computeProgressFraction(25_000L, 100_000L), 0.0001f)
        assertEquals(1f, ResumePositionCalculator.computeProgressFraction(120_000L, 100_000L), 0.0001f)
    }
}
