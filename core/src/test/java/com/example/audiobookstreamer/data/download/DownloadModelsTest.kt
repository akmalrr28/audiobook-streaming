package com.example.audiobookstreamer.data.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadModelsTest {

    @Test
    fun sanitizerRemovesIllegalCharactersAndPreservesExtension() {
        val clean = DownloadFileNameSanitizer.sanitizeFileName(
            rawName = "Red Rising: 06/Light*Bringer?.M4B",
            bookId = "acc::https://dav.example.com/book.m4b"
        )
        assertEquals("Red Rising 06 Light Bringer.m4b", clean)
        assertFalse(clean.contains(':'))
        assertFalse(clean.contains('/'))
        assertFalse(clean.contains('*'))
        assertFalse(clean.contains('?'))
    }

    @Test
    fun sanitizerHandlesBlankNameAndDisambiguatesCollisions() {
        val fallback = DownloadFileNameSanitizer.sanitizeFileName("   ", bookId = "book-1")
        assertTrue(fallback.startsWith("audiobook_"))
        assertTrue(fallback.endsWith(".m4b"))

        val disambiguated = DownloadFileNameSanitizer.disambiguateFileName("Dune.m4b", "account2::/Dune.m4b")
        assertTrue(disambiguated.startsWith("Dune_"))
        assertTrue(disambiguated.endsWith(".m4b"))
    }

    @Test
    fun progressFractionClampsSafely() {
        val zero = DownloadProgress("b1", "Book.m4b", downloadedBytes = 0L, totalBytes = 0L)
        assertEquals(0f, zero.progressFraction, 0.0001f)

        val half = DownloadProgress("b1", "Book.m4b", downloadedBytes = 500L, totalBytes = 1000L)
        assertEquals(0.5f, half.progressFraction, 0.0001f)

        val over = DownloadProgress("b1", "Book.m4b", downloadedBytes = 1500L, totalBytes = 1000L)
        assertEquals(1f, over.progressFraction, 0.0001f)
    }
}
