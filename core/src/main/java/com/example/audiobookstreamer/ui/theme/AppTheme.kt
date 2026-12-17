package com.example.audiobookstreamer.ui.theme

/**
 * Extensible catalog of named app themes.
 * Adding a new theme in the future only requires adding an entry here and its
 * corresponding [androidx.compose.material3.ColorScheme] in `Theme.kt`.
 */
enum class AppTheme(
    val storageId: String,
    val displayName: String,
    val subtitle: String
) {
    SYSTEM(
        storageId = "system",
        displayName = "System",
        subtitle = "Follows your device"
    ),
    MIDNIGHT_AMBER(
        storageId = "midnight_amber",
        displayName = "Midnight Amber",
        subtitle = "Deep slate & warm amber"
    ),
    WARM_PAPER(
        storageId = "warm_paper",
        displayName = "Warm Paper",
        subtitle = "Soft cream & bronze ink"
    );

    companion object {
        val DEFAULT: AppTheme = SYSTEM

        fun fromStorageId(id: String?): AppTheme {
            return entries.firstOrNull { it.storageId == id } ?: DEFAULT
        }
    }
}
