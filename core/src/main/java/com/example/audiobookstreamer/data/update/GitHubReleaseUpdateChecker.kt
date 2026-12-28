package com.example.audiobookstreamer.data.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Checks GitHub Releases for newer versions of Audiobook Streamer and downloads
 * verified platform installers (`.apk` for Android, `.msi` for Windows x64) directly in-app.
 */
class GitHubReleaseUpdateChecker(
    private val owner: String = DEFAULT_OWNER,
    private val repo: String = DEFAULT_REPO,
    private val client: OkHttpClient = defaultClient()
) {

    suspend fun checkForUpdate(
        currentVersion: String,
        platform: AppPlatform
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val currentSemVer = SemanticVersion.parse(currentVersion)
            ?: return@withContext UpdateCheckResult.Error("Invalid current app version: $currentVersion")

        val apiUrl = "https://api.github.com/repos/$owner/$repo/releases?per_page=15"
        val request = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "AudiobookStreamer/$currentVersion")
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val reason = when (response.code) {
                        404 -> "No published release found yet."
                        403, 429 -> "GitHub API rate limit reached. Try again later."
                        else -> "Update check failed (HTTP ${response.code})."
                    }
                    return@withContext UpdateCheckResult.Error(reason)
                }
                val body = response.body.string()
                val release = parseLatestReleaseForPlatformJson(body, platform)
                    ?: return@withContext UpdateCheckResult.UpToDate(currentVersion)

                val latestSemVer = SemanticVersion.parse(release.versionName)
                    ?: return@withContext UpdateCheckResult.Error("Unrecognized release version: ${release.tagName}")

                if (latestSemVer > currentSemVer) {
                    UpdateCheckResult.UpdateAvailable(release)
                } else {
                    UpdateCheckResult.UpToDate(currentVersion)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            UpdateCheckResult.Error("Couldn't reach GitHub. Check your internet connection.")
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: "Update check failed.")
        }
    }

    suspend fun downloadAndVerify(
        release: ReleaseInfo,
        targetFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
        onVerifying: () -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        targetFile.parentFile?.mkdirs()
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        if (partFile.exists()) partFile.delete()

        val call = client.newCall(
            Request.Builder()
                .url(release.assetDownloadUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "AudiobookStreamer/${release.versionName}")
                .build()
        )

        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException("Download failed (HTTP ${response.code}).")
                    )
                }
                val body = response.body
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.assetSizeBytes

                var downloaded = 0L
                var lastReported = -1L
                val buffer = ByteArray(64 * 1024)
                body.byteStream().use { input ->
                    partFile.outputStream().use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (downloaded - lastReported >= 64 * 1024 || downloaded == totalBytes) {
                                lastReported = downloaded
                                onProgress(downloaded, totalBytes)
                            }
                        }
                    }
                }
                onProgress(downloaded, totalBytes.coerceAtLeast(downloaded))
            }

            currentCoroutineContext().ensureActive()
            onVerifying()

            val checksumsUrl = release.checksumsUrl
            if (!checksumsUrl.isNullOrBlank()) {
                val expectedHash = fetchExpectedSha256(checksumsUrl, release.assetName, release.versionName)
                if (expectedHash != null && !Sha256Verifier.verifyFile(partFile, expectedHash)) {
                    partFile.delete()
                    return@withContext Result.failure(
                        IOException("Integrity check failed (SHA-256 mismatch). Please try downloading again.")
                    )
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }
            Result.success(targetFile)
        } catch (ce: CancellationException) {
            call.cancel()
            partFile.delete()
            throw ce
        } catch (e: Exception) {
            call.cancel()
            partFile.delete()
            Result.failure(e)
        }
    }

    private fun fetchExpectedSha256(
        checksumsUrl: String,
        assetName: String,
        versionName: String
    ): String? {
        val request = Request.Builder()
            .url(checksumsUrl)
            .header("User-Agent", "AudiobookStreamer/$versionName")
            .build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val text = response.body.string()
                Sha256Verifier.parseChecksums(text)[assetName]
            }
        }.getOrNull()
    }

    companion object {
        const val DEFAULT_OWNER = "akmalrr28"
        const val DEFAULT_REPO = "audiobook-streaming"
        const val AUTO_CHECK_COOLDOWN_MS = 12L * 60L * 60L * 1_000L

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        fun parseLatestReleaseForPlatformJson(jsonArrayText: String, platform: AppPlatform): ReleaseInfo? {
            if (jsonArrayText.isBlank()) return null
            val array = runCatching { JSONArray(jsonArrayText) }.getOrNull() ?: return null
            var bestRelease: ReleaseInfo? = null
            var bestVersion: SemanticVersion? = null
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) continue
                val candidate = parseReleaseObject(obj, platform) ?: continue
                val candidateVer = SemanticVersion.parse(candidate.versionName) ?: continue
                if (bestVersion == null || candidateVer > bestVersion) {
                    bestVersion = candidateVer
                    bestRelease = candidate
                }
            }
            return bestRelease
        }

        fun parseLatestReleaseJson(jsonText: String, platform: AppPlatform): ReleaseInfo? {
            if (jsonText.isBlank()) return null
            val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
            return parseReleaseObject(root, platform)
        }

        private fun parseReleaseObject(root: JSONObject, platform: AppPlatform): ReleaseInfo? {
            if (root.optBoolean("draft", false)) return null

            val tagName = root.optString("tag_name", "").trim()
            if (tagName.isBlank()) return null
            val semVer = SemanticVersion.parse(tagName) ?: return null

            val assets = root.optJSONArray("assets") ?: return null
            var matchedName: String? = null
            var matchedUrl: String? = null
            var matchedSize = 0L
            var checksumsUrl: String? = null

            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "").trim()
                val downloadUrl = asset.optString("browser_download_url", "").trim()
                val size = asset.optLong("size", 0L)
                if (name.isBlank() || downloadUrl.isBlank()) continue

                if (name.equals("SHA256SUMS.txt", ignoreCase = true)) {
                    checksumsUrl = downloadUrl
                    continue
                }

                val isPlatformMatch = when (platform) {
                    AppPlatform.ANDROID -> name.endsWith(".apk", ignoreCase = true)
                    AppPlatform.WINDOWS_X64 -> name.endsWith(".msi", ignoreCase = true)
                }
                if (isPlatformMatch && matchedUrl == null) {
                    matchedName = name
                    matchedUrl = downloadUrl
                    matchedSize = size
                }
            }

            if (matchedName == null || matchedUrl == null) return null

            val rawBody = root.optString("body", "").trim()
            val title = root.optString("name", "").trim().ifBlank { "Audiobook Streamer $tagName" }
            val htmlUrl = root.optString("html_url", "").trim()
            val publishedAt = root.optString("published_at", "").trim()

            return ReleaseInfo(
                versionName = semVer.toString(),
                tagName = tagName,
                title = title,
                notes = summarizeReleaseNotes(rawBody),
                assetName = matchedName,
                assetDownloadUrl = matchedUrl,
                assetSizeBytes = matchedSize,
                checksumsUrl = checksumsUrl,
                htmlUrl = htmlUrl,
                publishedAt = publishedAt
            )
        }

        fun summarizeReleaseNotes(rawNotes: String, maxLines: Int = 8): String {
            if (rawNotes.isBlank()) return ""
            val cleaned = rawNotes
                .lineSequence()
                .map { it.trim() }
                .filter { line ->
                    line.isNotEmpty() &&
                        !line.startsWith("## Download Installer", ignoreCase = true) &&
                        !line.startsWith("- **Android (APK)", ignoreCase = true) &&
                        !line.startsWith("- **Windows Desktop", ignoreCase = true) &&
                        !line.startsWith("- **Checksums:", ignoreCase = true) &&
                        !line.startsWith("- Signed with", ignoreCase = true) &&
                        !line.startsWith("- *First-time switch", ignoreCase = true) &&
                        !line.startsWith("- Bundled with", ignoreCase = true)
                }
                .map { line ->
                    line
                        .removePrefix("## ")
                        .removePrefix("### ")
                        .replace(Regex("""\*\*(.+?)\*\*"""), "$1")
                        .replace(Regex("""`([^`]+)`"""), "$1")
                }
                .take(maxLines)
                .toList()
            return cleaned.joinToString("\n")
        }
    }
}
