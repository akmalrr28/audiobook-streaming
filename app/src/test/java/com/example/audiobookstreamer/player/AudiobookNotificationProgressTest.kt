package com.example.audiobookstreamer.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudiobookNotificationProgressTest {

    @Test
    fun skipsUpdateWhenNeitherElapsedSecondNorProgressStepChanged() {
        assertFalse(
            AudiobookNotificationProvider.shouldPostLiveProgressUpdate(
                elapsedSec = 42L,
                lastPostedElapsedSec = 42L,
                progressStep = 310,
                lastPostedProgressStep = 310,
                nowMs = 5_000L,
                lastPostedRealtimeMs = 1_000L
            )
        )
    }

    @Test
    fun throttlesUpdatesFasterThanMinimumInterval() {
        assertFalse(
            AudiobookNotificationProvider.shouldPostLiveProgressUpdate(
                elapsedSec = 43L,
                lastPostedElapsedSec = 42L,
                progressStep = 311,
                lastPostedProgressStep = 310,
                nowMs = 1_500L,
                lastPostedRealtimeMs = 1_000L
            )
        )
    }

    @Test
    fun postsUpdateOnceMinimumIntervalElapsedAndSecondAdvanced() {
        assertTrue(
            AudiobookNotificationProvider.shouldPostLiveProgressUpdate(
                elapsedSec = 43L,
                lastPostedElapsedSec = 42L,
                progressStep = 310,
                lastPostedProgressStep = 310,
                nowMs = 1_900L,
                lastPostedRealtimeMs = 1_000L
            )
        )
    }

    @Test
    fun postsUpdateImmediatelyOnScreenWakeAfterLongGap() {
        assertTrue(
            AudiobookNotificationProvider.shouldPostLiveProgressUpdate(
                elapsedSec = 240L,
                lastPostedElapsedSec = 42L,
                progressStep = 612,
                lastPostedProgressStep = 310,
                nowMs = 200_000L,
                lastPostedRealtimeMs = 1_000L
            )
        )
    }
}
