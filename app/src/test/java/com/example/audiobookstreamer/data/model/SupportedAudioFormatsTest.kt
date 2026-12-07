package com.example.audiobookstreamer.data.model

import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.id3.ApicFrame
import androidx.media3.extractor.metadata.id3.ChapterFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import com.example.audiobookstreamer.player.EmbeddedChapterExtractor
import com.example.audiobookstreamer.ui.common.BookTitleFormatter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportedAudioFormatsTest {

    @Test
    fun detectsSupportedAudioAndMp4ContainersCaseInsensitively() {
        assertTrue(SupportedAudioFormats.isSupportedAudioFile("Book.m4b"))
        assertTrue(SupportedAudioFormats.isSupportedAudioFile("Book.M4A"))
        assertTrue(SupportedAudioFormats.isSupportedAudioFile("Book.mp4"))
        assertTrue(SupportedAudioFormats.isSupportedAudioFile("Normal People-Part01.mp3"))
        assertTrue(SupportedAudioFormats.isSupportedAudioFile("https://dav.example.com/Book.m4a?token=1"))

        assertFalse(SupportedAudioFormats.isSupportedAudioFile("cover.jpg"))
        assertFalse(SupportedAudioFormats.isSupportedAudioFile("Book.flac"))
        assertFalse(SupportedAudioFormats.isSupportedAudioFile("Book.opus"))

        assertTrue(SupportedAudioFormats.isMp4Container("https://dav.example.com/Book.m4b"))
        assertTrue(SupportedAudioFormats.isMp4Container("https://dav.example.com/Book.M4A"))
        assertTrue(SupportedAudioFormats.isMp4Container("https://dav.example.com/Book.mp4"))
        assertFalse(SupportedAudioFormats.isMp4Container("https://dav.example.com/Part01.mp3"))
    }

    @Test
    fun bookTitleFormatterStripsAllSupportedAudioExtensions() {
        assertEquals("Demon in White", BookTitleFormatter.format("Demon in White.m4b"))
        assertEquals("Project Hail Mary", BookTitleFormatter.format("Project Hail Mary.m4a"))
        assertEquals("Lecture 01", BookTitleFormatter.format("Lecture 01.MP4"))
        assertEquals("Normal People-Part01", BookTitleFormatter.format("Normal People-Part01.mp3"))
        assertEquals("Already Clean Title", BookTitleFormatter.format("Already Clean Title"))
    }

    @Test
    fun extractsId3ChapterFramesAndApicCoverArtwork() {
        val chap1 = ChapterFrame(
            "ch1",
            0,
            60_000,
            -1L,
            -1L,
            arrayOf(TextInformationFrame("TIT2", null, listOf("Part One")))
        )
        val chap2 = ChapterFrame(
            "ch2",
            60_000,
            180_000,
            -1L,
            -1L,
            arrayOf(TextInformationFrame("TIT2", null, listOf("Part Two")))
        )
        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val apic = ApicFrame("image/jpeg", "Cover", 3, jpegBytes)

        val metadata = Metadata(chap1, chap2, apic)
        val chapters = EmbeddedChapterExtractor.extractFromMetadata(metadata, durationMs = 180_000L)
        assertEquals(2, chapters.size)
        assertEquals("Part One", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals(60_000L, chapters[0].endMs)
        assertEquals("Part Two", chapters[1].title)
        assertEquals(60_000L, chapters[1].startMs)
        assertEquals(180_000L, chapters[1].endMs)

        val extractedCover = EmbeddedChapterExtractor.extractCoverBytesFromMetadata(metadata)
        assertArrayEquals(jpegBytes, extractedCover)
    }
}
