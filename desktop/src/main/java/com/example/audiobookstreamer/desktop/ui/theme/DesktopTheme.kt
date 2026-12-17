package com.example.audiobookstreamer.desktop.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.example.audiobookstreamer.ui.theme.AppTheme
import com.example.audiobookstreamer.ui.theme.ThemeColorTokens
import com.example.audiobookstreamer.ui.theme.ThemePaletteTokens

private fun ThemeColorTokens.toDarkColorScheme(): ColorScheme = darkColorScheme(
    primary = Color(primary),
    onPrimary = Color(onPrimary),
    primaryContainer = Color(primaryContainer),
    onPrimaryContainer = Color(onPrimaryContainer),
    secondary = Color(secondary),
    onSecondary = Color(onSecondary),
    secondaryContainer = Color(secondaryContainer),
    onSecondaryContainer = Color(onSecondaryContainer),
    tertiary = Color(tertiary),
    onTertiary = Color(onTertiary),
    tertiaryContainer = Color(tertiaryContainer),
    onTertiaryContainer = Color(onTertiaryContainer),
    error = Color(error),
    onError = Color(onError),
    errorContainer = Color(errorContainer),
    onErrorContainer = Color(onErrorContainer),
    background = Color(background),
    onBackground = Color(onBackground),
    surface = Color(surface),
    onSurface = Color(onSurface),
    surfaceVariant = Color(surfaceVariant),
    onSurfaceVariant = Color(onSurfaceVariant),
    surfaceContainerLowest = Color(surfaceContainerLowest),
    surfaceContainerLow = Color(surfaceContainerLow),
    surfaceContainer = Color(surfaceContainer),
    surfaceContainerHigh = Color(surfaceContainerHigh),
    surfaceContainerHighest = Color(surfaceContainerHighest),
    outline = Color(outline),
    outlineVariant = Color(outlineVariant)
)

private fun ThemeColorTokens.toLightColorScheme(): ColorScheme = lightColorScheme(
    primary = Color(primary),
    onPrimary = Color(onPrimary),
    primaryContainer = Color(primaryContainer),
    onPrimaryContainer = Color(onPrimaryContainer),
    secondary = Color(secondary),
    onSecondary = Color(onSecondary),
    secondaryContainer = Color(secondaryContainer),
    onSecondaryContainer = Color(onSecondaryContainer),
    tertiary = Color(tertiary),
    onTertiary = Color(onTertiary),
    tertiaryContainer = Color(tertiaryContainer),
    onTertiaryContainer = Color(onTertiaryContainer),
    error = Color(error),
    onError = Color(onError),
    errorContainer = Color(errorContainer),
    onErrorContainer = Color(onErrorContainer),
    background = Color(background),
    onBackground = Color(onBackground),
    surface = Color(surface),
    onSurface = Color(onSurface),
    surfaceVariant = Color(surfaceVariant),
    onSurfaceVariant = Color(onSurfaceVariant),
    surfaceContainerLowest = Color(surfaceContainerLowest),
    surfaceContainerLow = Color(surfaceContainerLow),
    surfaceContainer = Color(surfaceContainer),
    surfaceContainerHigh = Color(surfaceContainerHigh),
    surfaceContainerHighest = Color(surfaceContainerHighest),
    outline = Color(outline),
    outlineVariant = Color(outlineVariant)
)

private val DarkColorScheme = ThemePaletteTokens.MidnightAmber.toDarkColorScheme()
private val LightColorScheme = ThemePaletteTokens.WarmPaper.toLightColorScheme()

fun AppTheme.desktopSwatchColors(): Pair<Color, Color> {
    val (bg, accent) = ThemePaletteTokens.swatchArgb(this)
    return Color(bg) to Color(accent)
}

val LocalDesktopIsDarkTheme = staticCompositionLocalOf { true }

/**
 * Desktop Material 3 theme sharing the exact Midnight Amber & Warm Paper color tokens
 * and Newsreader + Plus Jakarta Sans editorial typography from Android.
 */
@Composable
fun DesktopAudiobookTheme(
    appTheme: AppTheme = AppTheme.DEFAULT,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val resolved = when (appTheme) {
        AppTheme.SYSTEM -> if (systemDark) AppTheme.MIDNIGHT_AMBER else AppTheme.WARM_PAPER
        else -> appTheme
    }
    val isDark = resolved == AppTheme.MIDNIGHT_AMBER
    val colorScheme = if (isDark) DarkColorScheme else LightColorScheme
    val typography = remember(isDark) { desktopAudiobookTypography(isDark) }

    CompositionLocalProvider(LocalDesktopIsDarkTheme provides isDark) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content
        )
    }
}
