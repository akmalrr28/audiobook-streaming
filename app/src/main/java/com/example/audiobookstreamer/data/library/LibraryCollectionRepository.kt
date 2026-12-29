package com.example.audiobookstreamer.data.library

import com.example.audiobookstreamer.data.db.BookCollectionDao
import com.example.audiobookstreamer.data.db.BookCollectionEntity
import com.example.audiobookstreamer.data.db.CollectionBookEntity
import com.example.audiobookstreamer.data.db.LibraryBookDao
import com.example.audiobookstreamer.data.db.LibraryBookEntity
import com.example.audiobookstreamer.data.model.WebDavItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Coordinates the cached flat .m4b catalog and local-only user collections in Room.
 * Never mutates folders or files on the remote WebDAV server.
 */
class LibraryCollectionRepository(
    private val libraryBookDao: LibraryBookDao,
    private val collectionDao: BookCollectionDao,
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) {

    fun observeCachedBooks(): Flow<List<WebDavItem>> {
        return libraryBookDao.observeAll().map { entities ->
            entities.map { it.toWebDavItem() }
        }
    }

    fun observeCollections(): Flow<List<BookCollection>> {
        return combine(
            collectionDao.observeCollections(),
            collectionDao.observeAllMemberships()
        ) { collections, memberships ->
            val byCollection = memberships.groupBy({ it.collectionId }, { it.bookId })
            collections.map { entity ->
                BookCollection(
                    id = entity.collectionId,
                    name = entity.name,
                    bookIds = byCollection[entity.collectionId].orEmpty().toSet()
                )
            }
        }
    }

    suspend fun replaceCachedBooks(books: List<WebDavItem>) {
        val now = nowProvider()
        val entities = books
            .asSequence()
            .filter { !it.isDirectory }
            .distinctBy { it.bookId }
            .map { item ->
                LibraryBookEntity(
                    bookId = item.bookId,
                    name = item.name,
                    relativePath = item.relativePath,
                    sizeBytes = item.sizeBytes,
                    syncedAtMs = now,
                    accountId = item.accountId
                )
            }
            .toList()
        libraryBookDao.replaceAll(entities)
    }

    suspend fun upsertCachedBook(item: WebDavItem) {
        if (item.isDirectory || item.bookId.isBlank()) return
        libraryBookDao.upsert(
            LibraryBookEntity(
                bookId = item.bookId,
                name = item.name,
                relativePath = item.relativePath,
                sizeBytes = item.sizeBytes,
                syncedAtMs = nowProvider(),
                accountId = item.accountId
            )
        )
    }

    suspend fun removeCachedBook(bookId: String) {
        if (bookId.isBlank()) return
        libraryBookDao.deleteByBookId(bookId)
    }

    suspend fun clearCachedBooks() {
        libraryBookDao.clearAll()
    }

    suspend fun createCollection(name: String, bookIds: Collection<String>): Long? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val now = nowProvider()
        val id = collectionDao.insertCollection(
            BookCollectionEntity(name = trimmed, createdAtMs = now)
        )
        val distinctIds = bookIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinctIds.isNotEmpty()) {
            collectionDao.insertMemberships(
                distinctIds.map { bookId ->
                    CollectionBookEntity(collectionId = id, bookId = bookId, addedAtMs = now)
                }
            )
        }
        return id
    }

    suspend fun renameCollection(collectionId: Long, newName: String): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        collectionDao.renameCollection(collectionId, trimmed)
        return true
    }

    suspend fun deleteCollection(collectionId: Long) {
        collectionDao.deleteCollection(collectionId)
    }

    suspend fun addBooksToCollection(collectionId: Long, bookIds: Collection<String>) {
        val now = nowProvider()
        val memberships = bookIds
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .map { bookId ->
                CollectionBookEntity(collectionId = collectionId, bookId = bookId, addedAtMs = now)
            }
        if (memberships.isNotEmpty()) {
            collectionDao.insertMemberships(memberships)
        }
    }

    suspend fun replaceCollectionBooks(collectionId: Long, bookIds: Collection<String>) {
        val now = nowProvider()
        val memberships = bookIds
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .map { bookId ->
                CollectionBookEntity(collectionId = collectionId, bookId = bookId, addedAtMs = now)
            }
        collectionDao.replaceMemberships(collectionId, memberships)
    }

    suspend fun removeBookFromCollection(collectionId: Long, bookId: String) {
        collectionDao.deleteMembership(collectionId, bookId)
    }
}
