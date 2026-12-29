package com.example.audiobookstreamer.data.download

import java.security.MessageDigest

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    COMPLETED,
    FAILED
}

data class DownloadedBookRecord(
    val bookId: String,
    val fileName: String,
    val localLocation: String,
    val sizeBytes: Long,
    val downloadedAtMs: Long
)

data class DownloadProgress(
    val bookId: String,
    val fileName: String,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

/**
 * Produces safe, readable local filenames compatible with Windows NTFS and Android SAF/ext4
 * while preserving the audiobook's original extension and avoiding accidental collisions.
 */
object DownloadFileNameSanitizer {

    private val ILLEGAL_CHARS = Regex("""[<>:"/\\|?*\u0000-\u001F]""")
    private val MULTI_SPACES = Regex("""\s+""")

    fun sanitizeFileName(rawName: String, bookId: String = ""): String {
        val trimmed = rawName.trim()
        val lastDot = trimmed.lastIndexOf('.')
        val hasExt = lastDot > 0 && lastDot < trimmed.lastIndex && (trimmed.length - lastDot) <= 8
        val rawBase = if (hasExt) trimmed.substring(0, lastDot) else trimmed
        val rawExt = if (hasExt) trimmed.substring(lastDot) else ".m4b"

        val cleanBase = rawBase
            .replace(ILLEGAL_CHARS, " ")
            .replace(MULTI_SPACES, " ")
            .trim()
            .trimEnd('.', ' ')
            .take(140)
            .ifBlank { fallbackBase(bookId) }

        val cleanExt = rawExt
            .replace(ILLEGAL_CHARS, "")
            .trim()
            .lowercase()
            .let { if (it.startsWith(".") && it.length >= 2) it else ".m4b" }

        return "$cleanBase$cleanExt"
    }

    fun disambiguateFileName(sanitizedName: String, bookId: String): String {
        val lastDot = sanitizedName.lastIndexOf('.')
        val base = if (lastDot > 0) sanitizedName.substring(0, lastDot) else sanitizedName
        val ext = if (lastDot > 0) sanitizedName.substring(lastDot) else ".m4b"
        val suffix = shortHash(bookId)
        return "${base.take(128)}_$suffix$ext"
    }

    private fun fallbackBase(bookId: String): String {
        return if (bookId.isNotBlank()) "audiobook_${shortHash(bookId)}" else "audiobook"
    }

    private fun shortHash(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.take(4).joinToString("") { "%02x".format(it) }
    }
}
