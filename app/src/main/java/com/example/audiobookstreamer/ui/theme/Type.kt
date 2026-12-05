package com.example.audiobookstreamer.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.audiobookstreamer.R

/**
 * Warm literary serif (Newsreader 24pt optical size) reserved for screen titles
 * and featured book titles (Now Playing, Resume hero card, empty-state hero).
 */
val EditorialSerifFontFamily = FontFamily(
    Font(R.font.newsreader_medium, FontWeight.Medium),
    Font(R.font.newsreader_semibold, FontWeight.SemiBold)
)

/**
 * Clean humanist sans-serif (Plus Jakarta Sans) with full OpenType tabular-figure (`tnum`)
 * support for library rows, chapters, controls, forms, and live numeric readouts.
 */
val UiSansFontFamily = FontFamily(
    Font(R.font.plus_jakarta_sans_regular, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans_medium, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans_semibold, FontWeight.SemiBold)
)

/** Applies OpenType tabular numerals (`tnum`) so live clocks and duration columns never jitter. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

/**
 * Editorial book title style for featured cards (e.g., Resume Hero Card) where a book
 * title deserves literary warmth smaller than `headlineSmall` (`26.sp`).
 */
fun editorialBookTitleStyle(darkTheme: Boolean): TextStyle = TextStyle(
    fontFamily = EditorialSerifFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 20.sp,
    lineHeight = 26.sp,
    letterSpacing = if (darkTheme) (-0.1).sp else (-0.2).sp
)

/**
 * Builds the Material 3 typography scale with subtle dark-mode optical compensation
 * (slightly wider tracking on light-on-dark surfaces to prevent glyph halation)
 * and a strict 12sp readability floor across every role.
 */
fun audiobookTypography(darkTheme: Boolean): Typography {
    val bodyTrackingBoost = if (darkTheme) 0.1f else 0f

    return Typography(
        displaySmall = TextStyle(
            fontFamily = EditorialSerifFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 32.sp,
            lineHeight = 38.sp,
            letterSpacing = (-0.3).sp
        ),
        headlineMedium = TextStyle(
            fontFamily = EditorialSerifFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 28.sp,
            lineHeight = 34.sp,
            letterSpacing = (-0.25).sp
        ),
        // Featured Now Playing book title
        headlineSmall = TextStyle(
            fontFamily = EditorialSerifFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 25.sp,
            lineHeight = 32.sp,
            letterSpacing = if (darkTheme) (-0.15).sp else (-0.25).sp
        ),
        // TopAppBar screen titles ("Library", "Now Playing", "Settings") & Dialog titles
        titleLarge = TextStyle(
            fontFamily = EditorialSerifFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 23.sp,
            lineHeight = 29.sp,
            letterSpacing = if (darkTheme) (-0.15).sp else (-0.25).sp
        ),
        // Consistent section headings (Settings, BottomSheets) and Library row book titles
        titleMedium = TextStyle(
            fontFamily = UiSansFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            letterSpacing = (0f + bodyTrackingBoost).sp
        ),
        // Compact titles such as Mini-Player book title
        titleSmall = TextStyle(
            fontFamily = UiSansFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.5.sp,
            lineHeight = 20.sp,
            letterSpacing = (0.05f + bodyTrackingBoost).sp
        ),
        // Chapter rows, collection rows, and primary form copy
        bodyLarge = TextStyle(
            fontFamily = UiSansFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 15.5.sp,
            lineHeight = 22.sp,
            letterSpacing = (0.05f + bodyTrackingBoost).sp
        ),
        // Standard body text, subtitles, and dialog messages
        bodyMedium = TextStyle(
            fontFamily = UiSansFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = (0.05f + bodyTrackingBoost).sp
        ),
        // Secondary metadata, timestamps, progress counters, and helper copy (12.5sp floor)
        bodySmall = TextStyle(
            fontFamily = UiSansFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            letterSpacing = (0.1f + bodyTrackingBoost).sp
        ),
        // Buttons, chips, and prominent pill actions
        labelLarge = TextStyle(
            fontFamily = UiSansFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = (0.1f + bodyTrackingBoost).sp
        ),
        // Bottom navigation labels and section eyebrows
        labelMedium = TextStyle(
            fontFamily = UiSansFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = (0.25f + bodyTrackingBoost).sp
        ),
        // Minimum readable floor (12sp) so no M3 component drops below readable size
        labelSmall = TextStyle(
            fontFamily = UiSansFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = (0.25f + bodyTrackingBoost).sp
        )
    )
}
