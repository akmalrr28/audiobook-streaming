package com.example.audiobookstreamer.data.webdav

import android.util.Log
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.player.BasicAuthInterceptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Typed outcomes for WebDAV directory listing errors.
 */
sealed class WebDavException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Unauthorized : WebDavException("Autentikasi gagal (HTTP 401). Periksa username atau App Password.")
    class Forbidden : WebDavException("Akses ke folder ini ditolak (HTTP 403).")
    class NotFound : WebDavException("Folder tidak ditemukan di server (HTTP 404).")
    class Network(cause: IOException) : WebDavException(
        "Tidak dapat terhubung ke jaringan atau server WebDAV. Periksa koneksi internet Anda.",
        cause
    )
    class InvalidConfig(message: String) : WebDavException(message)
    class Server(code: Int) : WebDavException("Server WebDAV mengembalikan status HTTP $code.")
}

/**
 * Queries WebDAV collections using PROPFIND (Depth: 1) with Basic authentication.
 */
class WebDavClient(
    private val baseOkHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {

    suspend fun listDirectory(
        settings: WebDavSettings,
        directoryUrl: String = settings.baseUrl
    ): Result<List<WebDavItem>> = withContext(Dispatchers.IO) {
        if (!settings.hasCredentials) {
            return@withContext Result.failure(
                WebDavException.InvalidConfig("Lengkapi URL WebDAV, username, dan password di Pengaturan dulu.")
            )
        }

        val baseUrl = WebDavUrlResolver.normalizeDirectoryUrl(settings.baseUrl)
            ?: return@withContext Result.failure(
                WebDavException.InvalidConfig("URL WebDAV di Pengaturan tidak valid.")
            )
        val targetUrl = WebDavUrlResolver.normalizeDirectoryUrl(directoryUrl)
            ?: return@withContext Result.failure(
                WebDavException.InvalidConfig("URL folder tidak valid.")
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
            Result.failure(WebDavException.InvalidConfig("Gagal membaca daftar folder dari server."))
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
