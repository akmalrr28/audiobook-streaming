package com.example.audiobookstreamer.data.model

/**
 * Represents a directory or audiobook entry returned by WebDAV PROPFIND.
 *
 * [url] is always the actual HTTP(S) WebDAV URL for network I/O, while [bookId] is the
 * account-scoped persistent identifier (equal to [url] for the primary account, and
 * `acc://<accountId>|<url>` for secondary accounts so multiple Koofr accounts never collide).
 */
data class WebDavItem(
    val name: String,
    val url: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long? = null,
    val accountId: String = WebDavAccount.PRIMARY_ID,
    val bookId: String = BookIdentity.buildBookId(accountId, url)
)
