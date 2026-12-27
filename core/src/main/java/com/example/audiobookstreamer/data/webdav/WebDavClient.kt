package com.example.audiobookstreamer.data.webdav

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.model.BookIdentity
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.player.BasicAuthInterceptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Typed outcomes for WebDAV directory listing errors.
 */
sealed class WebDavException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Unauthorized : WebDavException("Sign-in failed (HTTP 401). Check your username and password in Settings.")
    class Forbidden : WebDavException("Access denied for this folder (HTTP 403).")
    class NotFound : WebDavException("Folder not found on the server (HTTP 404).")
    class Network(cause: IOException) : WebDavException(
        "Can't reach the WebDAV server. Check your internet connection and try again.",
        cause
    )
    class InvalidConfig(message: String) : WebDavException(message)
    class Server(code: Int) : WebDavException("The WebDAV server returned an error (HTTP $code).")
}

/**
 * Queries WebDAV collections using PROPFIND (Depth: 1) with Basic authentication.
 */
class WebDavClient(
    private val baseOkHttpClient: OkHttpClient = WebDavNetworkPool.baseClient
) {

    suspend fun listDirectory(
        settings: WebDavSettings,
        directoryUrl: String = settings.baseUrl
    ): Result<List<WebDavItem>> = withContext(Dispatchers.IO) {
        if (!settings.hasCredentials) {
            return@withContext Result.failure(
                WebDavException.InvalidConfig("Add your WebDAV URL, username, and password in Settings first.")
            )
        }

        val baseUrl = WebDavUrlResolver.normalizeDirectoryUrl(settings.baseUrl)
            ?: return@withContext Result.failure(
                WebDavException.InvalidConfig("Your WebDAV URL in Settings isn't valid.")
            )
        val targetUrl = WebDavUrlResolver.normalizeDirectoryUrl(directoryUrl)
            ?: return@withContext Result.failure(
                WebDavException.InvalidConfig("This folder URL isn't valid.")
            )

        val client = baseOkHttpClient.newBuilder()
            .addInterceptor(
                BasicAuthInterceptor(
                    allowedHost = baseUrl.host,
                    username = settings.username,
                    password = settings.password
                )
            )
            .build()

        val request = Request.Builder()
            .url(targetUrl)
            .method("PROPFIND", PROPFIND_XML.toRequestBody(XML_MEDIA_TYPE))
            .header("Depth", "1")
            .build()

        try {
            client.newCall(request).execute().use { response ->
                CoreLogger.d(TAG, "PROPFIND ${targetUrl.encodedPath} -> ${response.code}")
                when (response.code) {
                    200, 207 -> {
                        val bodyStream = response.body.byteStream()
                        val items = WebDavPropfindParser.parse(
                            xmlStream = bodyStream,
                            requestUrl = targetUrl,
                            baseUrl = baseUrl
                        )
                        Result.success(items)
                    }
                    401 -> Result.failure(WebDavException.Unauthorized())
                    403 -> Result.failure(WebDavException.Forbidden())
                    404 -> Result.failure(WebDavException.NotFound())
                    else -> Result.failure(WebDavException.Server(response.code))
                }
            }
        } catch (e: IOException) {
            CoreLogger.w(TAG, "PROPFIND network error on ${targetUrl.encodedPath}: ${e.javaClass.simpleName}")
            Result.failure(WebDavException.Network(e))
        } catch (e: Exception) {
            CoreLogger.w(TAG, "PROPFIND parse/unexpected error: ${e.javaClass.simpleName}")
            Result.failure(WebDavException.InvalidConfig("Couldn't read the folder list from the server."))
        }
    }

    /**
     * Recursively discovers all .m4b audiobooks under [settings.baseUrl] using bounded sequential
     * PROPFIND (Depth: 1) traversal, returning a flat deduplicated list sorted by title.
     * Safe for Koofr WebDAV (single-stream HTTP/1.1 connection reuse, no Depth: infinity).
     */
    suspend fun listAllAudiobooks(
        settings: WebDavSettings,
        maxDepth: Int = DEFAULT_MAX_SCAN_DEPTH,
        maxDirectories: Int = DEFAULT_MAX_SCAN_DIRECTORIES
    ): Result<List<WebDavItem>> = withContext(Dispatchers.IO) {
        if (!settings.hasCredentials) {
            return@withContext Result.failure(
                WebDavException.InvalidConfig("Add your WebDAV URL, username, and password in Settings first.")
            )
        }
        val rootUrl = WebDavUrlResolver.normalizeDirectoryUrl(settings.baseUrl)?.toString()
            ?: return@withContext Result.failure(
                WebDavException.InvalidConfig("Your WebDAV URL in Settings isn't valid.")
            )

        val queue = ArrayDeque<Pair<String, Int>>()
        val visited = HashSet<String>()
        val discoveredBooks = LinkedHashMap<String, WebDavItem>()

        queue.addLast(rootUrl to 0)
        visited.add(rootUrl)

        var scannedDirs = 0
        while (queue.isNotEmpty() && scannedDirs < maxDirectories) {
            val (dirUrl, depth) = queue.removeFirst()
            scannedDirs++

            val pageResult = listDirectory(settings = settings, directoryUrl = dirUrl)
            val entries = pageResult.getOrElse { error ->
                // Propagate root error directly; skip inaccessible nested subfolders gracefully.
                if (depth == 0) {
                    return@withContext Result.failure(error)
                }
                CoreLogger.w(TAG, "Skipping inaccessible subfolder at depth=$depth: ${error.javaClass.simpleName}")
                continue
            }

            for (entry in entries) {
                if (entry.isDirectory) {
                    if (depth < maxDepth &&
                        !shouldSkipDirectoryName(entry.name) &&
                        visited.add(entry.url)
                    ) {
                        queue.addLast(entry.url to (depth + 1))
                    }
                } else {
                    discoveredBooks[entry.url] = entry
                }
            }
        }

        val sorted = discoveredBooks.values.sortedWith(
            compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        )
        Result.success(sorted)
    }

    /**
     * Aggregated scan outcome across multiple enabled WebDAV accounts.
     * [accountErrors] maps `accountName -> errorMessage` for any accounts that failed while
     * other accounts succeeded.
     */
    data class MultiAccountScanResult(
        val books: List<WebDavItem>,
        val accountErrors: Map<String, String> = emptyMap()
    )

    /**
     * Sequentially scans every enabled [WebDavAccount] and merges all discovered audiobooks into
     * one unified flat list, tagging each [WebDavItem] with its owning [WebDavAccount.id] and
     * scoped [WebDavItem.bookId].
     */
    suspend fun listAllAudiobooksAcrossAccounts(
        accounts: List<WebDavAccount>,
        maxDepth: Int = DEFAULT_MAX_SCAN_DEPTH,
        maxDirectories: Int = DEFAULT_MAX_SCAN_DIRECTORIES
    ): Result<MultiAccountScanResult> = withContext(Dispatchers.IO) {
        val active = accounts.filter { it.enabled && it.hasCredentials }
        if (active.isEmpty()) {
            return@withContext Result.failure(
                WebDavException.InvalidConfig("Add at least one enabled WebDAV account in Settings first.")
            )
        }

        val combined = LinkedHashMap<String, WebDavItem>()
        val errors = LinkedHashMap<String, String>()
        var firstFailure: Throwable? = null
        var succeededCount = 0

        for (account in active) {
            val scan = listAllAudiobooks(
                settings = account.toWebDavSettings(),
                maxDepth = maxDepth,
                maxDirectories = maxDirectories
            )
            scan.fold(
                onSuccess = { items ->
                    succeededCount++
                    for (item in items) {
                        val scopedId = BookIdentity.buildBookId(account.id, item.url)
                        combined[scopedId] = item.copy(
                            accountId = account.id,
                            bookId = scopedId
                        )
                    }
                },
                onFailure = { err ->
                    if (firstFailure == null) firstFailure = err
                    errors[account.name] = err.message ?: "Couldn't refresh account."
                    CoreLogger.w(TAG, "Account '${account.name}' scan failed: ${err.message}")
                }
            )
        }

        if (succeededCount == 0) {
            return@withContext Result.failure(
                firstFailure ?: WebDavException.InvalidConfig("Couldn't refresh any WebDAV account.")
            )
        }

        val sorted = combined.values.sortedWith(
            compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        )
        Result.success(MultiAccountScanResult(books = sorted, accountErrors = errors))
    }

    private fun shouldSkipDirectoryName(name: String): Boolean {
        val trimmed = name.trim()
        return trimmed.startsWith(".") ||
            trimmed.startsWith("@") ||
            trimmed.startsWith("#")
    }

    private companion object {
        const val TAG = "WebDavClient"
        const val DEFAULT_MAX_SCAN_DEPTH = 4
        const val DEFAULT_MAX_SCAN_DIRECTORIES = 60
        val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
        const val PROPFIND_XML = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:displayname />
    <d:resourcetype />
    <d:getcontentlength />
  </d:prop>
</d:propfind>"""
    }
}
