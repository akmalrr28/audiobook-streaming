package com.example.audiobookstreamer.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.audiobookstreamer.data.model.BookIdentity
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavItem

/**
 * Locally cached flat catalog of audiobooks discovered across all enabled WebDAV accounts.
 * Allows instant library rendering on launch while background sync refreshes from the cloud.
 */
@Entity(tableName = "library_books")
data class LibraryBookEntity(
    @PrimaryKey
    @ColumnInfo(name = "book_id")
    val bookId: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "relative_path")
    val relativePath: String,
    @ColumnInfo(name = "size_bytes")
    val sizeBytes: Long?,
    @ColumnInfo(name = "synced_at_ms")
    val syncedAtMs: Long,
    @ColumnInfo(name = "account_id", defaultValue = "'primary'")
    val accountId: String = WebDavAccount.PRIMARY_ID
) {
    fun toWebDavItem(): WebDavItem = WebDavItem(
        name = name,
        url = BookIdentity.extractRemoteUrl(bookId),
        relativePath = relativePath,
        isDirectory = false,
        sizeBytes = sizeBytes,
        accountId = accountId,
        bookId = bookId
    )
}
