package com.example.audiobookstreamer.player

import kotlin.math.roundToInt

/**
 * Valid ranges, defaults, and snapping rules for pause auto-rewind and quick skip intervals.
 */
object PlaybackRewindConfig {
    const val MIN_PAUSE_REWIND_SEC: Int = 0
    const val MAX_PAUSE_REWIND_SEC: Int = 15
    const val DEFAULT_PAUSE_REWIND_SEC: Int = 3

    const val MIN_SKIP_SEC: Int = 5
    const val MAX_SKIP_SEC: Int = 60
    const val SKIP_STEP_SEC: Int = 5
    const val DEFAULT_SKIP_BACK_SEC: Int = 15
    const val DEFAULT_SKIP_FORWARD_SEC: Int = 30

    fun clampPauseRewindSec(seconds: Int): Int =
        seconds.coerceIn(MIN_PAUSE_REWIND_SEC, MAX_PAUSE_REWIND_SEC)

    fun snapPauseRewindSec(rawSeconds: Float): Int =
        clampPauseRewindSec(rawSeconds.roundToInt())

    fun clampSkipSec(seconds: Int): Int =
        seconds.coerceIn(MIN_SKIP_SEC, MAX_SKIP_SEC)

    fun snapSkipSec(rawSeconds: Float): Int {
        val stepped = ((rawSeconds / SKIP_STEP_SEC).roundToInt()) * SKIP_STEP_SEC
        return clampSkipSec(stepped)
    }

    fun formatPauseRewindLabel(seconds: Int): String {
        val clamped = clampPauseRewindSec(seconds)
        return if (clamped == 0) "Off" else "${clamped}s"
    }

    fun formatSkipLabel(seconds: Int): String = "${clampSkipSec(seconds)}s"
}

/**
 * Boundary-safe skip calculations for quick rewind and fast-forward transport actions.
 */
object PlaybackPositionHelper {
    const val SKIP_BACK_MS: Long = -(PlaybackRewindConfig.DEFAULT_SKIP_BACK_SEC * 1_000L)
    const val SKIP_FORWARD_MS: Long = PlaybackRewindConfig.DEFAULT_SKIP_FORWARD_SEC * 1_000L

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
