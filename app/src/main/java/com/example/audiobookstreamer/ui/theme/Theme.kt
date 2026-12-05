package com.example.audiobookstreamer.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// Warm nocturnal slate & amber audiobook palette designed for comfortable low-glare reading/listening.
private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFE8B165),
    onPrimary = Color(0xFF2D1B00),
    primaryContainer = Color(0xFF563A12),
    onPrimaryContainer = Color(0xFFFFDFB4),
    secondary = Color(0xFFD5C4B2),
    onSecondary = Color(0xFF392E22),
    secondaryContainer = Color(0xFF3A322A),
    onSecondaryContainer = Color(0xFFF1E3D4),
    tertiary = Color(0xFFAECBA4),
    onTertiary = Color(0xFF1A3416),
    tertiaryContainer = Color(0xFF304B2A),
    onTertiaryContainer = Color(0xFFCAE7BF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF141210),
    onBackground = Color(0xFFEFE9E1),
    surface = Color(0xFF141210),
    onSurface = Color(0xFFEFE9E1),
    surfaceVariant = Color(0xFF2B2621),
    onSurfaceVariant = Color(0xFFC4B9AC),
    surfaceContainerLowest = Color(0xFF0F0D0B),
    surfaceContainerLow = Color(0xFF1B1815),
    surfaceContainer = Color(0xFF211E1A),
    surfaceContainerHigh = Color(0xFF2A2621),
    surfaceContainerHighest = Color(0xFF34302A),
    outline = Color(0xFF8F8377),
    outlineVariant = Color(0xFF474038)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF855214),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDFB4),
    onPrimaryContainer = Color(0xFF2E1A00),
    secondary = Color(0xFF6B5B4A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEFE1D2),
    onSecondaryContainer = Color(0xFF251A0E),
    tertiary = Color(0xFF43643B),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC7E9BC),
    onTertiaryContainer = Color(0xFF042103),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFAF7F2),
    onBackground = Color(0xFF1F1B16),
    surface = Color(0xFFFAF7F2),
    onSurface = Color(0xFF1F1B16),
    surfaceVariant = Color(0xFFEDE5DA),
    onSurfaceVariant = Color(0xFF564D43),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5F0E8),
    surfaceContainer = Color(0xFFEFE9DF),
    surfaceContainerHigh = Color(0xFFE8E0D4),
    surfaceContainerHighest = Color(0xFFE1D8CA),
    outline = Color(0xFF82766A),
    outlineVariant = Color(0xFFD5CBBF)
)

/** Preview swatch colors (background, accent) for displaying each [AppTheme] in Settings. */
fun AppTheme.swatchColors(): Pair<Color, Color> = when (this) {
    AppTheme.MIDNIGHT_AMBER -> Color(0xFF141210) to Color(0xFFE8B165)
    AppTheme.WARM_PAPER -> Color(0xFFFAF7F2) to Color(0xFF855214)
    AppTheme.SYSTEM -> Color(0xFF2B2621) to Color(0xFFFAF7F2)
}

/** Exposes the active theme polarity for typography optical compensation helpers. */
val LocalIsDarkTheme = staticCompositionLocalOf { false }

/** Material 3 theme wrapper supporting extensible named themes and editorial bookish typography. */
@Composable
fun AudiobookStreamerTheme(
    appTheme: AppTheme = AppTheme.DEFAULT,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val resolvedTheme = when (appTheme) {
        AppTheme.SYSTEM -> if (systemDark) AppTheme.MIDNIGHT_AMBER else AppTheme.WARM_PAPER
        else -> appTheme
    }
    val isDark = when (resolvedTheme) {
        AppTheme.MIDNIGHT_AMBER -> true
        AppTheme.WARM_PAPER -> false
        AppTheme.SYSTEM -> systemDark
    }
    val colorScheme: ColorScheme = when (resolvedTheme) {
        AppTheme.MIDNIGHT_AMBER -> DarkColorScheme
        AppTheme.WARM_PAPER -> LightColorScheme
        AppTheme.SYSTEM -> if (systemDark) DarkColorScheme else LightColorScheme
    }
    val typography = remember(isDark) { audiobookTypography(isDark) }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !isDark
            insetsController.isAppearanceLightNavigationBars = !isDark
        }
    }

    CompositionLocalProvider(LocalIsDarkTheme provides isDark) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content
        )
    }
}
