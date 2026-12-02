package com.example.audiobookstreamer.data.webdav

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Resolves and normalizes WebDAV directory and file URLs.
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
            return Result.failure(IllegalArgumentException("Path file .m4b tidak boleh kosong."))
        }
        for (segment in segments) {
            builder.addPathSegment(segment)
        }
        return Result.success(builder.build())
    }

    fun normalizeDirectoryUrl(url: String): HttpUrl? {
        val parsed = url.trim().toHttpUrlOrNull() ?: return null
        val encodedSegments = parsed.encodedPathSegments.filter { it.isNotEmpty() }
        val normalizedPath = if (encodedSegments.isEmpty()) {
            "/"
        } else {
            "/" + encodedSegments.joinToString("/") + "/"
        }
        return parsed.newBuilder().encodedPath(normalizedPath).build()
    }

    fun computeRelativePath(baseUrl: HttpUrl, itemUrl: HttpUrl): String {
        val baseSegments = baseUrl.pathSegments.filter { it.isNotEmpty() }
        val itemSegments = itemUrl.pathSegments.filter { it.isNotEmpty() }
        val matchesPrefix = itemSegments.size >= baseSegments.size &&
            baseSegments.indices.all { idx -> itemSegments[idx] == baseSegments[idx] }
        return if (matchesPrefix) {
            itemSegments.drop(baseSegments.size).joinToString("/")
        } else {
            itemSegments.joinToString("/")
        }
    }
}
