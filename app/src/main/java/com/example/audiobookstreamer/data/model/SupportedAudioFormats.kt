package com.example.audiobookstreamer.data.model

/**
 * Single source of truth for audio file extensions supported across WebDAV discovery,
 * display title formatting, MP4 lazy header/cover probing, and playback routing.
 */
object SupportedAudioFormats {

    /** Container extensions handled by the cloud-only Lazy MP4 engine & MP4 cover prefetcher. */
    val MP4_CONTAINER_EXTENSIONS: List<String> = listOf(".m4b", ".m4a", ".mp4")

    /** All audio extensions surfaced in the WebDAV Library and stripped from display titles. */
    val SUPPORTED_EXTENSIONS: List<String> = listOf(".m4b", ".m4a", ".mp4", ".mp3")

    fun isSupportedAudioFile(nameOrPath: String): Boolean {
        val clean = stripQueryAndFragment(nameOrPath)
        return SUPPORTED_EXTENSIONS.any { ext -> clean.endsWith(ext, ignoreCase = true) }
    }

    fun isMp4Container(nameOrPath: String): Boolean {
        val clean = stripQueryAndFragment(nameOrPath)
        return MP4_CONTAINER_EXTENSIONS.any { ext -> clean.endsWith(ext, ignoreCase = true) }
    }

    fun stripSupportedExtension(rawName: String): String {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) return ""
        val matched = SUPPORTED_EXTENSIONS.firstOrNull { ext ->
            trimmed.endsWith(ext, ignoreCase = true) && trimmed.length > ext.length
        }
        val stripped = if (matched != null) {
            trimmed.dropLast(matched.length).trimEnd()
        } else {
            trimmed
        }
        return stripped.ifEmpty { trimmed }
    }

    private fun stripQueryAndFragment(value: String): String {
        val trimmed = value.trim()
        val cut = trimmed.indexOfAny(charArrayOf('?', '#'))
        return if (cut >= 0) trimmed.substring(0, cut) else trimmed
    }
}
