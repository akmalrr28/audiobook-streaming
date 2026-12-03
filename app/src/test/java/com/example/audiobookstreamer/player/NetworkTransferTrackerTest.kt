package com.example.audiobookstreamer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkTransferTrackerTest {

    @Test
    fun tracksTotalBytesAndWindowThroughputAcrossNetworkTransfers() {
        var nowMs = 1_000L
        var latest = TransferStats()
        val tracker = NetworkTransferTracker(clockMs = { nowMs }) { stats ->
            latest = stats
        }

        tracker.recordTransferStart()
        nowMs = 1_500L
        tracker.recordBytesTransferred(128_000)
        assertEquals(128_000L, latest.totalBytesDownloaded)
        assertTrue(latest.bytesPerSecond > 0L)

        nowMs = 2_000L
        tracker.recordBytesTransferred(128_000)
        assertEquals(256_000L, latest.totalBytesDownloaded)
        assertEquals(256_000L, latest.bytesPerSecond)

        tracker.recordTransferEnd()
        assertEquals(256_000L, latest.totalBytesDownloaded)

        tracker.reset()
        assertEquals(0L, latest.totalBytesDownloaded)
        assertEquals(0L, latest.bytesPerSecond)
    }
}
