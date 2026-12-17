package com.example.audiobookstreamer.data.progress

/**
 * Pure calculations for resuming playback with a short rewind and computing progress ratios.
 */
object ResumePositionCalculator {
    const val DEFAULT_REWIND_MS = 5_000L

    fun computeResumePositionMs(
        savedPositionMs: Long,
        rewindMs: Long = DEFAULT_REWIND_MS,
        durationMs: Long? = null
    ): Long {
        if (savedPositionMs <= 0L) return 0L
        val rewound = (savedPositionMs - rewindMs.coerceAtLeast(0L)).coerceAtLeast(0L)
        return if (durationMs != null && durationMs > 0L) {
            rewound.coerceAtMost(durationMs)
        } else {
            rewound
        }
    }

    fun computeProgressFraction(positionMs: Long, durationMs: Long): Float {
        if (positionMs <= 0L || durationMs <= 0L) return 0f
        return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }
}
