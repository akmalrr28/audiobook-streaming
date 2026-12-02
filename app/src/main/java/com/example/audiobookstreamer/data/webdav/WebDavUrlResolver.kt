package com.example.audiobookstreamer.data.webdav

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Resolves a WebDAV base URL and a relative file path (or full URL) into
 * an HTTP URL with properly encoded path segments.
 */
object WebDavUrlResolver {
    fun resolveFileUrl(baseUrl: String, filePath: String): Result<HttpUrl> {
        val trimmedPath = filePath.trim()
        if (trimmedPath.isEmpty()) {
            return Result.failure(IllegalArgumentException("Path file .m4b tidak boleh kosong."))
        }

        if (trimmedPath.startsWith("http://", ignoreCase = true) ||
            trimmedPath.startsWith("https://", ignoreCase = true)
        ) {
            val directUrl = trimmedPath.toHttpUrlOrNull()
                ?: return Result.failure(IllegalArgumentException("URL file tidak valid."))
            return Result.success(directUrl)
        }

        val parsedBase = baseUrl.trim().toHttpUrlOrNull()
            ?: return Result.failure(IllegalArgumentException("URL WebDAV tidak valid."))

        val builder = parsedBase.newBuilder()
        val segments = trimmedPath.trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) {
            return Result.failure(IllegalArgumentException("Path file .m4b tidak valid."))
        }
        for (segment in segments) {
            builder.addPathSegment(segment)
        }
        return Result.success(builder.build())
    }
}
