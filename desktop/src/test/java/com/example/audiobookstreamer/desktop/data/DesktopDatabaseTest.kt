package com.example.audiobookstreamer.desktop.data

import com.example.audiobookstreamer.data.model.BookChapter
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.storage.BookProgress
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopDatabaseTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `progress, chapters, library books, and collections persist and cascade cleanly`() = runBlocking {
        val dbFile = File(tempFolder.root, "test.db")
        DesktopDatabase(dbFile).use { db ->
            val progressStore = SqliteProgressStore(db)
            val chapterStore = SqliteChapterStore(db)
            val libraryStore = SqliteLibraryBookStore(db)
            val collectionStore = SqliteCollectionStore(db)

            val bookA = WebDavItem("Book A.m4b", "https://dav.test/Book%20A.m4b", "Book A.m4b", false, 12345L)
            val bookB = WebDavItem("Book B.mp3", "https://dav.test/Sub/Book%20B.mp3", "Sub/Book B.mp3", false, 9999L)
            libraryStore.replaceCachedBooks(listOf(bookA, bookB))

            val cachedBooks = libraryStore.observeCachedBooks().first()
            assertEquals(2, cachedBooks.size)

            progressStore.upsert(
                BookProgress(
                    bookId = bookA.url,
                    title = bookA.name,
                    relativePath = bookA.relativePath,
                    positionMs = 45_000L,
                    durationMs = 3_600_000L,
                    lastPlayedAt = 1000L,
                    playbackSpeed = 1.35f
                )
            )
            assertEquals(45_000L, progressStore.getProgress(bookA.url)?.positionMs)
            assertEquals(1.35f, progressStore.getProgress(bookA.url)?.playbackSpeed)

            progressStore.updatePlaybackSpeed(bookA.url, 1.5f)
            assertEquals(1.5f, progressStore.getProgress(bookA.url)?.playbackSpeed)

            chapterStore.saveChapters(
                bookA.url,
                listOf(
                    BookChapter(0, "Opening", 0L, 60_000L),
                    BookChapter(1, "Chapter 1", 60_000L, 600_000L)
                )
            )
            val chapters = chapterStore.getChapters(bookA.url)
            assertEquals(2, chapters.size)
            assertEquals("Chapter 1", chapters[1].title)

            val colId = collectionStore.createCollection("Sci-Fi", listOf(bookA.url, bookB.url))
            assertNotNull(colId)
            val cols = collectionStore.observeCollections().first()
            assertEquals(1, cols.size)
            assertEquals(setOf(bookA.url, bookB.url), cols[0].bookIds)

            collectionStore.renameCollection(colId!!, "Favorites")
            assertEquals("Favorites", collectionStore.observeCollections().first()[0].name)

            collectionStore.deleteCollection(colId)
            assertTrue(collectionStore.observeCollections().first().isEmpty())

            progressStore.resetProgress(bookA.url)
            assertEquals(0L, progressStore.getProgress(bookA.url)?.positionMs)
            assertNull(progressStore.getProgress("https://dav.test/missing.m4b"))
        }
    }
}
