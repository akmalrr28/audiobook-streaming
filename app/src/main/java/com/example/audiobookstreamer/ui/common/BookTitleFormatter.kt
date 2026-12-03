package com.example.audiobookstreamer.ui.common

/**
 * Formats raw audiobook filenames into clean listener-friendly display titles
 * by removing trailing .m4b extensions while keeping the underlying path intact.
 */
object BookTitleFormatter {
    fun format(rawTitle: String): String {
        val trimmed = rawTitle.trim()
        if (trimmed.isEmpty()) return ""
        val withoutExt = if (trimmed.endsWith(".m4b", ignoreCase = true) && trimmed.length > 4) {
            trimmed.dropLast(4).trimEnd()
        } else {
            trimmed
        }
        return withoutExt.ifEmpty { trimmed }
    }
}
