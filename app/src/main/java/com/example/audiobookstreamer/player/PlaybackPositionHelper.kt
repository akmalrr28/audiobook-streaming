package com.example.audiobookstreamer.player

/**
 * Boundary-safe skip calculations for quick rewind and fast-forward transport actions.
 */
object PlaybackPositionHelper {
    const val SKIP_BACK_MS: Long = -15_000L
    const val SKIP_FORWARD_MS: Long = 30_000L

    fun computeSkipTargetMs(
        currentPositionMs: Long,
        deltaMs: Long,
        durationMs: Long
    ): Long {
        val safeCurrent = currentPositionMs.coerceAtLeast(0L)
        val rawTarget = (safeCurrent + deltaMs).coerceAtLeast(0L)
        return if (durationMs > 0L) {
            rawTarget.coerceAtMost(durationMs)
        } else {
            rawTarget
        }
    }
}
