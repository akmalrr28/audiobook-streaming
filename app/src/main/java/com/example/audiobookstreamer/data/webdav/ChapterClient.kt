package com.example.audiobookstreamer.data.webdav

import android.util.Log
import com.example.audiobookstreamer.data.model.BookChapters
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.player.BasicAuthInterceptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface ChapterFetchResult {
    data class Loaded(val bookChapters: BookChapters) : ChapterFetchResult
    data object NotFound : ChapterFetchResult
    data object Unavailable : ChapterFetchResult
}

/**
 * Fetches optional `<basename>.chapters.json` sidecar files over WebDAV.
 */
class ChapterClient(
    private val baseOkHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {

    suspend fun fetchChapters(
        settings: WebDavSettings,
        bookUrl: HttpUrl
    ): ChapterFetchResult = withContext(Dispatchers.IO) {
        val sidecarUrl = ChapterSidecarResolver.resolveSidecarUrl(bookUrl)
            ?: return@withContext ChapterFetchResult.NotFound

        val allowedHost = settings.baseUrl.trim().toHttpUrlOrNull()?.host.orEmpty()
        val client = if (allowedHost.isNotEmpty() && settings.username.isNotBlank()) {
            baseOkHttpClient.newBuilder()
                .addInterceptor(
                    BasicAuthInterceptor(
                        allowedHost = allowedHost,
                        username = settings.username,
                        password = settings.password
                    )
                )
                .build()
        } else {
            baseOkHttpClient
        }

        val request = Request.Builder()
            .url(sidecarUrl)
            .get()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                Log.d(TAG, "GET ${sidecarUrl.encodedPath} -> ${response.code}")
                when (response.code) {
                    200 -> {
                        val jsonText = response.body.string()
                        ChapterSidecarParser.parse(jsonText).fold(
                            onSuccess = { ChapterFetchResult.Loaded(it) },
                            onFailure = { err ->
                                Log.w(TAG, "Invalid chapter JSON at ${sidecarUrl.encodedPath}: ${err.message}")
                                ChapterFetchResult.Unavailable
                            }
                        )
                    }
                    404 -> ChapterFetchResult.NotFound
                    else -> ChapterFetchResult.Unavailable
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "Failed to fetch chapter sidecar: ${e.javaClass.simpleName}")
            ChapterFetchResult.Unavailable
        }
    }

    private companion object {
        const val TAG = "ChapterClient"
    }
}
