package com.example.audiobookstreamer.data.library

import com.example.audiobookstreamer.data.db.BookCollectionDao
import com.example.audiobookstreamer.data.db.BookCollectionEntity
import com.example.audiobookstreamer.data.db.CollectionBookEntity
import com.example.audiobookstreamer.data.db.LibraryBookDao
import com.example.audiobookstreamer.data.db.LibraryBookEntity
import com.example.audiobookstreamer.data.model.WebDavItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryCollectionRepositoryTest {

    private class FakeLibraryBookDao : LibraryBookDao {
        private val flow = MutableStateFlow<List<LibraryBookEntity>>(emptyList())

        override fun observeAll(): Flow<List<LibraryBookEntity>> = flow
        override suspend fun getAll(): List<LibraryBookEntity> = flow.value
        override suspend fun upsertAll(books: List<LibraryBookEntity>) {
            val map = flow.value.associateBy { it.bookId }.toMutableMap()
            books.forEach { map[it.bookId] = it }
            flow.value = map.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }
        override suspend fun upsert(book: LibraryBookEntity) {
            val map = flow.value.associateBy { it.bookId }.toMutableMap()
            map[book.bookId] = book
            flow.value = map.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }
        override suspend fun deleteByBookId(bookId: String) {
            flow.value = flow.value.filterNot { it.bookId == bookId }
        }
        override suspend fun clearAll() {
            flow.value = emptyList()
        }
    }

    private class FakeBookCollectionDao : BookCollectionDao {
        private var nextId = 1L
        private val collectionsFlow = MutableStateFlow<List<BookCollectionEntity>>(emptyList())
        private val membershipsFlow = MutableStateFlow<List<CollectionBookEntity>>(emptyList())

        override fun observeCollections(): Flow<List<BookCollectionEntity>> = collectionsFlow
        override fun observeAllMemberships(): Flow<List<CollectionBookEntity>> = membershipsFlow

        override suspend fun insertCollection(collection: BookCollectionEntity): Long {
            val id = nextId++
            val saved = collection.copy(collectionId = id)
            collectionsFlow.value = (collectionsFlow.value + saved)
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            return id
        }

        override suspend fun renameCollection(collectionId: Long, newName: String) {
            collectionsFlow.value = collectionsFlow.value
                .map { if (it.collectionId == collectionId) it.copy(name = newName) else it }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }

        override suspend fun deleteCollection(collectionId: Long) {
            collectionsFlow.value = collectionsFlow.value.filterNot { it.collectionId == collectionId }
            membershipsFlow.value = membershipsFlow.value.filterNot { it.collectionId == collectionId }
        }

        override suspend fun insertMemberships(memberships: List<CollectionBookEntity>) {
            val existing = membershipsFlow.value.associateBy { it.collectionId to it.bookId }.toMutableMap()
            memberships.forEach { entry ->
                existing.putIfAbsent(entry.collectionId to entry.bookId, entry)
            }
            membershipsFlow.value = existing.values.toList()
        }

        override suspend fun deleteMembership(collectionId: Long, bookId: String) {
            membershipsFlow.value = membershipsFlow.value.filterNot {
                it.collectionId == collectionId && it.bookId == bookId
            }
        }

        override suspend fun clearMembershipsForCollection(collectionId: Long) {
            membershipsFlow.value = membershipsFlow.value.filterNot { it.collectionId == collectionId }
        }
    }

    @Test
    fun `replaceCachedBooks stores only flat files and deduplicates by URL`() = runBlocking {
        val repo = LibraryCollectionRepository(
            libraryBookDao = FakeLibraryBookDao(),
            collectionDao = FakeBookCollectionDao(),
            nowProvider = { 1_000L }
        )

        repo.replaceCachedBooks(
            listOf(
                WebDavItem("Audiobook", "https://example.com/dav/Audiobook/", "Audiobook/", true, null),
                WebDavItem("Iron Gold.m4b", "https://example.com/dav/Audiobook/Iron.m4b", "Audiobook/Iron.m4b", false, 500L),
                WebDavItem("Demon in White.m4b", "https://example.com/dav/Audiobook/Demon.m4b", "Audiobook/Demon.m4b", false, 800L),
                WebDavItem("Demon in White.m4b", "https://example.com/dav/Audiobook/Demon.m4b", "Audiobook/Demon.m4b", false, 800L)
            )
        )

        val cached = repo.observeCachedBooks().first()
        assertEquals(2, cached.size)
        assertEquals("Demon in White.m4b", cached[0].name)
        assertEquals("Iron Gold.m4b", cached[1].name)
    }

    @Test
    fun `create, rename, edit memberships, and delete collections cleanly`() = runBlocking {
        val repo = LibraryCollectionRepository(
            libraryBookDao = FakeLibraryBookDao(),
            collectionDao = FakeBookCollectionDao(),
            nowProvider = { 2_000L }
        )

        assertNull(repo.createCollection("   ", listOf("book1")))

        val id = repo.createCollection("Sun Eater", listOf("book1", "book2", "book1"))
        assertNotNull(id)
        val created = repo.observeCollections().first()
        assertEquals(1, created.size)
        assertEquals("Sun Eater", created[0].name)
        assertEquals(setOf("book1", "book2"), created[0].bookIds)

        repo.addBooksToCollection(id!!, listOf("book2", "book3"))
        assertEquals(setOf("book1", "book2", "book3"), repo.observeCollections().first()[0].bookIds)

        repo.replaceCollectionBooks(id, listOf("book3"))
        assertEquals(setOf("book3"), repo.observeCollections().first()[0].bookIds)

        repo.renameCollection(id, "Sci-Fi Favorites")
        assertEquals("Sci-Fi Favorites", repo.observeCollections().first()[0].name)

        repo.deleteCollection(id)
        assertEquals(0, repo.observeCollections().first().size)
    }

    @Test
    fun `upsertCachedBook and removeCachedBook update library catalog immediately`() = runBlocking {
        val repo = LibraryCollectionRepository(
            libraryBookDao = FakeLibraryBookDao(),
            collectionDao = FakeBookCollectionDao(),
            nowProvider = { 3_000L }
        )

        val uploaded = WebDavItem(
            name = "Morning Star.m4b",
            url = "https://example.com/dav/Morning%20Star.m4b",
            relativePath = "Morning Star.m4b",
            isDirectory = false,
            sizeBytes = 900L,
            accountId = "primary",
            bookId = "https://example.com/dav/Morning%20Star.m4b"
        )
        repo.upsertCachedBook(uploaded)
        assertEquals(listOf("Morning Star.m4b"), repo.observeCachedBooks().first().map { it.name })

        repo.removeCachedBook(uploaded.bookId)
        assertEquals(0, repo.observeCachedBooks().first().size)
    }
}
