package com.example.audiobookstreamer.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.audiobookstreamer.data.model.WebDavItem

/**
 * Locally cached flat catalog of .m4b audiobooks discovered across the user's WebDAV folders.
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
    val syncedAtMs: Long
) {
    fun toWebDavItem(): WebDavItem = WebDavItem(
        name = name,
        url = bookId,
        relativePath = relativePath,
        isDirectory = false,
        sizeBytes = sizeBytes
    )
}
