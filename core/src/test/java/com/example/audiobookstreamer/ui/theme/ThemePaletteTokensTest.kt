package com.example.audiobookstreamer.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ThemePaletteTokensTest {
    @Test
    fun `midnight amber and warm paper keep distinct editorial accents`() {
        assertEquals(0xFF141210L, ThemePaletteTokens.MidnightAmber.background)
        assertEquals(0xFFE8B165L, ThemePaletteTokens.MidnightAmber.primary)
        assertEquals(0xFFFAF7F2L, ThemePaletteTokens.WarmPaper.background)
        assertEquals(0xFF855214L, ThemePaletteTokens.WarmPaper.primary)
        assertNotEquals(ThemePaletteTokens.MidnightAmber.background, ThemePaletteTokens.WarmPaper.background)
    }

    @Test
    fun `swatchArgb maps all named themes`() {
        assertEquals(0xFF141210L to 0xFFE8B165L, ThemePaletteTokens.swatchArgb(AppTheme.MIDNIGHT_AMBER))
        assertEquals(0xFFFAF7F2L to 0xFF855214L, ThemePaletteTokens.swatchArgb(AppTheme.WARM_PAPER))
        assertEquals(0xFF2B2621L to 0xFFFAF7F2L, ThemePaletteTokens.swatchArgb(AppTheme.SYSTEM))
    }
}
