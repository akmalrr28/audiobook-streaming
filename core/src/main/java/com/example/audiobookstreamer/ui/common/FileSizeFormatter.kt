package com.example.audiobookstreamer.ui.common

import java.util.Locale

/**
 * Formats byte counts into human-readable file sizes (B, KB, MB, GB).
 */
object FileSizeFormatter {
    fun format(bytes: Long?): String {
        if (bytes == null || bytes < 0L) return ""
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }
}
