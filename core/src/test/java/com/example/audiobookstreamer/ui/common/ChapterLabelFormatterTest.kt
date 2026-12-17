package com.example.audiobookstreamer.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChapterLabelFormatterTest {

    @Test
    fun deduplicatesExactGenericChapterTitle() {
        val result = ChapterLabelFormatter.format(
            chapterNumber = 4,
            totalChapters = 24,
            rawTitle = "Chapter 4"
        )
        assertEquals("Chapter 4 of 24", result.positionLabel)
        assertNull(result.distinctTitle)
    }

    @Test
    fun deduplicatesZeroPaddedAndAbbreviatedChapterTitle() {
        val padded = ChapterLabelFormatter.format(4, 24, "CHAPTER 04")
        assertNull(padded.distinctTitle)

        val abbrev = ChapterLabelFormatter.format(4, 24, "Ch. 4:")
        assertNull(abbrev.distinctTitle)

        val bareNumber = ChapterLabelFormatter.format(4, 24, "04")
        assertNull(bareNumber.distinctTitle)
    }

    @Test
    fun preservesDistinctChapterTitle() {
        val result = ChapterLabelFormatter.format(
            chapterNumber = 1,
            totalChapters = 30,
            rawTitle = "Prologue: The Shadow"
        )
        assertEquals("Chapter 1 of 30", result.positionLabel)
        assertEquals("Prologue: The Shadow", result.distinctTitle)
    }

    @Test
    fun stripsRedundantChapterNumberPrefixFromNamedChapter() {
        val result = ChapterLabelFormatter.format(
            chapterNumber = 12,
            totalChapters = 40,
            rawTitle = "Chapter 12: The Emperor"
        )
        assertEquals("Chapter 12 of 40", result.positionLabel)
        assertEquals("The Emperor", result.distinctTitle)
    }

    @Test
    fun preservesNonMatchingChapterNumberInTitle() {
        // e.g. Prologue is track 1 so track 2 is "Chapter 1"
        val result = ChapterLabelFormatter.format(
            chapterNumber = 2,
            totalChapters = 25,
            rawTitle = "Chapter 1"
        )
        assertEquals("Chapter 2 of 25", result.positionLabel)
        assertEquals("Chapter 1", result.distinctTitle)
    }

    @Test
    fun handlesBlankOrNullTitle() {
        assertNull(ChapterLabelFormatter.format(3, 10, "   ").distinctTitle)
        assertNull(ChapterLabelFormatter.format(3, 10, null).distinctTitle)
    }
}
