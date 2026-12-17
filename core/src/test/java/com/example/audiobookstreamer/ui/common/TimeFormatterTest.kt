package com.example.audiobookstreamer.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class TimeFormatterTest {

    @Test
    fun formatsMinutesAndSecondsBelowOneHour() {
        assertEquals("00:00", TimeFormatter.formatMs(-500L))
        assertEquals("00:00", TimeFormatter.formatMs(0L))
        assertEquals("00:45", TimeFormatter.formatMs(45_000L))
        assertEquals("12:05", TimeFormatter.formatMs((12 * 60 + 5) * 1000L))
    }

    @Test
    fun formatsHoursMinutesAndSecondsForLongAudiobooks() {
        val tenHoursThirtyFiveMinutesNineSeconds = ((10 * 3600) + (35 * 60) + 9) * 1000L
        assertEquals("10:35:09", TimeFormatter.formatMs(tenHoursThirtyFiveMinutesNineSeconds))
    }
}
