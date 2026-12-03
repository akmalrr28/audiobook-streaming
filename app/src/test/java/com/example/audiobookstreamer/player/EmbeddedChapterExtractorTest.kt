package com.example.audiobookstreamer.player

import androidx.media3.common.C
import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.Chapter
import com.example.audiobookstreamer.data.model.BookChapter
import com.example.audiobookstreamer.player.EmbeddedChapterExtractor.RawChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedChapterExtractorTest {

    @Test
    fun `normalizeChapters infers Nero chpl unset end times from next chapter and duration`() {
        val raw = listOf(
            RawChapter(startTimeMs = 0L, title = "Prologue"),
            RawChapter(startTimeMs = 60_000L, title = "Chapter 1"),
            RawChapter(startTimeMs = 180_000L, title = "Epilogue")
        )

        val result = EmbeddedChapterExtractor.normalizeChapters(
            rawChapters = raw,
            durationMs = 300_000L
        )

        assertEquals(
            listOf(
                BookChapter(index = 0, title = "Prologue", startMs = 0L, endMs = 60_000L),
                BookChapter(index = 1, title = "Chapter 1", startMs = 60_000L, endMs = 180_000L),
                BookChapter(index = 2, title = "Epilogue", startMs = 180_000L, endMs = 300_000L)
            ),
            result
        )
    }

    @Test
    fun `normalizeChapters preserves QuickTime explicit end times and sorts out-of-order entries`() {
        val raw = listOf(
            RawChapter(startTimeMs = 120_000L, endTimeMs = 240_000L, title = "  Part Two  "),
            RawChapter(startTimeMs = 0L, endTimeMs = 120_000L, title = "Part One")
        )

        val result = EmbeddedChapterExtractor.normalizeChapters(raw)

        assertEquals(
            listOf(
                BookChapter(index = 0, title = "Part One", startMs = 0L, endMs = 120_000L),
                BookChapter(index = 1, title = "Part Two", startMs = 120_000L, endMs = 240_000L)
            ),
            result
        )
    }

    @Test
    fun `normalizeChapters filters hidden or negative start entries and fills blank titles`() {
        val raw = listOf(
            RawChapter(startTimeMs = 0L, title = "   "),
            RawChapter(startTimeMs = 10_000L, title = "Hidden Chapter", isHidden = true),
            RawChapter(startTimeMs = -500L, title = "Negative Start"),
            RawChapter(startTimeMs = 30_000L, title = null)
        )

        val result = EmbeddedChapterExtractor.normalizeChapters(
            rawChapters = raw,
            durationMs = 90_000L
        )

        assertEquals(
            listOf(
                BookChapter(index = 0, title = "Chapter 1", startMs = 0L, endMs = 30_000L),
                BookChapter(index = 1, title = "Chapter 2", startMs = 30_000L, endMs = 90_000L)
            ),
            result
        )
    }

    @Test
    fun `extractFromMetadata filters hidden chapters and maps Media3 Chapter without Label`() {
        val hidden = Chapter.Builder()
            .setStartTimeMs(0L)
            .setEndTimeMs(10_000L)
            .setHidden(true)
            .build()
        val visible = Chapter.Builder()
            .setStartTimeMs(10_000L)
            .setEndTimeMs(C.TIME_UNSET)
            .setHidden(false)
            .build()

        val result = EmbeddedChapterExtractor.extractFromMetadata(
            metadata = Metadata(hidden, visible),
            durationMs = 50_000L
        )

        assertEquals(
            listOf(BookChapter(index = 0, title = "Chapter 1", startMs = 10_000L, endMs = 50_000L)),
            result
        )
        assertTrue(EmbeddedChapterExtractor.extractFromMetadata(Metadata()).isEmpty())
    }
}
