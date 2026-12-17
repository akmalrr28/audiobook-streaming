package com.example.audiobookstreamer.player

import kotlin.math.min

/**
 * Pure byte-range planner for Wi-Fi background preloading into [SimpleCache].
 * Targets the initial MP4 header (`moov`, up to 12 MB) plus a 6 MB audio window
 * around the user's saved resume position so cold playback starts almost instantly.
 */
data class ByteRangePlan(
    val offsetBytes: Long,
    val lengthBytes: Long
) {
    val endExclusiveBytes: Long
        get() = offsetBytes + lengthBytes
}

object WifiPreloadPlanner {
    const val HEADER_PRELOAD_BYTES: Long = 12L * 1024L * 1024L
    const val RESUME_LOOKBACK_BYTES: Long = 1L * 1024L * 1024L
    const val RESUME_AHEAD_BYTES: Long = 5L * 1024L * 1024L

    fun computeHeaderRange(totalFileBytes: Long): ByteRangePlan {
        val length = if (totalFileBytes > 0L) {
            min(HEADER_PRELOAD_BYTES, totalFileBytes)
        } else {
            HEADER_PRELOAD_BYTES
        }
        return ByteRangePlan(offsetBytes = 0L, lengthBytes = length)
    }

    /**
     * Computes an additional byte range around the book's resume point when it lies beyond
     * the initial header preload window. Returns `null` if total file size or duration is unknown,
     * or if the resume point is already covered by the initial header window.
     */
    fun computeResumeRange(
        totalFileBytes: Long,
        resumePositionMs: Long,
        durationMs: Long
    ): ByteRangePlan? {
        if (totalFileBytes <= HEADER_PRELOAD_BYTES) return null
        if (resumePositionMs <= 0L || durationMs <= 0L) return null

        val fraction = (resumePositionMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
        val estimatedOffset = (totalFileBytes * fraction).toLong()
        val windowStart = (estimatedOffset - RESUME_LOOKBACK_BYTES)
            .coerceAtLeast(HEADER_PRELOAD_BYTES)
        if (windowStart >= totalFileBytes) return null

        val windowEndExclusive = (estimatedOffset + RESUME_AHEAD_BYTES)
            .coerceAtMost(totalFileBytes)
        val length = (windowEndExclusive - windowStart).coerceAtLeast(0L)
        if (length <= 0L) return null

        return ByteRangePlan(offsetBytes = windowStart, lengthBytes = length)
    }
}
