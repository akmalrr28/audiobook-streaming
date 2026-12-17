package com.example.audiobookstreamer.player

import kotlin.math.roundToInt

/**
 * Disk cache bounds, DefaultLoadControl buffer durations, and exponential retry backoff policy.
 */
object CacheConfig {
    const val MIN_CACHE_MB = 100
    const val MAX_CACHE_MB = 200
    const val DEFAULT_CACHE_MB = 150
    const val CACHE_STEP_MB = 10

    const val MIN_BUFFER_MS = 180_000 // 3 minutes ahead
    const val MAX_BUFFER_MS = 240_000 // 4 minutes ahead
    const val BUFFER_FOR_PLAYBACK_MS = 500
    const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 1_500
    const val TARGET_BUFFER_BYTES = 8 * 1024 * 1024 // 8 MB RAM cap for low-RAM devices
    const val BACK_BUFFER_MS = 30_000
    const val CACHE_FRAGMENT_SIZE_BYTES = 10L * 1024L * 1024L // 10 MB fragments reduce moov-load file rotations
    const val CACHE_SINK_BUFFER_BYTES = 128 * 1024 // 128 KB write buffer reduces flash syscalls

    fun clampCacheMb(sizeMb: Int): Int {
        return sizeMb.coerceIn(MIN_CACHE_MB, MAX_CACHE_MB)
    }

    fun snapCacheMb(sizeMb: Float): Int {
        if (sizeMb.isNaN()) return DEFAULT_CACHE_MB
        val snapped = ((sizeMb / CACHE_STEP_MB).roundToInt() * CACHE_STEP_MB)
        return clampCacheMb(snapped)
    }

    fun toBytes(sizeMb: Int): Long {
        return clampCacheMb(sizeMb).toLong() * 1024L * 1024L
    }
}

/**
 * Pure retry-delay math for transient network outages.
 */
object RetryBackoffPolicy {
    const val MAX_RETRY_COUNT = 20
    const val NO_RETRY_MS = Long.MIN_VALUE + 1 // matches Media3 C.TIME_UNSET
    private const val BASE_DELAY_MS = 1_000L
    private const val MAX_DELAY_MS = 8_000L

    fun calculateRetryDelayMs(
        errorCount: Int,
        isPermanentError: Boolean
    ): Long {
        if (isPermanentError || errorCount <= 0 || errorCount > MAX_RETRY_COUNT) {
            return NO_RETRY_MS
        }
        val shift = (errorCount - 1).coerceAtMost(3)
        return (BASE_DELAY_MS shl shift).coerceAtMost(MAX_DELAY_MS)
    }
}
