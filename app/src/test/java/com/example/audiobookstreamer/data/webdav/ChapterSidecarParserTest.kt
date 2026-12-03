package com.example.audiobookstreamer.data.webdav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterSidecarParserTest {

    @Test
    fun parsesValidSidecarJsonAndSortsByStartMs() {
        val json = """
            {
              "title": "Judul Buku",
              "duration_ms": 36000000,
              "chapters": [
                { "index": 1, "title": "Chapter 1", "start_ms": 45000, "end_ms": 1850000 },
                { "index": 0, "title": "Opening Credits", "start_ms": 0, "end_ms": 45000 }
              ]
            }
        """.trimIndent()

        val result = ChapterSidecarParser.parse(json)

        assertTrue(result.isSuccess)
        val parsed = result.getOrThrow()
        assertEquals("Judul Buku", parsed.title)
        assertEquals(36000000L, parsed.durationMs)
        assertEquals(2, parsed.chapters.size)
        assertEquals("Opening Credits", parsed.chapters[0].title)
        assertEquals(0L, parsed.chapters[0].startMs)
        assertEquals("Chapter 1", parsed.chapters[1].title)
        assertEquals(45000L, parsed.chapters[1].startMs)
    }

    @Test
    fun failsGracefullyOnMalformedOrEmptyJson() {
        assertTrue(ChapterSidecarParser.parse("").isFailure)
        assertTrue(ChapterSidecarParser.parse("{not-json").isFailure)
    }
}
