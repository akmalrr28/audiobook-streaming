package com.example.audiobookstreamer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface LibraryBookDao {

    @Query("SELECT * FROM library_books ORDER BY name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<LibraryBookEntity>>

    @Query("SELECT * FROM library_books ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAll(): List<LibraryBookEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(books: List<LibraryBookEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(book: LibraryBookEntity)

    @Query("DELETE FROM library_books WHERE book_id = :bookId")
    suspend fun deleteByBookId(bookId: String)

    @Query("DELETE FROM library_books")
    suspend fun clearAll()

    @Transaction
    suspend fun replaceAll(books: List<LibraryBookEntity>) {
        clearAll()
        if (books.isNotEmpty()) {
            upsertAll(books)
        }
    }
}
