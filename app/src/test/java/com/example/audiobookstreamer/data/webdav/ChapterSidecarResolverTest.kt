package com.example.audiobookstreamer.data.webdav

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterSidecarResolverTest {

    @Test
    fun derivesSidecarUrlFromM4bUrlWithSpacesAndPunctuation() {
        val bookUrl =
            "https://app.koofr.net/dav/Koofr/Audiobook/RotE%2001%20Assassin's%20Apprentice%20(2024).m4b".toHttpUrl()

        val sidecar = ChapterSidecarResolver.resolveSidecarUrl(bookUrl)

        assertEquals(
            "https://app.koofr.net/dav/Koofr/Audiobook/RotE%2001%20Assassin's%20Apprentice%20(2024).chapters.json",
            sidecar.toString()
        )
    }

    @Test
    fun handlesUppercaseM4bExtension() {
        val bookUrl = "https://app.koofr.net/dav/Koofr/Mr.%20Mercedes.M4B".toHttpUrl()

        val sidecar = ChapterSidecarResolver.resolveSidecarUrl(bookUrl)

        assertEquals(
            "https://app.koofr.net/dav/Koofr/Mr.%20Mercedes.chapters.json",
            sidecar.toString()
        )
    }
}
