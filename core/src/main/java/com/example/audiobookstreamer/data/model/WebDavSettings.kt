package com.example.audiobookstreamer.data.model

import com.example.audiobookstreamer.player.CacheConfig
import com.example.audiobookstreamer.player.PlaybackRewindConfig
import com.example.audiobookstreamer.ui.theme.AppTheme

/**
 * WebDAV connection configuration, cache limit, playback rewind/skip intervals,
 * appearance theme, and last manually entered book path.
 */
data class WebDavSettings(
    val baseUrl: String = DEFAULT_KOOFR_WEBDAV_URL,
    val username: String = "",
    val password: String = "",
    val lastFilePath: String = "",
    val maxCacheSizeMb: Int = CacheConfig.DEFAULT_CACHE_MB,
    val wifiPreloadEnabled: Boolean = true,
    val pauseRewindSeconds: Int = PlaybackRewindConfig.DEFAULT_PAUSE_REWIND_SEC,
    val skipBackSeconds: Int = PlaybackRewindConfig.DEFAULT_SKIP_BACK_SEC,
    val skipForwardSeconds: Int = PlaybackRewindConfig.DEFAULT_SKIP_FORWARD_SEC,
    val appTheme: AppTheme = AppTheme.DEFAULT,
    val progressSyncEnabled: Boolean = true
) {
    val hasCredentials: Boolean
        get() = baseUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()

    override fun toString(): String {
        val redactedPassword = if (password.isEmpty()) "<empty>" else "<redacted>"
        return "WebDavSettings(baseUrl='$baseUrl', username='$username', password=$redactedPassword, " +
            "lastFilePath='$lastFilePath', maxCacheSizeMb=$maxCacheSizeMb, wifiPreloadEnabled=$wifiPreloadEnabled, " +
            "pauseRewindSeconds=$pauseRewindSeconds, skipBackSeconds=$skipBackSeconds, " +
            "skipForwardSeconds=$skipForwardSeconds, appTheme=${appTheme.storageId}, " +
            "progressSyncEnabled=$progressSyncEnabled)"
    }

    companion object {
        const val DEFAULT_KOOFR_WEBDAV_URL = "https://app.koofr.net/dav/Koofr/"
    }
}
