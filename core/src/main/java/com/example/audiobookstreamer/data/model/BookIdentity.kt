package com.example.audiobookstreamer.data.model

import com.example.audiobookstreamer.data.sync.ProgressSyncSnapshot

/**
 * Single source of truth for mapping `(accountId, remoteUrl)` <-> persistent `bookId` and
 * cross-device progress sync keys.
 *
 * Backward compatibility guarantee:
 * - Books belonging to [WebDavAccount.PRIMARY_ID] (`"primary"`) retain `bookId == remoteUrl` and
 *   `syncKey == normalizedRelativePath` so existing Room/SQLite progress, chapters, collections,
 *   cover thumbnails, MP4 header caches, audio disk caches, and v1 `progress-sync.json` entries
 *   remain 100% intact across upgrades.
 * - Books belonging to secondary accounts use `"acc://<accountId>|<remoteUrl>"` and
 *   `"<accountId>::<normalizedRelativePath>"` so multiple accounts sharing the exact same WebDAV
 *   URL (such as two Koofr accounts on `https://app.koofr.net/dav/Koofr/`) never collide.
 */
object BookIdentity {

    private const val SCOPED_PREFIX = "acc://"
    private const val SCOPED_SEP = "|"
    private const val SYNC_KEY_SEP = "::"

    fun buildBookId(accountId: String, remoteUrl: String): String {
        val cleanAccount = accountId.trim().ifEmpty { WebDavAccount.PRIMARY_ID }
        val cleanUrl = extractRemoteUrl(remoteUrl)
        return if (cleanAccount == WebDavAccount.PRIMARY_ID) {
            cleanUrl
        } else {
            "$SCOPED_PREFIX$cleanAccount$SCOPED_SEP$cleanUrl"
        }
    }

    fun extractAccountId(bookId: String): String {
        if (!bookId.startsWith(SCOPED_PREFIX)) return WebDavAccount.PRIMARY_ID
        val rest = bookId.substring(SCOPED_PREFIX.length)
        val sep = rest.indexOf(SCOPED_SEP)
        if (sep <= 0) return WebDavAccount.PRIMARY_ID
        return rest.substring(0, sep).ifBlank { WebDavAccount.PRIMARY_ID }
    }

    fun extractRemoteUrl(bookId: String): String {
        if (!bookId.startsWith(SCOPED_PREFIX)) return bookId
        val rest = bookId.substring(SCOPED_PREFIX.length)
        val sep = rest.indexOf(SCOPED_SEP)
        if (sep < 0 || sep + 1 >= rest.length) return bookId
        return rest.substring(sep + 1)
    }

    fun buildSyncKey(accountId: String, relativePath: String): String {
        val normRel = ProgressSyncSnapshot.normalizeRelativePath(relativePath)
        if (normRel.isEmpty()) return ""
        val cleanAccount = accountId.trim().ifEmpty { WebDavAccount.PRIMARY_ID }
        return if (cleanAccount == WebDavAccount.PRIMARY_ID) {
            normRel
        } else {
            "$cleanAccount$SYNC_KEY_SEP$normRel"
        }
    }

    fun parseSyncKey(syncKey: String): Pair<String, String> {
        val sep = syncKey.indexOf(SYNC_KEY_SEP)
        return if (sep > 0) {
            val accId = syncKey.substring(0, sep).trim().ifEmpty { WebDavAccount.PRIMARY_ID }
            val rel = ProgressSyncSnapshot.normalizeRelativePath(syncKey.substring(sep + SYNC_KEY_SEP.length))
            accId to rel
        } else {
            WebDavAccount.PRIMARY_ID to ProgressSyncSnapshot.normalizeRelativePath(syncKey)
        }
    }
}
