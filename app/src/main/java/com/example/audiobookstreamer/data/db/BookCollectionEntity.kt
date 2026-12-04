package com.example.audiobookstreamer.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * User-created virtual collection (local-only folder grouping .m4b books without modifying WebDAV).
 */
@Entity(tableName = "book_collections")
data class BookCollectionEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "collection_id")
    val collectionId: Long = 0L,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "created_at_ms")
    val createdAtMs: Long
)

/**
 * Join table assigning .m4b book IDs (WebDAV URLs) to user-created collections.
 */
@Entity(
    tableName = "collection_books",
    primaryKeys = ["collection_id", "book_id"],
    foreignKeys = [
        ForeignKey(
            entity = BookCollectionEntity::class,
            parentColumns = ["collection_id"],
            childColumns = ["collection_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["collection_id"]),
        Index(value = ["book_id"])
    ]
)
data class CollectionBookEntity(
    @ColumnInfo(name = "collection_id")
    val collectionId: Long,
    @ColumnInfo(name = "book_id")
    val bookId: String,
    @ColumnInfo(name = "added_at_ms")
    val addedAtMs: Long
)
