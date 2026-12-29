package com.example.audiobookstreamer.data.download

import com.example.audiobookstreamer.data.model.WebDavItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalBookMatcherTest {

    private fun book(
        id: String,
        name: String,
        sizeBytes: Long?
    ) = WebDavItem(
        name = name,
        url = "https://app.koofr.net/dav/Koofr/Books/$name",
        isDirectory = false,
        sizeBytes = sizeBytes,
        relativePath = "Books/$name",
        accountId = "primary",
        bookId = id
    )

    @Test
    fun matchesManuallyCopiedFileByNameAndExactSize() {
        val catalog = listOf(
            book("b1", "Red Rising - 06 Light Bringer.m4b", 520_000_000L),
            book("b2", "Dune.m4b", 300_000_000L)
        )
        val local = listOf(
            LocalAudioFileCandidate(
                fileName = "Red Rising - 06 Light Bringer.m4b",
                localLocation = "content://tree/doc/red_rising",
                sizeBytes = 520_000_000L,
                lastModifiedMs = 1_700_000_000L
            )
        )

        val matched = LocalBookMatcher.matchCatalogBooks(catalog, local, emptyMap())
        assertTrue("b1" in matched)
        assertFalse("b2" in matched)
        assertEquals("content://tree/doc/red_rising", matched["b1"]?.localLocation)
    }

    @Test
    fun matchesSanitizedFileNameWhenWebDavNameHasColon() {
        val catalog = listOf(
            book("b1", "Project Hail Mary: Unabridged.m4b", 400_000_000L)
        )
        val local = listOf(
            LocalAudioFileCandidate(
                fileName = "Project Hail Mary Unabridged.m4b",
                localLocation = "C:\\Users\\Test\\Music\\Audiobook Streamer\\Project Hail Mary Unabridged.m4b",
                sizeBytes = 400_000_000L,
                lastModifiedMs = 1_700_000_000L
            )
        )

        val matched = LocalBookMatcher.matchCatalogBooks(catalog, local, emptyMap())
        assertTrue("b1" in matched)
    }

    @Test
    fun rejectsIncompleteHalfCopiedFileAndPartFiles() {
        val catalog = listOf(
            book("b1", "BigBook.m4b", 500_000_000L)
        )
        val local = listOf(
            LocalAudioFileCandidate("BigBook.m4b", "/local/BigBook.m4b", 120_000_000L),
            LocalAudioFileCandidate("BigBook.m4b.part", "/local/BigBook.m4b.part", 500_000_000L)
        )

        val matched = LocalBookMatcher.matchCatalogBooks(catalog, local, emptyMap())
        assertTrue(matched.isEmpty())
    }

    @Test
    fun matchesWhenWebDavSizeIsUnknown() {
        val catalog = listOf(
            book("b1", "UnknownSize.mp3", null)
        )
        val local = listOf(
            LocalAudioFileCandidate("UnknownSize.mp3", "/local/UnknownSize.mp3", 45_000_000L, 12345L)
        )

        val matched = LocalBookMatcher.matchCatalogBooks(catalog, local, emptyMap())
        assertTrue("b1" in matched)
        assertEquals(45_000_000L, matched["b1"]?.sizeBytes)
    }
}
