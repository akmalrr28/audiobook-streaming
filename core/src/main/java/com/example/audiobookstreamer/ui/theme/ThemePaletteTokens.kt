package com.example.audiobookstreamer.ui.theme

/**
 * Single source of truth for Audiobook Streamer's color palettes (ARGB hex values),
 * shared across Android (`:app`) and Windows Desktop (`:desktop`).
 */
data class ThemeColorTokens(
    val primary: Long,
    val onPrimary: Long,
    val primaryContainer: Long,
    val onPrimaryContainer: Long,
    val secondary: Long,
    val onSecondary: Long,
    val secondaryContainer: Long,
    val onSecondaryContainer: Long,
    val tertiary: Long,
    val onTertiary: Long,
    val tertiaryContainer: Long,
    val onTertiaryContainer: Long,
    val error: Long,
    val onError: Long,
    val errorContainer: Long,
    val onErrorContainer: Long,
    val background: Long,
    val onBackground: Long,
    val surface: Long,
    val onSurface: Long,
    val surfaceVariant: Long,
    val onSurfaceVariant: Long,
    val surfaceContainerLowest: Long,
    val surfaceContainerLow: Long,
    val surfaceContainer: Long,
    val surfaceContainerHigh: Long,
    val surfaceContainerHighest: Long,
    val outline: Long,
    val outlineVariant: Long
)

object ThemePaletteTokens {
    /** Warm nocturnal slate & amber audiobook palette designed for comfortable low-glare listening. */
    val MidnightAmber = ThemeColorTokens(
        primary = 0xFFE8B165L,
        onPrimary = 0xFF2D1B00L,
        primaryContainer = 0xFF563A12L,
        onPrimaryContainer = 0xFFFFDFB4L,
        secondary = 0xFFD5C4B2L,
        onSecondary = 0xFF392E22L,
        secondaryContainer = 0xFF3A322AL,
        onSecondaryContainer = 0xFFF1E3D4L,
        tertiary = 0xFFAECBA4L,
        onTertiary = 0xFF1A3416L,
        tertiaryContainer = 0xFF304B2AL,
        onTertiaryContainer = 0xFFCAE7BFL,
        error = 0xFFFFB4ABL,
        onError = 0xFF690005L,
        errorContainer = 0xFF8C1D18L,
        onErrorContainer = 0xFFFFDAD6L,
        background = 0xFF141210L,
        onBackground = 0xFFEFE9E1L,
        surface = 0xFF141210L,
        onSurface = 0xFFEFE9E1L,
        surfaceVariant = 0xFF2B2621L,
        onSurfaceVariant = 0xFFC4B9ACL,
        surfaceContainerLowest = 0xFF0F0D0BL,
        surfaceContainerLow = 0xFF1B1815L,
        surfaceContainer = 0xFF211E1AL,
        surfaceContainerHigh = 0xFF2A2621L,
        surfaceContainerHighest = 0xFF34302AL,
        outline = 0xFF8F8377L,
        outlineVariant = 0xFF474038L
    )

    /** Soft editorial cream paper & bronze ink light palette. */
    val WarmPaper = ThemeColorTokens(
        primary = 0xFF855214L,
        onPrimary = 0xFFFFFFFFL,
        primaryContainer = 0xFFFFDFB4L,
        onPrimaryContainer = 0xFF2E1A00L,
        secondary = 0xFF6B5B4AL,
        onSecondary = 0xFFFFFFFFL,
        secondaryContainer = 0xFFEFE1D2L,
        onSecondaryContainer = 0xFF251A0EL,
        tertiary = 0xFF43643BL,
        onTertiary = 0xFFFFFFFFL,
        tertiaryContainer = 0xFFC7E9BCL,
        onTertiaryContainer = 0xFF042103L,
        error = 0xFFBA1A1AL,
        onError = 0xFFFFFFFFL,
        errorContainer = 0xFFFFDAD6L,
        onErrorContainer = 0xFF410002L,
        background = 0xFFFAF7F2L,
        onBackground = 0xFF1F1B16L,
        surface = 0xFFFAF7F2L,
        onSurface = 0xFF1F1B16L,
        surfaceVariant = 0xFFEDE5DAL,
        onSurfaceVariant = 0xFF564D43L,
        surfaceContainerLowest = 0xFFFFFFFFL,
        surfaceContainerLow = 0xFFF5F0E8L,
        surfaceContainer = 0xFFEFE9DFL,
        surfaceContainerHigh = 0xFFE8E0D4L,
        surfaceContainerHighest = 0xFFE1D8CAL,
        outline = 0xFF82766AL,
        outlineVariant = 0xFFD5CBBFL
    )

    /** Swatch preview (backgroundArgb, accentArgb) for each [AppTheme]. */
    fun swatchArgb(theme: AppTheme): Pair<Long, Long> = when (theme) {
        AppTheme.MIDNIGHT_AMBER -> MidnightAmber.background to MidnightAmber.primary
        AppTheme.WARM_PAPER -> WarmPaper.background to WarmPaper.primary
        AppTheme.SYSTEM -> MidnightAmber.surfaceVariant to WarmPaper.background
    }
}
