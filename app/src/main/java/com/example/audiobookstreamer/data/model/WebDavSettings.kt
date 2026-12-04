package com.example.audiobookstreamer.data.model

import com.example.audiobookstreamer.player.CacheConfig

/**
 * WebDAV connection configuration, cache limit, and last manually entered book path.
 */
data class WebDavSettings(
    val baseUrl: String = DEFAULT_KOOFR_WEBDAV_URL,
    val username: String = "",
    val password: String = "",
    val lastFilePath: String = "",
    val maxCacheSizeMb: Int = CacheConfig.DEFAULT_CACHE_MB,
    val wifiPreloadEnabled: Boolean = true
) {
    val hasCredentials: Boolean
        get() = baseUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()

    override fun toString(): String {
        val redactedPassword = if (password.isEmpty()) "<empty>" else "<redacted>"
        return "WebDavSettings(baseUrl='$baseUrl', username='$username', password=$redactedPassword, " +
            "lastFilePath='$lastFilePath', maxCacheSizeMb=$maxCacheSizeMb, wifiPreloadEnabled=$wifiPreloadEnabled)"
    }

    companion object {
        const val DEFAULT_KOOFR_WEBDAV_URL = "https://app.koofr.net/dav/Koofr/"
    }
}
