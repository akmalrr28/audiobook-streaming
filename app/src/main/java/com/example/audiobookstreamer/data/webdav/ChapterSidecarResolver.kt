package com.example.audiobookstreamer.data.webdav

import okhttp3.HttpUrl

/**
 * Derives the companion `<basename>.chapters.json` URL for an `.m4b` book URL.
 */
object ChapterSidecarResolver {

    fun resolveSidecarUrl(bookUrl: HttpUrl): HttpUrl? {
        val segments = bookUrl.pathSegments.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null

        val fileName = segments.last()
        val baseName = if (fileName.endsWith(".m4b", ignoreCase = true)) {
            fileName.dropLast(4)
        } else {
            val dotIndex = fileName.lastIndexOf('.')
            if (dotIndex > 0) fileName.substring(0, dotIndex) else fileName
        }
        if (baseName.isBlank()) return null

        val builder = bookUrl.newBuilder()
            .encodedPath("/")
            .query(null)
            .fragment(null)

        for (i in 0 until segments.lastIndex) {
            builder.addPathSegment(segments[i])
        }
        builder.addPathSegment("$baseName.chapters.json")
        return builder.build()
    }
}
