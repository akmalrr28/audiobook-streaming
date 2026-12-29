package com.example.audiobookstreamer.data.webdav

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.download.DownloadFileNameSanitizer
import com.example.audiobookstreamer.data.model.BookIdentity
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

data class WebDavStorageQuota(
    val accountId: String,
    val usedBytes: Long?,
    val availableBytes: Long?,
    val isLoading: Boolean = false
) {
    val totalBytes: Long?
        get() = if (usedBytes != null && availableBytes != null) usedBytes + availableBytes else null

    fun hasSpaceFor(fileSizeBytes: Long): Boolean {
        val avail = availableBytes ?: return true
        return fileSizeBytes <= 0L || avail >= fileSizeBytes
    }
}

enum class UploadStatus {
    UPLOADING,
    COMPLETED,
    FAILED
}

data class UploadProgress(
    val uploadId: String,
    val fileName: String,
    val accountId: String,
    val accountName: String,
    val remoteFolder: String,
    val uploadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val status: UploadStatus = UploadStatus.UPLOADING,
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (uploadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

/**
 * Handles write-capable WebDAV operations (storage quota `PROPFIND`, folder discovery,
 * `MKCOL`, streaming `PUT` upload with progress & cancellation, and `DELETE`).
 * Never logs credentials or `Authorization` headers.
 */
class WebDavUploadClient(
    private val client: OkHttpClient = defaultUploadClient(),
    private val webDavClient: WebDavClient = WebDavClient()
) {

    suspend fun fetchStorageQuota(account: WebDavAccount): WebDavStorageQuota = withContext(Dispatchers.IO) {
        val baseUrl = WebDavUrlResolver.normalizeDirectoryUrl(account.baseUrl)
            ?: return@withContext WebDavStorageQuota(account.id, usedBytes = null, availableBytes = null)

        val request = Request.Builder()
            .url(baseUrl)
            .header("Authorization", Credentials.basic(account.username, account.password, Charsets.UTF_8))
            .header("Depth", "0")
            .method("PROPFIND", QUOTA_PROPFIND_XML.toRequestBody(XML_MEDIA_TYPE))
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                if (response.code != 200 && response.code != 207) {
                    return@use WebDavStorageQuota(account.id, usedBytes = null, availableBytes = null)
                }
                val xml = response.body.string()
                val (used, available) = parseQuotaXml(xml)
                WebDavStorageQuota(account.id, usedBytes = used, availableBytes = available)
            }
        }.getOrElse {
            WebDavStorageQuota(account.id, usedBytes = null, availableBytes = null)
        }
    }

    /**
     * Lists existing folders in [account] (up to [maxDepth] levels deep), returning normalized
     * relative folder paths (`""` for root, `"Sci-Fi"`, `"Sci-Fi/Red Rising"`, etc.).
     */
    suspend fun listFolders(account: WebDavAccount, maxDepth: Int = 2): List<String> = withContext(Dispatchers.IO) {
        val settings = WebDavSettings(
            baseUrl = account.baseUrl,
            username = account.username,
            password = account.password,
            accounts = listOf(account)
        )
        val found = LinkedHashSet<String>()
        found.add("") // Root always available

        val queue = ArrayDeque<Pair<String, Int>>()
        queue.add(account.baseUrl to 0)
        val visited = HashSet<String>()

        while (queue.isNotEmpty() && found.size < MAX_LISTED_FOLDERS) {
            val (dirUrl, depth) = queue.removeFirst()
            if (!visited.add(dirUrl)) continue
            val items = webDavClient.listDirectory(settings, dirUrl).getOrNull() ?: continue
            for (item in items) {
                if (!item.isDirectory) continue
                if (item.name.startsWith(".")) continue
                val rel = normalizeRelativeFolder(item.relativePath)
                if (rel.isNotEmpty()) {
                    found.add(rel)
                    if (depth + 1 < maxDepth) {
                        queue.add(item.url to (depth + 1))
                    }
                }
            }
        }
        listOf("") + found.filter { it.isNotEmpty() }.sortedBy { it.lowercase() }
    }

    suspend fun ensureDirectoryExists(
        account: WebDavAccount,
        relativeFolder: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanFolder = normalizeRelativeFolder(relativeFolder)
        if (cleanFolder.isEmpty()) return@withContext Result.success(Unit)

        val baseUrl = WebDavUrlResolver.normalizeDirectoryUrl(account.baseUrl)
            ?: return@withContext Result.failure(IOException("Invalid WebDAV base URL for ${account.name}."))

        val authHeader = Credentials.basic(account.username, account.password, Charsets.UTF_8)
        val segments = cleanFolder.split('/').filter { it.isNotBlank() }
        var builder = baseUrl.newBuilder()

        for (segment in segments) {
            builder = builder.addPathSegment(segment)
            val dirUrl = builder.build().newBuilder().addPathSegment("").build()
            val req = Request.Builder()
                .url(dirUrl)
                .header("Authorization", authHeader)
                .method("MKCOL", ByteArray(0).toRequestBody(null))
                .build()
            try {
                client.newCall(req).execute().use { response ->
                    // 201 Created, 200/204 OK, 405 Already Exists, 301/409 (some servers return 405/301 for existing dirs)
                    if (response.code !in setOf(200, 201, 204, 301, 405)) {
                        if (response.code == 401) {
                            return@withContext Result.failure(IOException("Authentication failed (HTTP 401)."))
                        }
                        if (response.code == 403) {
                            return@withContext Result.failure(IOException("Permission denied creating folder '$segment' (HTTP 403)."))
                        }
                    }
                }
            } catch (e: IOException) {
                return@withContext Result.failure(IOException("Network error creating folder '$segment'.", e))
            }
        }
        Result.success(Unit)
    }

    suspend fun uploadFile(
        account: WebDavAccount,
        remoteFolder: String,
        fileName: String,
        contentLength: Long,
        openInputStream: () -> InputStream,
        onProgress: (uploadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<WebDavItem> = withContext(Dispatchers.IO) {
        val baseUrl = WebDavUrlResolver.normalizeDirectoryUrl(account.baseUrl)
            ?: return@withContext Result.failure(IOException("Invalid WebDAV URL for ${account.name}."))

        val cleanFolder = normalizeRelativeFolder(remoteFolder)
        val safeFileName = DownloadFileNameSanitizer.sanitizeFileName(fileName)

        if (cleanFolder.isNotEmpty()) {
            val mkResult = ensureDirectoryExists(account, cleanFolder)
            if (mkResult.isFailure) {
                return@withContext Result.failure(mkResult.exceptionOrNull() ?: IOException("Couldn't create destination folder."))
            }
        }

        val targetUrl = buildTargetFileUrl(baseUrl, cleanFolder, safeFileName)
        val relativePath = if (cleanFolder.isEmpty()) safeFileName else "$cleanFolder/$safeFileName"
        val authHeader = Credentials.basic(account.username, account.password, Charsets.UTF_8)
        val coroutineContext = currentCoroutineContext()

        val streamingBody = object : RequestBody() {
            override fun contentType(): MediaType = mediaTypeFor(safeFileName)
            override fun contentLength(): Long = if (contentLength > 0L) contentLength else -1L
            override fun isOneShot(): Boolean = true

            override fun writeTo(sink: BufferedSink) {
                var uploaded = 0L
                var lastReported = -1L
                var lastReportMs = 0L
                val buffer = ByteArray(128 * 1024)
                openInputStream().use { input ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        sink.write(buffer, 0, read)
                        uploaded += read
                        val nowMs = System.currentTimeMillis()
                        if (uploaded - lastReported >= PROGRESS_STEP_BYTES ||
                            nowMs - lastReportMs >= PROGRESS_STEP_MS
                        ) {
                            lastReported = uploaded
                            lastReportMs = nowMs
                            onProgress(uploaded, contentLength.coerceAtLeast(uploaded))
                        }
                    }
                    sink.flush()
                }
                onProgress(uploaded, contentLength.coerceAtLeast(uploaded))
            }
        }

        val request = Request.Builder()
            .url(targetUrl)
            .header("Authorization", authHeader)
            .put(streamingBody)
            .build()

        val call = client.newCall(request)
        try {
            call.execute().use { response ->
                CoreLogger.i(TAG, "PUT ${targetUrl.encodedPath} -> ${response.code}")
                if (response.code in setOf(200, 201, 204)) {
                    val urlStr = targetUrl.toString()
                    val created = WebDavItem(
                        name = safeFileName,
                        url = urlStr,
                        isDirectory = false,
                        sizeBytes = contentLength.takeIf { it > 0L },
                        relativePath = relativePath,
                        accountId = account.id,
                        bookId = BookIdentity.buildBookId(account.id, urlStr)
                    )
                    Result.success(created)
                } else {
                    val msg = when (response.code) {
                        401 -> "Authentication failed (HTTP 401). Check your credentials for ${account.name}."
                        403 -> "Upload not allowed on ${account.name} (HTTP 403)."
                        409 -> "Destination folder conflict on ${account.name} (HTTP 409)."
                        413, 507 -> "Not enough storage space left on ${account.name} (HTTP ${response.code})."
                        else -> "Upload failed on ${account.name} (HTTP ${response.code})."
                    }
                    Result.failure(IOException(msg))
                }
            }
        } catch (ce: CancellationException) {
            call.cancel()
            throw ce
        } catch (e: IOException) {
            call.cancel()
            Result.failure(IOException(e.message ?: "Network error while uploading to ${account.name}.", e))
        } catch (e: Exception) {
            call.cancel()
            Result.failure(e)
        }
    }

    suspend fun deleteRemoteFile(
        account: WebDavAccount,
        remoteUrl: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(remoteUrl)
            .header("Authorization", Credentials.basic(account.username, account.password, Charsets.UTF_8))
            .delete()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                CoreLogger.i(TAG, "DELETE -> ${response.code}")
                when (response.code) {
                    200, 202, 204, 404 -> Result.success(Unit)
                    401 -> Result.failure(IOException("Authentication failed (HTTP 401) for ${account.name}."))
                    403 -> Result.failure(IOException("Delete permission denied on ${account.name} (HTTP 403)."))
                    423 -> Result.failure(IOException("File is temporarily locked on ${account.name} (HTTP 423). Try again in a moment."))
                    else -> Result.failure(IOException("Couldn't delete file from ${account.name} (HTTP ${response.code})."))
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            Result.failure(IOException("Network error while deleting file from ${account.name}.", e))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        private const val TAG = "WebDavUpload"
        private const val PROGRESS_STEP_BYTES = 128L * 1024L
        private const val PROGRESS_STEP_MS = 250L
        private const val MAX_LISTED_FOLDERS = 64
        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()

        private val QUOTA_PROPFIND_XML = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:propfind xmlns:D="DAV:">
              <D:prop>
                <D:quota-available-bytes/>
                <D:quota-used-bytes/>
              </D:prop>
            </D:propfind>
        """.trimIndent()

        private val USED_BYTES_REGEX = Regex(
            """<(?:[A-Za-z0-9_-]+:)?quota-used-bytes[^>]*>\s*(\d+)\s*</(?:[A-Za-z0-9_-]+:)?quota-used-bytes>""",
            RegexOption.IGNORE_CASE
        )
        private val AVAILABLE_BYTES_REGEX = Regex(
            """<(?:[A-Za-z0-9_-]+:)?quota-available-bytes[^>]*>\s*(\d+)\s*</(?:[A-Za-z0-9_-]+:)?quota-available-bytes>""",
            RegexOption.IGNORE_CASE
        )

        fun parseQuotaXml(xml: String): Pair<Long?, Long?> {
            val used = USED_BYTES_REGEX.find(xml)?.groupValues?.getOrNull(1)?.toLongOrNull()
            val available = AVAILABLE_BYTES_REGEX.find(xml)?.groupValues?.getOrNull(1)?.toLongOrNull()
            return used to available
        }

        fun normalizeRelativeFolder(raw: String): String {
            return raw.replace('\\', '/')
                .split('/')
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != "." && it != ".." }
                .joinToString("/")
        }

        fun buildTargetFileUrl(baseUrl: HttpUrl, cleanFolder: String, fileName: String): HttpUrl {
            val builder = baseUrl.newBuilder()
            if (cleanFolder.isNotEmpty()) {
                cleanFolder.split('/').filter { it.isNotBlank() }.forEach { seg ->
                    builder.addPathSegment(seg)
                }
            }
            builder.addPathSegment(fileName)
            return builder.build()
        }

        private fun mediaTypeFor(fileName: String): MediaType = when (fileName.substringAfterLast('.', "").lowercase()) {
            "m4b", "m4a", "mp4" -> "audio/mp4".toMediaType()
            "mp3" -> "audio/mpeg".toMediaType()
            else -> "application/octet-stream".toMediaType()
        }

        private fun defaultUploadClient(): OkHttpClient = WebDavNetworkPool.baseClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS) // Large uploads must not time out
            .build()
    }
}
