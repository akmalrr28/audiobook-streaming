package com.example.audiobookstreamer.player

import java.util.Locale
import kotlin.math.roundToInt

/**
 * Valid range, step increments (0.05x), presets, and formatting for playback speed.
 */
object PlaybackSpeedConfig {
    const val MIN_SPEED = 0.75f
    const val MAX_SPEED = 3.00f
    const val STEP_SPEED = 0.05f
    const val DEFAULT_SPEED = 1.00f
    const val SLIDER_STEPS = 44 // (3.00 - 0.75) / 0.05 - 1

    val PRESETS: List<Float> = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f)

    fun clampAndSnap(speed: Float): Float {
        if (speed.isNaN()) return DEFAULT_SPEED
        val clamped = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        val snapped = (clamped * 20f).roundToInt() / 20f
        return snapped.coerceIn(MIN_SPEED, MAX_SPEED)
    }

    fun stepDown(speed: Float): Float = clampAndSnap(clampAndSnap(speed) - STEP_SPEED)

    fun stepUp(speed: Float): Float = clampAndSnap(clampAndSnap(speed) + STEP_SPEED)

    fun formatSpeed(speed: Float): String {
        val normalized = clampAndSnap(speed)
        val hundredths = (normalized * 100f).roundToInt()
        return if (hundredths % 10 == 0) {
            String.format(Locale.US, "%.1fx", normalized)
        } else {
            String.format(Locale.US, "%.2fx", normalized)
        }
    }
}
