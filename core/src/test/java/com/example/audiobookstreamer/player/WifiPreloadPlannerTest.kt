package com.example.audiobookstreamer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WifiPreloadPlannerTest {

    @Test
    fun headerRangeCapsAtFileSizeOrDefaultTwelveMb() {
        val largeFile = WifiPreloadPlanner.computeHeaderRange(890_000_000L)
        assertEquals(0L, largeFile.offsetBytes)
        assertEquals(WifiPreloadPlanner.HEADER_PRELOAD_BYTES, largeFile.lengthBytes)

        val smallFile = WifiPreloadPlanner.computeHeaderRange(4_000_000L)
        assertEquals(0L, smallFile.offsetBytes)
        assertEquals(4_000_000L, smallFile.lengthBytes)
    }

    @Test
    fun resumeRangeComputesSixMbWindowAroundEstimatedPosition() {
        val totalBytes = 1_000_000_000L
        val range = WifiPreloadPlanner.computeResumeRange(
            totalFileBytes = totalBytes,
            resumePositionMs = 500_000L,
            durationMs = 1_000_000L
        )

        assertNotNull(range)
        val expectedCenter = 500_000_000L
        assertEquals(expectedCenter - WifiPreloadPlanner.RESUME_LOOKBACK_BYTES, range!!.offsetBytes)
        assertEquals(
            WifiPreloadPlanner.RESUME_LOOKBACK_BYTES + WifiPreloadPlanner.RESUME_AHEAD_BYTES,
            range.lengthBytes
        )
    }

    @Test
    fun resumeRangeSkipsWhenCoveredByHeaderOrUnknownDuration() {
        assertNull(
            WifiPreloadPlanner.computeResumeRange(
                totalFileBytes = 8_000_000L,
                resumePositionMs = 500_000L,
                durationMs = 1_000_000L
            )
        )
        assertNull(
            WifiPreloadPlanner.computeResumeRange(
                totalFileBytes = 890_000_000L,
                resumePositionMs = 0L,
                durationMs = 1_000_000L
            )
        )
        assertNull(
            WifiPreloadPlanner.computeResumeRange(
                totalFileBytes = 890_000_000L,
                resumePositionMs = 500_000L,
                durationMs = 0L
            )
        )
    }
}
