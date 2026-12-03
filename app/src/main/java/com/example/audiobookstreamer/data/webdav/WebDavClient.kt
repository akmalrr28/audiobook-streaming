package com.example.audiobookstreamer.data.webdav

import android.util.Log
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
                Log.d(TAG, "PROPFIND ${targetUrl.encodedPath} -> ${response.code}")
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
            Log.w(TAG, "PROPFIND network error on ${targetUrl.encodedPath}: ${e.javaClass.simpleName}")
            Result.failure(WebDavException.Network(e))
        } catch (e: Exception) {
            Log.w(TAG, "PROPFIND parse/unexpected error: ${e.javaClass.simpleName}")
            Result.failure(WebDavException.InvalidConfig("Couldn't read the folder list from the server."))
        }
    }

    private companion object {
        const val TAG = "WebDavClient"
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
