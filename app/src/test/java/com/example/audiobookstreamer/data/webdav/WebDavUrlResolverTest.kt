package com.example.audiobookstreamer.data.webdav

import com.example.audiobookstreamer.data.model.WebDavSettings
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavUrlResolverTest {

    @Test
    fun resolvesRelativePathWithSpacesAgainstKoofrBaseUrl() {
        val result = WebDavUrlResolver.resolveFileUrl(
            baseUrl = "https://app.koofr.net/dav/Koofr/",
            filePath = "/Audiobooks/Dune Book 1.m4b"
        )

        assertTrue(result.isSuccess)
        assertEquals(
            "https://app.koofr.net/dav/Koofr/Audiobooks/Dune%20Book%201.m4b",
            result.getOrThrow().toString()
        )
    }

    @Test
    fun resolvesRelativePathWithoutTrailingSlashOnBaseUrl() {
        val result = WebDavUrlResolver.resolveFileUrl(
            baseUrl = "https://app.koofr.net/dav/Koofr",
            filePath = "books/sample.m4b"
        )

        assertTrue(result.isSuccess)
        assertEquals(
            "https://app.koofr.net/dav/Koofr/books/sample.m4b",
            result.getOrThrow().toString()
        )
    }

    @Test
    fun acceptsDirectHttpsFileUrl() {
        val url = "https://app.koofr.net/dav/Koofr/My%20Book.m4b"
        val result = WebDavUrlResolver.resolveFileUrl(
            baseUrl = "https://app.koofr.net/dav/Koofr/",
            filePath = url
        )

        assertTrue(result.isSuccess)
        assertEquals(url, result.getOrThrow().toString())
    }

    @Test
    fun failsOnEmptyFilePathOrInvalidBaseUrl() {
        assertTrue(WebDavUrlResolver.resolveFileUrl("https://app.koofr.net/dav/Koofr/", "   ").isFailure)
        assertTrue(WebDavUrlResolver.resolveFileUrl("not-a-url", "book.m4b").isFailure)
    }

    @Test
    fun webDavSettingsToStringRedactsPassword() {
        val settings = WebDavSettings(
            baseUrl = "https://app.koofr.net/dav/Koofr/",
            username = "user@example.com",
            password = "super-secret-password",
            lastFilePath = "book.m4b"
        )
        val rendered = settings.toString()
        assertFalse(rendered.contains("super-secret-password"))
        assertTrue(rendered.contains("<redacted>"))
    }

    @Test
    fun normalizesDirectoryUrlsAndComputesRelativePaths() {
        val normalized = WebDavUrlResolver.normalizeDirectoryUrl("https://app.koofr.net/dav/Koofr")
        assertEquals("https://app.koofr.net/dav/Koofr/", normalized.toString())

        val relative = WebDavUrlResolver.computeRelativePath(
            baseUrl = "https://app.koofr.net/dav/Koofr/".toHttpUrl(),
            itemUrl = "https://app.koofr.net/dav/Koofr/Audiobook/Book%20One.m4b".toHttpUrl()
        )
        assertEquals("Audiobook/Book One.m4b", relative)
    }
}
