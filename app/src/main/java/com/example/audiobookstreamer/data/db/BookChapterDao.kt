package com.example.audiobookstreamer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

/**
 * Data access methods for caching extracted .m4b chapter lists permanently in Room.
 */
@Dao
interface BookChapterDao {
    @Query("SELECT * FROM book_chapters WHERE book_id = :bookId ORDER BY chapter_index ASC")
    suspend fun getByBookId(bookId: String): List<BookChapterEntity>

    @Query("DELETE FROM book_chapters WHERE book_id = :bookId")
    suspend fun deleteByBookId(bookId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(chapters: List<BookChapterEntity>)

    @Transaction
    suspend fun replaceForBook(bookId: String, chapters: List<BookChapterEntity>) {
        deleteByBookId(bookId)
        if (chapters.isNotEmpty()) {
            insertAll(chapters)
        }
    }
}
