package com.example.audiobookstreamer.data.update

import java.io.File
import java.security.MessageDigest

enum class AppPlatform {
    ANDROID,
    WINDOWS_X64
}

data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int
) : Comparable<SemanticVersion> {

    override fun compareTo(other: SemanticVersion): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        return patch.compareTo(other.patch)
    }

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val VERSION_REGEX = Regex(
            """^(?:(?:android|desktop)-)?v?(\d+)\.(\d+)\.(\d+)(?:[-+].*)?$""",
            RegexOption.IGNORE_CASE
        )

        fun parse(raw: String?): SemanticVersion? {
            val cleaned = raw?.trim().orEmpty()
            val match = VERSION_REGEX.matchEntire(cleaned) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull() ?: return null
            val patch = match.groupValues[3].toIntOrNull() ?: return null
            return SemanticVersion(major, minor, patch)
        }
    }
}

data class ReleaseInfo(
    val versionName: String,
    val tagName: String,
    val title: String,
    val notes: String,
    val assetName: String,
    val assetDownloadUrl: String,
    val assetSizeBytes: Long,
    val checksumsUrl: String?,
    val htmlUrl: String,
    val publishedAt: String
)

sealed class UpdateCheckResult {
    data class UpToDate(val currentVersion: String) : UpdateCheckResult()
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

sealed class AppUpdateState {
    data object Idle : AppUpdateState()
    data object Checking : AppUpdateState()
    data class UpToDate(val checkedAtMs: Long) : AppUpdateState()
    data class Available(
        val release: ReleaseInfo,
        val showNotice: Boolean = true
    ) : AppUpdateState()
    data class Downloading(
        val release: ReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateState() {
        val progressFraction: Float
            get() = if (totalBytes > 0L) {
                (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
    }
    data class Verifying(val release: ReleaseInfo) : AppUpdateState()
    data class ReadyToInstall(
        val release: ReleaseInfo,
        val installerPath: String,
        val needsInstallPermission: Boolean = false
    ) : AppUpdateState()
    data class Error(
        val message: String,
        val release: ReleaseInfo? = null
    ) : AppUpdateState()
}

object Sha256Verifier {

    private val LINE_REGEX = Regex("""^\s*([0-9a-fA-F]{64})\s+\*?(.+?)\s*$""")

    fun parseChecksums(text: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        text.lineSequence().forEach { line ->
            val match = LINE_REGEX.matchEntire(line) ?: return@forEach
            val hash = match.groupValues[1].lowercase()
            val fileName = match.groupValues[2].trim()
            if (fileName.isNotEmpty()) {
                result[fileName] = hash
            }
        }
        return result
    }

    fun computeFileSha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyFile(file: File, expectedHex: String): Boolean {
        if (!file.isFile) return false
        val actual = computeFileSha256Hex(file)
        return actual.equals(expectedHex.trim(), ignoreCase = true)
    }
}
