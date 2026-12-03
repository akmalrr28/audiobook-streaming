package com.example.audiobookstreamer.player

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Test

class CacheConfigTest {

    @Test
    fun clampsAndSnapsCacheSizeWithinHundredToTwoHundredMb() {
        assertEquals(100, CacheConfig.clampCacheMb(50))
        assertEquals(150, CacheConfig.clampCacheMb(150))
        assertEquals(200, CacheConfig.clampCacheMb(350))

        assertEquals(150, CacheConfig.snapCacheMb(Float.NaN))
        assertEquals(100, CacheConfig.snapCacheMb(92f))
        assertEquals(160, CacheConfig.snapCacheMb(158f))
        assertEquals(200, CacheConfig.snapCacheMb(210f))

        assertEquals(150L * 1024L * 1024L, CacheConfig.toBytes(150))
    }

    @Test
    fun computesExponentialBackoffAndStopsOnPermanentOrExhaustedErrors() {
        assertEquals(1_000L, RetryBackoffPolicy.calculateRetryDelayMs(1, isPermanentError = false))
        assertEquals(2_000L, RetryBackoffPolicy.calculateRetryDelayMs(2, isPermanentError = false))
        assertEquals(4_000L, RetryBackoffPolicy.calculateRetryDelayMs(3, isPermanentError = false))
        assertEquals(8_000L, RetryBackoffPolicy.calculateRetryDelayMs(4, isPermanentError = false))
        assertEquals(8_000L, RetryBackoffPolicy.calculateRetryDelayMs(10, isPermanentError = false))

        assertEquals(C.TIME_UNSET, RetryBackoffPolicy.calculateRetryDelayMs(1, isPermanentError = true))
        assertEquals(
            C.TIME_UNSET,
            RetryBackoffPolicy.calculateRetryDelayMs(RetryBackoffPolicy.MAX_RETRY_COUNT + 1, isPermanentError = false)
        )
    }
}
