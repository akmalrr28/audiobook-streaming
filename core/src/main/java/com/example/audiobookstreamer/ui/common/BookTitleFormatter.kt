package com.example.audiobookstreamer.ui.common

import com.example.audiobookstreamer.data.model.SupportedAudioFormats

/**
 * Formats raw audiobook filenames into clean listener-friendly display titles
 * by removing supported audio file extensions while keeping the underlying path intact.
 */
object BookTitleFormatter {
    fun format(rawTitle: String): String {
        return SupportedAudioFormats.stripSupportedExtension(rawTitle)
    }
}
