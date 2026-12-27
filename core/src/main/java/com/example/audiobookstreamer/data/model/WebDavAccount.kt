package com.example.audiobookstreamer.data.model

import com.example.audiobookstreamer.data.webdav.WebDavUrlResolver
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Single WebDAV account entry (e.g., Koofr Primary, Koofr 2, Nextcloud, NAS) participating in the
 * unified audiobook library. Passwords are always encrypted locally via Keystore / DPAPI and
 * redacted in [toString].
 */
data class WebDavAccount(
    val id: String = PRIMARY_ID,
    val name: String = DEFAULT_PRIMARY_NAME,
    val baseUrl: String = WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL,
    val username: String = "",
    val password: String = "",
    val enabled: Boolean = true,
    val isPrimary: Boolean = false
) {
    val hasCredentials: Boolean
        get() = baseUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()

    val hostLabel: String
        get() = baseUrl.trim().toHttpUrlOrNull()?.host.orEmpty().ifBlank { baseUrl.trim() }

    fun toWebDavSettings(): WebDavSettings = WebDavSettings(
        baseUrl = baseUrl,
        username = username,
        password = password,
        accounts = listOf(this)
    )

    override fun toString(): String {
        val redacted = if (password.isEmpty()) "<empty>" else "<redacted>"
        return "WebDavAccount(id='$id', name='$name', baseUrl='$baseUrl', username='$username', " +
            "password=$redacted, enabled=$enabled, isPrimary=$isPrimary)"
    }

    companion object {
        const val PRIMARY_ID = "primary"
        const val DEFAULT_PRIMARY_NAME = "Primary Account"

        /**
         * Produces a stable, cross-device deterministic ID for secondary accounts so manually
         * adding the same WebDAV account on Android and Windows resolves identical book/sync IDs.
         */
        fun deterministicId(baseUrl: String, username: String): String {
            val normalizedUrl = (
                WebDavUrlResolver.normalizeDirectoryUrl(baseUrl)?.toString() ?: baseUrl.trim()
                ).lowercase()
            val normalizedUser = username.trim().lowercase()
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$normalizedUrl|$normalizedUser".toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }
            return "acct_${hex.take(12)}"
        }

        fun normalizeIdentityKey(baseUrl: String, username: String): String {
            val normalizedUrl = (
                WebDavUrlResolver.normalizeDirectoryUrl(baseUrl)?.toString() ?: baseUrl.trim()
                ).lowercase()
            return "$normalizedUrl|${username.trim().lowercase()}"
        }

        fun defaultLabelFor(baseUrl: String, existingCount: Int): String {
            val host = baseUrl.trim().toHttpUrlOrNull()?.host.orEmpty().lowercase()
            val base = when {
                host.contains("koofr") -> "Koofr"
                host.contains("nextcloud") -> "Nextcloud"
                host.isNotBlank() -> host
                else -> "WebDAV"
            }
            return if (existingCount <= 0) base else "$base ${existingCount + 1}"
        }
    }
}

/**
 * Shared JSON codec for encrypted multi-account persistence across Android DataStore and Desktop settings.json.
 */
object WebDavAccountCodec {
    private const val KEY_ID = "id"
    private const val KEY_NAME = "name"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_USERNAME = "username"
    private const val KEY_PASSWORD_ENC = "password_encrypted"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_IS_PRIMARY = "is_primary"

    fun encodeToJsonArray(
        accounts: List<WebDavAccount>,
        encryptPassword: (String) -> String
    ): JSONArray {
        val arr = JSONArray()
        for (acc in accounts) {
            val encPass = if (acc.password.isEmpty()) "" else encryptPassword(acc.password)
            arr.put(
                JSONObject().apply {
                    put(KEY_ID, acc.id)
                    put(KEY_NAME, acc.name)
                    put(KEY_BASE_URL, acc.baseUrl)
                    put(KEY_USERNAME, acc.username)
                    put(KEY_PASSWORD_ENC, encPass)
                    put(KEY_ENABLED, acc.enabled)
                    put(KEY_IS_PRIMARY, acc.isPrimary)
                }
            )
        }
        return arr
    }

    fun encodeToJsonString(
        accounts: List<WebDavAccount>,
        encryptPassword: (String) -> String
    ): String = encodeToJsonArray(accounts, encryptPassword).toString()

    fun decodeFromJsonArray(
        arr: JSONArray?,
        decryptPassword: (String) -> String
    ): List<WebDavAccount> {
        if (arr == null || arr.length() == 0) return emptyList()
        val result = ArrayList<WebDavAccount>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val baseUrl = obj.optString(KEY_BASE_URL, WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL)
            val username = obj.optString(KEY_USERNAME, "")
            val encPass = obj.optString(KEY_PASSWORD_ENC, "")
            val password = if (encPass.isNotEmpty()) decryptPassword(encPass) else ""
            val id = obj.optString(KEY_ID, "").ifBlank {
                if (i == 0) WebDavAccount.PRIMARY_ID else WebDavAccount.deterministicId(baseUrl, username)
            }
            val name = obj.optString(KEY_NAME, "").ifBlank {
                WebDavAccount.defaultLabelFor(baseUrl, i)
            }
            result.add(
                WebDavAccount(
                    id = id,
                    name = name,
                    baseUrl = baseUrl,
                    username = username,
                    password = password,
                    enabled = obj.optBoolean(KEY_ENABLED, true),
                    isPrimary = obj.optBoolean(KEY_IS_PRIMARY, i == 0)
                )
            )
        }
        return normalizeAccountList(result)
    }

    fun decodeFromJsonString(
        raw: String?,
        decryptPassword: (String) -> String
    ): List<WebDavAccount> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            decodeFromJsonArray(JSONArray(raw), decryptPassword)
        }.getOrDefault(emptyList())
    }

    /**
     * Ensures unique account IDs and guarantees exactly one account is marked primary when non-empty.
     */
    fun normalizeAccountList(accounts: List<WebDavAccount>): List<WebDavAccount> {
        if (accounts.isEmpty()) return emptyList()
        val deduped = LinkedHashMap<String, WebDavAccount>()
        for (acc in accounts) {
            val cleanId = acc.id.trim().ifEmpty {
                if (deduped.isEmpty()) WebDavAccount.PRIMARY_ID
                else WebDavAccount.deterministicId(acc.baseUrl, acc.username)
            }
            deduped[cleanId] = acc.copy(
                id = cleanId,
                name = acc.name.trim().ifEmpty { WebDavAccount.defaultLabelFor(acc.baseUrl, deduped.size) },
                baseUrl = acc.baseUrl.trim().ifEmpty { WebDavSettings.DEFAULT_KOOFR_WEBDAV_URL },
                username = acc.username.trim()
            )
        }
        val list = deduped.values.toMutableList()
        val primaryIdx = list.indexOfFirst { it.isPrimary }.takeIf { it >= 0 } ?: 0
        return list.mapIndexed { idx, acc ->
            acc.copy(isPrimary = idx == primaryIdx)
        }
    }
}
