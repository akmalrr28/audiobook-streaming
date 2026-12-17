package com.example.audiobookstreamer.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class BookTitleFormatterTest {

    @Test
    fun stripsTrailingM4bExtensionCaseInsensitively() {
        assertEquals("Demon in White", BookTitleFormatter.format("Demon in White.m4b"))
        assertEquals("Howling Dark", BookTitleFormatter.format("Howling Dark.M4B"))
        assertEquals("Assassin's Apprentice", BookTitleFormatter.format("  Assassin's Apprentice.m4b  "))
    }

    @Test
    fun preservesTitlesWithoutM4bOrEdgeCases() {
        assertEquals("Project Hail Mary", BookTitleFormatter.format("Project Hail Mary"))
        assertEquals(".m4b", BookTitleFormatter.format(".m4b"))
        assertEquals("", BookTitleFormatter.format("   "))
    }
}
