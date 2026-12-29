package com.example.audiobookstreamer.data.download

import com.example.audiobookstreamer.data.webdav.WebDavNetworkPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/**
 * Streams an audiobook file from a WebDAV server (read-only `GET`) directly into a caller-supplied
 * [OutputStream]. Never modifies or deletes remote files and never logs credentials.
 */
class WebDavBookDownloader(
    private val client: OkHttpClient = defaultDownloadClient()
) {

    suspend fun downloadToStream(
        remoteUrl: String,
        username: String,
        password: String,
        expectedSizeBytes: Long? = null,
        openOutputStream: () -> OutputStream,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<Long> = withContext(Dispatchers.IO) {
        val requestBuilder = Request.Builder()
            .url(remoteUrl)
            .get()
            .header("Accept-Encoding", "identity")
        if (username.isNotBlank() || password.isNotBlank()) {
            requestBuilder.header("Authorization", Credentials.basic(username, password, Charsets.UTF_8))
        }

        val call = client.newCall(requestBuilder.build())
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val message = when (response.code) {
                        401 -> "Authentication failed (HTTP 401). Check your WebDAV credentials."
                        403 -> "Access denied for this audiobook (HTTP 403)."
                        404 -> "Audiobook not found on WebDAV server (HTTP 404)."
                        else -> "Download failed (HTTP ${response.code})."
                    }
                    return@withContext Result.failure(IOException(message))
                }

                val body = response.body
                val totalBytes = body.contentLength().takeIf { it > 0L }
                    ?: expectedSizeBytes?.takeIf { it > 0L }
                    ?: 0L

                var downloaded = 0L
                var lastReportedBytes = -1L
                var lastReportTimeMs = 0L
                val buffer = ByteArray(128 * 1024)

                body.byteStream().use { input ->
                    openOutputStream().use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            val nowMs = System.currentTimeMillis()
                            if (downloaded - lastReportedBytes >= PROGRESS_STEP_BYTES ||
                                nowMs - lastReportTimeMs >= PROGRESS_STEP_MS
                            ) {
                                lastReportedBytes = downloaded
                                lastReportTimeMs = nowMs
                                onProgress(downloaded, totalBytes.coerceAtLeast(downloaded))
                            }
                        }
                        output.flush()
                    }
                }

                onProgress(downloaded, totalBytes.coerceAtLeast(downloaded))
                Result.success(downloaded)
            }
        } catch (ce: CancellationException) {
            call.cancel()
            throw ce
        } catch (e: IOException) {
            call.cancel()
            Result.failure(IOException(e.message ?: "Network error while downloading audiobook.", e))
        } catch (e: Exception) {
            call.cancel()
            Result.failure(e)
        }
    }

    companion object {
        private const val PROGRESS_STEP_BYTES = 128L * 1024L
        private const val PROGRESS_STEP_MS = 250L

        private fun defaultDownloadClient(): OkHttpClient = WebDavNetworkPool.baseClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS) // Large audiobooks (1+ GB) must not time out mid-download
            .build()
    }
}
