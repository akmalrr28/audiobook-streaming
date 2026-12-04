package com.example.audiobookstreamer.data.progress

import com.example.audiobookstreamer.data.db.BookChapterDao
import com.example.audiobookstreamer.data.db.BookChapterEntity
import com.example.audiobookstreamer.data.model.BookChapter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterCacheRepositoryTest {

    private class FakeBookChapterDao : BookChapterDao {
        private val store = linkedMapOf<String, List<BookChapterEntity>>()

        override suspend fun getByBookId(bookId: String): List<BookChapterEntity> {
            return store[bookId].orEmpty().sortedBy { it.chapterIndex }
        }

        override suspend fun deleteByBookId(bookId: String) {
            store.remove(bookId)
        }

        override suspend fun insertAll(chapters: List<BookChapterEntity>) {
            val bookId = chapters.firstOrNull()?.bookId ?: return
            store[bookId] = chapters
        }
    }

    @Test
    fun savesAndReadsChaptersPerBookIndependently() = runBlocking {
        val repo = ChapterCacheRepository(FakeBookChapterDao())
        val chapters = listOf(
            BookChapter(index = 0, title = "Prologue", startMs = 0L, endMs = 60_000L),
            BookChapter(index = 1, title = "Chapter 1", startMs = 60_000L, endMs = 300_000L)
        )

        repo.saveChapters("https://example.com/book1.m4b", chapters)

        assertEquals(chapters, repo.getChapters("https://example.com/book1.m4b"))
        assertTrue(repo.getChapters("https://example.com/other.m4b").isEmpty())
    }

    @Test
    fun ignoresBlankBookIdAndEmptyChapterList() = runBlocking {
        val repo = ChapterCacheRepository(FakeBookChapterDao())
        repo.saveChapters("   ", listOf(BookChapter(0, "Ch 1", 0L, 1000L)))
        repo.saveChapters("https://example.com/book1.m4b", emptyList())

        assertTrue(repo.getChapters("https://example.com/book1.m4b").isEmpty())
    }
}
