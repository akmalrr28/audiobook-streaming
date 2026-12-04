package com.example.audiobookstreamer.data.progress

import com.example.audiobookstreamer.data.db.BookChapterDao
import com.example.audiobookstreamer.data.db.BookChapterEntity
import com.example.audiobookstreamer.data.model.BookChapter

/**
 * Persists extracted .m4b chapter lists per book in Room so chapters appear immediately
 * on reopen and survive audio disk cache clears.
 */
class ChapterCacheRepository(
    private val dao: BookChapterDao
) {
    suspend fun getChapters(bookId: String): List<BookChapter> {
        if (bookId.isBlank()) return emptyList()
        return dao.getByBookId(bookId).map { entity ->
            BookChapter(
                index = entity.chapterIndex,
                title = entity.title,
                startMs = entity.startMs,
                endMs = entity.endMs
            )
        }
    }

    suspend fun saveChapters(bookId: String, chapters: List<BookChapter>) {
        if (bookId.isBlank() || chapters.isEmpty()) return
        val entities = chapters.mapIndexed { idx, chapter ->
            BookChapterEntity(
                bookId = bookId,
                chapterIndex = idx,
                title = chapter.title,
                startMs = chapter.startMs,
                endMs = chapter.endMs
            )
        }
        dao.replaceForBook(bookId, entities)
    }
}
