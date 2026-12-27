package com.example.audiobookstreamer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface BookCollectionDao {

    @Query("SELECT * FROM book_collections ORDER BY name COLLATE NOCASE ASC, created_at_ms ASC")
    fun observeCollections(): Flow<List<BookCollectionEntity>>

    @Query("SELECT * FROM collection_books ORDER BY added_at_ms ASC")
    fun observeAllMemberships(): Flow<List<CollectionBookEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCollection(collection: BookCollectionEntity): Long

    @Query("UPDATE book_collections SET name = :newName WHERE collection_id = :collectionId")
    suspend fun renameCollection(collectionId: Long, newName: String)

    @Query("DELETE FROM book_collections WHERE collection_id = :collectionId")
    suspend fun deleteCollection(collectionId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMemberships(memberships: List<CollectionBookEntity>)

    @Query("DELETE FROM collection_books WHERE collection_id = :collectionId AND book_id = :bookId")
    suspend fun deleteMembership(collectionId: Long, bookId: String)

    @Query("DELETE FROM collection_books WHERE collection_id = :collectionId")
    suspend fun clearMembershipsForCollection(collectionId: Long)

    @Transaction
    suspend fun replaceMemberships(collectionId: Long, memberships: List<CollectionBookEntity>) {
        clearMembershipsForCollection(collectionId)
        if (memberships.isNotEmpty()) {
            insertMemberships(memberships)
        }
    }
}
