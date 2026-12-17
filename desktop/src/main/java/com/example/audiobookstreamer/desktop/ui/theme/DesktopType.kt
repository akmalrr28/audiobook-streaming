package com.example.audiobookstreamer.desktop.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.sp

val DesktopEditorialSerifFontFamily = FontFamily(
    Font(resource = "fonts/newsreader_medium.ttf", weight = FontWeight.Medium),
    Font(resource = "fonts/newsreader_semibold.ttf", weight = FontWeight.SemiBold)
)

val DesktopUiSansFontFamily = FontFamily(
    Font(resource = "fonts/plus_jakarta_sans_regular.ttf", weight = FontWeight.Normal),
    Font(resource = "fonts/plus_jakarta_sans_medium.ttf", weight = FontWeight.Medium),
    Font(resource = "fonts/plus_jakarta_sans_semibold.ttf", weight = FontWeight.SemiBold)
)

fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

fun desktopEditorialBookTitleStyle(darkTheme: Boolean): TextStyle = TextStyle(
    fontFamily = DesktopEditorialSerifFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 21.sp,
    lineHeight = 27.sp,
    letterSpacing = if (darkTheme) (-0.1).sp else (-0.2).sp
)

fun desktopAudiobookTypography(darkTheme: Boolean): Typography {
    val bodyTrackingBoost = if (darkTheme) 0.1f else 0f
    return Typography(
        displaySmall = TextStyle(
            fontFamily = DesktopEditorialSerifFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 32.sp,
            lineHeight = 38.sp,
            letterSpacing = (-0.3).sp
        ),
        headlineMedium = TextStyle(
            fontFamily = DesktopEditorialSerifFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 28.sp,
            lineHeight = 34.sp,
            letterSpacing = (-0.25).sp
        ),
        headlineSmall = TextStyle(
            fontFamily = DesktopEditorialSerifFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 24.sp,
            lineHeight = 30.sp,
            letterSpacing = if (darkTheme) (-0.15).sp else (-0.25).sp
        ),
        titleLarge = TextStyle(
            fontFamily = DesktopEditorialSerifFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 22.sp,
            lineHeight = 28.sp,
            letterSpacing = if (darkTheme) (-0.15).sp else (-0.25).sp
        ),
        titleMedium = TextStyle(
            fontFamily = DesktopUiSansFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.5.sp,
            lineHeight = 22.sp,
            letterSpacing = (0f + bodyTrackingBoost).sp
        ),
        titleSmall = TextStyle(
            fontFamily = DesktopUiSansFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = (0.05f + bodyTrackingBoost).sp
        ),
        bodyLarge = TextStyle(
            fontFamily = DesktopUiSansFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 15.sp,
            lineHeight = 22.sp,
            letterSpacing = (0.05f + bodyTrackingBoost).sp
        ),
        bodyMedium = TextStyle(
            fontFamily = DesktopUiSansFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 13.5.sp,
            lineHeight = 20.sp,
            letterSpacing = (0.05f + bodyTrackingBoost).sp
        ),
        bodySmall = TextStyle(
            fontFamily = DesktopUiSansFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            letterSpacing = (0.1f + bodyTrackingBoost).sp
        ),
        labelLarge = TextStyle(
            fontFamily = DesktopUiSansFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.5.sp,
            lineHeight = 19.sp,
            letterSpacing = (0.1f + bodyTrackingBoost).sp
        ),
        labelMedium = TextStyle(
            fontFamily = DesktopUiSansFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = (0.25f + bodyTrackingBoost).sp
        ),
        labelSmall = TextStyle(
            fontFamily = DesktopUiSansFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = (0.25f + bodyTrackingBoost).sp
        )
    )
}
