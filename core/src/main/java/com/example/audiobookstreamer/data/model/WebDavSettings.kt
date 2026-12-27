package com.example.audiobookstreamer.data.model

import com.example.audiobookstreamer.player.CacheConfig
import com.example.audiobookstreamer.player.PlaybackRewindConfig
import com.example.audiobookstreamer.ui.theme.AppTheme

/**
 * WebDAV connection configuration (supporting multiple joint accounts), cache limit,
 * playback rewind/skip intervals, appearance theme, and cross-device progress sync toggle.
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
    val progressSyncEnabled: Boolean = true,
    val accounts: List<WebDavAccount> = emptyList()
) {
    /**
     * Effective configured accounts: returns explicit [accounts] if present, or synthesizes a
     * primary account from legacy single-account [baseUrl]/[username]/[password] fields.
     */
    val effectiveAccounts: List<WebDavAccount>
        get() = when {
            accounts.isNotEmpty() -> accounts
            baseUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank() -> listOf(
                WebDavAccount(
                    id = WebDavAccount.PRIMARY_ID,
                    name = WebDavAccount.defaultLabelFor(baseUrl, 0),
                    baseUrl = baseUrl,
                    username = username,
                    password = password,
                    enabled = true,
                    isPrimary = true
                )
            )
            else -> emptyList()
        }

    val enabledAccounts: List<WebDavAccount>
        get() = effectiveAccounts.filter { it.enabled && it.hasCredentials }

    val primaryAccount: WebDavAccount?
        get() = effectiveAccounts.firstOrNull { it.isPrimary && it.hasCredentials }
            ?: enabledAccounts.firstOrNull()
            ?: effectiveAccounts.firstOrNull { it.hasCredentials }

    val hasCredentials: Boolean
        get() = enabledAccounts.isNotEmpty()

    fun findAccount(accountId: String?): WebDavAccount? {
        if (accountId.isNullOrBlank()) return primaryAccount
        return effectiveAccounts.firstOrNull { it.id == accountId }
    }

    fun resolveAccountForBook(bookId: String, explicitAccountId: String? = null): WebDavAccount? {
        val targetId = explicitAccountId?.takeIf { it.isNotBlank() }
            ?: BookIdentity.extractAccountId(bookId)
        return findAccount(targetId) ?: primaryAccount
    }

    override fun toString(): String {
        val redactedPassword = if (password.isEmpty()) "<empty>" else "<redacted>"
        return "WebDavSettings(baseUrl='$baseUrl', username='$username', password=$redactedPassword, " +
            "accounts=${effectiveAccounts.size}, lastFilePath='$lastFilePath', " +
            "maxCacheSizeMb=$maxCacheSizeMb, wifiPreloadEnabled=$wifiPreloadEnabled, " +
            "pauseRewindSeconds=$pauseRewindSeconds, skipBackSeconds=$skipBackSeconds, " +
            "skipForwardSeconds=$skipForwardSeconds, appTheme=${appTheme.storageId}, " +
            "progressSyncEnabled=$progressSyncEnabled)"
    }

    companion object {
        const val DEFAULT_KOOFR_WEBDAV_URL = "https://app.koofr.net/dav/Koofr/"
    }
}
