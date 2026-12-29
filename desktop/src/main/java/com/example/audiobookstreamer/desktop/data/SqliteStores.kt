package com.example.audiobookstreamer.desktop.data

import com.example.audiobookstreamer.data.library.BookCollection
import com.example.audiobookstreamer.data.model.BookChapter
import com.example.audiobookstreamer.data.model.BookIdentity
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.storage.BookChapterStore
import com.example.audiobookstreamer.data.storage.BookCollectionStore
import com.example.audiobookstreamer.data.storage.BookProgress
import com.example.audiobookstreamer.data.storage.BookProgressStore
import com.example.audiobookstreamer.data.storage.LibraryBookStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.sql.ResultSet
import java.sql.Statement
import java.sql.Types

class SqliteProgressStore(
    private val db: DesktopDatabase
) : BookProgressStore {

    private val revision = MutableStateFlow(0L)

    override fun observeLastPlayed(): Flow<BookProgress?> = revision.map {
        withContext(Dispatchers.IO) { queryLastPlayed() }
    }

    override fun observeAllByBookId(): Flow<Map<String, BookProgress>> = revision.map {
        withContext(Dispatchers.IO) { queryAll().associateBy { it.bookId } }
    }

    override suspend fun getAll(): List<BookProgress> = withContext(Dispatchers.IO) {
        queryAll()
    }

    override suspend fun getProgress(bookId: String): BookProgress? = withContext(Dispatchers.IO) {
        if (bookId.isBlank()) return@withContext null
        db.withConnection { conn ->
            conn.prepareStatement(
                "SELECT book_id, title, relative_path, position_ms, duration_ms, last_played_at, playback_speed " +
                    "FROM book_progress WHERE book_id = ? LIMIT 1"
            ).use { ps ->
                ps.setString(1, bookId)
                ps.executeQuery().use { rs ->
                    if (rs.next()) rs.toBookProgress() else null
                }
            }
        }
    }

    override suspend fun upsert(progress: BookProgress) = withContext(Dispatchers.IO) {
        if (progress.bookId.isBlank()) return@withContext
        db.withConnection { conn ->
            conn.prepareStatement(
                """
                INSERT INTO book_progress (book_id, title, relative_path, position_ms, duration_ms, last_played_at, playback_speed)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(book_id) DO UPDATE SET
                    title = excluded.title,
                    relative_path = excluded.relative_path,
                    position_ms = excluded.position_ms,
                    duration_ms = excluded.duration_ms,
                    last_played_at = excluded.last_played_at,
                    playback_speed = excluded.playback_speed
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, progress.bookId)
                ps.setString(2, progress.title)
                ps.setString(3, progress.relativePath)
                ps.setLong(4, progress.positionMs.coerceAtLeast(0L))
                ps.setLong(5, progress.durationMs.coerceAtLeast(0L))
                ps.setLong(6, progress.lastPlayedAt)
                ps.setFloat(7, progress.playbackSpeed)
                ps.executeUpdate()
            }
        }
        revision.value++
    }

    override suspend fun updatePlaybackSpeed(bookId: String, playbackSpeed: Float) = withContext(Dispatchers.IO) {
        if (bookId.isBlank()) return@withContext
        db.withConnection { conn ->
            conn.prepareStatement(
                "UPDATE book_progress SET playback_speed = ? WHERE book_id = ?"
            ).use { ps ->
                ps.setFloat(1, playbackSpeed)
                ps.setString(2, bookId)
                ps.executeUpdate()
            }
        }
        revision.value++
    }

    override suspend fun resetProgress(bookId: String) = withContext(Dispatchers.IO) {
        if (bookId.isBlank()) return@withContext
        db.withConnection { conn ->
            conn.prepareStatement(
                "UPDATE book_progress SET position_ms = 0, last_played_at = ? WHERE book_id = ?"
            ).use { ps ->
                ps.setLong(1, System.currentTimeMillis())
                ps.setString(2, bookId)
                ps.executeUpdate()
            }
        }
        revision.value++
    }

    private fun queryLastPlayed(): BookProgress? = db.withConnection { conn ->
        conn.prepareStatement(
            "SELECT book_id, title, relative_path, position_ms, duration_ms, last_played_at, playback_speed " +
                "FROM book_progress ORDER BY last_played_at DESC LIMIT 1"
        ).use { ps ->
            ps.executeQuery().use { rs ->
                if (rs.next()) rs.toBookProgress() else null
            }
        }
    }

    private fun queryAll(): List<BookProgress> = db.withConnection { conn ->
        conn.prepareStatement(
            "SELECT book_id, title, relative_path, position_ms, duration_ms, last_played_at, playback_speed " +
                "FROM book_progress ORDER BY last_played_at DESC"
        ).use { ps ->
            ps.executeQuery().use { rs ->
                val list = mutableListOf<BookProgress>()
                while (rs.next()) list.add(rs.toBookProgress())
                list
            }
        }
    }

    private fun ResultSet.toBookProgress() = BookProgress(
        bookId = getString(1),
        title = getString(2),
        relativePath = getString(3),
        positionMs = getLong(4),
        durationMs = getLong(5),
        lastPlayedAt = getLong(6),
        playbackSpeed = getFloat(7)
    )
}

class SqliteChapterStore(
    private val db: DesktopDatabase
) : BookChapterStore {

    override suspend fun getChapters(bookId: String): List<BookChapter> = withContext(Dispatchers.IO) {
        if (bookId.isBlank()) return@withContext emptyList()
        db.withConnection { conn ->
            conn.prepareStatement(
                "SELECT chapter_index, title, start_ms, end_ms FROM book_chapters " +
                    "WHERE book_id = ? ORDER BY chapter_index ASC"
            ).use { ps ->
                ps.setString(1, bookId)
                ps.executeQuery().use { rs ->
                    val list = mutableListOf<BookChapter>()
                    while (rs.next()) {
                        list.add(
                            BookChapter(
                                index = rs.getInt(1),
                                title = rs.getString(2),
                                startMs = rs.getLong(3),
                                endMs = rs.getLong(4)
                            )
                        )
                    }
                    list
                }
            }
        }
    }

    override suspend fun saveChapters(bookId: String, chapters: List<BookChapter>) {
        withContext(Dispatchers.IO) {
            if (bookId.isBlank() || chapters.isEmpty()) return@withContext
            db.inTransaction { conn ->
                conn.prepareStatement("DELETE FROM book_chapters WHERE book_id = ?").use { ps ->
                    ps.setString(1, bookId)
                    ps.executeUpdate()
                }
                conn.prepareStatement(
                    "INSERT INTO book_chapters (book_id, chapter_index, title, start_ms, end_ms) VALUES (?, ?, ?, ?, ?)"
                ).use { ps ->
                    chapters.forEachIndexed { idx, ch ->
                        ps.setString(1, bookId)
                        ps.setInt(2, idx)
                        ps.setString(3, ch.title)
                        ps.setLong(4, ch.startMs)
                        ps.setLong(5, ch.endMs)
                        ps.addBatch()
                    }
                    ps.executeBatch()
                }
            }
        }
    }
}

class SqliteLibraryBookStore(
    private val db: DesktopDatabase,
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) : LibraryBookStore {

    private val revision = MutableStateFlow(0L)

    override fun observeCachedBooks(): Flow<List<WebDavItem>> = revision.map {
        withContext(Dispatchers.IO) { queryAll() }
    }

    override suspend fun replaceCachedBooks(books: List<WebDavItem>) {
        withContext(Dispatchers.IO) {
            val now = nowProvider()
            val flat = books.asSequence().filter { !it.isDirectory }.distinctBy { it.bookId }.toList()
            db.inTransaction { conn ->
                conn.createStatement().use { it.executeUpdate("DELETE FROM library_books") }
                if (flat.isNotEmpty()) {
                    conn.prepareStatement(
                        "INSERT INTO library_books (book_id, name, relative_path, size_bytes, synced_at_ms, account_id) VALUES (?, ?, ?, ?, ?, ?)"
                    ).use { ps ->
                        for (item in flat) {
                            ps.setString(1, item.bookId)
                            ps.setString(2, item.name)
                            ps.setString(3, item.relativePath)
                            if (item.sizeBytes != null) ps.setLong(4, item.sizeBytes!!) else ps.setNull(4, Types.INTEGER)
                            ps.setLong(5, now)
                            ps.setString(6, item.accountId)
                            ps.addBatch()
                        }
                        ps.executeBatch()
                    }
                }
            }
            revision.value++
        }
    }

    suspend fun upsertCachedBook(item: WebDavItem) {
        if (item.isDirectory || item.bookId.isBlank()) return
        withContext(Dispatchers.IO) {
            db.withConnection { conn ->
                conn.prepareStatement(
                    """
                    INSERT OR REPLACE INTO library_books
                        (book_id, name, relative_path, size_bytes, synced_at_ms, account_id)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """.trimIndent()
                ).use { ps ->
                    ps.setString(1, item.bookId)
                    ps.setString(2, item.name)
                    ps.setString(3, item.relativePath)
                    if (item.sizeBytes != null) ps.setLong(4, item.sizeBytes!!) else ps.setNull(4, Types.INTEGER)
                    ps.setLong(5, nowProvider())
                    ps.setString(6, item.accountId)
                    ps.executeUpdate()
                }
            }
            revision.value++
        }
    }

    suspend fun removeCachedBook(bookId: String) {
        if (bookId.isBlank()) return
        withContext(Dispatchers.IO) {
            db.withConnection { conn ->
                conn.prepareStatement("DELETE FROM library_books WHERE book_id = ?").use { ps ->
                    ps.setString(1, bookId)
                    ps.executeUpdate()
                }
            }
            revision.value++
        }
    }

    override suspend fun clearCachedBooks() {
        withContext(Dispatchers.IO) {
            db.withConnection { conn ->
                conn.createStatement().use { it.executeUpdate("DELETE FROM library_books") }
            }
            revision.value++
        }
    }

    private fun queryAll(): List<WebDavItem> = db.withConnection { conn ->
        conn.prepareStatement(
            "SELECT book_id, name, relative_path, size_bytes, account_id FROM library_books ORDER BY name COLLATE NOCASE ASC"
        ).use { ps ->
            ps.executeQuery().use { rs ->
                val list = mutableListOf<WebDavItem>()
                while (rs.next()) {
                    val bookId = rs.getString(1)
                    val sizeObj = rs.getObject(4)
                    val sizeBytes = if (sizeObj == null) null else rs.getLong(4)
                    val accountId = rs.getString(5)?.takeIf { it.isNotBlank() }
                        ?: BookIdentity.extractAccountId(bookId)
                    list.add(
                        WebDavItem(
                            name = rs.getString(2),
                            url = BookIdentity.extractRemoteUrl(bookId),
                            relativePath = rs.getString(3),
                            isDirectory = false,
                            sizeBytes = sizeBytes,
                            accountId = accountId,
                            bookId = bookId
                        )
                    )
                }
                list
            }
        }
    }
}

class SqliteCollectionStore(
    private val db: DesktopDatabase,
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) : BookCollectionStore {

    private val revision = MutableStateFlow(0L)

    override fun observeCollections(): Flow<List<BookCollection>> = revision.map {
        withContext(Dispatchers.IO) { queryCollections() }
    }

    override suspend fun createCollection(name: String, bookIds: Collection<String>): Long? =
        withContext(Dispatchers.IO) {
            val trimmed = name.trim()
            if (trimmed.isEmpty()) return@withContext null
            val now = nowProvider()
            val distinctIds = bookIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val id = db.inTransaction { conn ->
                val generatedId = conn.prepareStatement(
                    "INSERT INTO book_collections (name, created_at_ms) VALUES (?, ?)",
                    Statement.RETURN_GENERATED_KEYS
                ).use { ps ->
                    ps.setString(1, trimmed)
                    ps.setLong(2, now)
                    ps.executeUpdate()
                    ps.generatedKeys.use { keys ->
                        if (keys.next()) keys.getLong(1) else -1L
                    }
                }
                if (generatedId > 0L && distinctIds.isNotEmpty()) {
                    insertMemberships(conn, generatedId, distinctIds, now)
                }
                generatedId
            }
            revision.value++
            id.takeIf { it > 0L }
        }

    override suspend fun renameCollection(collectionId: Long, newName: String): Boolean =
        withContext(Dispatchers.IO) {
            val trimmed = newName.trim()
            if (trimmed.isEmpty()) return@withContext false
            db.withConnection { conn ->
                conn.prepareStatement("UPDATE book_collections SET name = ? WHERE collection_id = ?").use { ps ->
                    ps.setString(1, trimmed)
                    ps.setLong(2, collectionId)
                    ps.executeUpdate()
                }
            }
            revision.value++
            true
        }

    override suspend fun deleteCollection(collectionId: Long) {
        withContext(Dispatchers.IO) {
            db.withConnection { conn ->
                conn.prepareStatement("DELETE FROM book_collections WHERE collection_id = ?").use { ps ->
                    ps.setLong(1, collectionId)
                    ps.executeUpdate()
                }
            }
            revision.value++
        }
    }

    override suspend fun addBooksToCollection(collectionId: Long, bookIds: Collection<String>) {
        withContext(Dispatchers.IO) {
            val distinctIds = bookIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (distinctIds.isEmpty()) return@withContext
            val now = nowProvider()
            db.inTransaction { conn ->
                insertMemberships(conn, collectionId, distinctIds, now)
            }
            revision.value++
        }
    }

    override suspend fun replaceCollectionBooks(collectionId: Long, bookIds: Collection<String>) {
        withContext(Dispatchers.IO) {
            val distinctIds = bookIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val now = nowProvider()
            db.inTransaction { conn ->
                conn.prepareStatement("DELETE FROM collection_books WHERE collection_id = ?").use { ps ->
                    ps.setLong(1, collectionId)
                    ps.executeUpdate()
                }
                if (distinctIds.isNotEmpty()) {
                    insertMemberships(conn, collectionId, distinctIds, now)
                }
            }
            revision.value++
        }
    }

    suspend fun removeBookFromCollection(collectionId: Long, bookId: String) {
        withContext(Dispatchers.IO) {
            db.withConnection { conn ->
                conn.prepareStatement("DELETE FROM collection_books WHERE collection_id = ? AND book_id = ?").use { ps ->
                    ps.setLong(1, collectionId)
                    ps.setString(2, bookId)
                    ps.executeUpdate()
                }
            }
            revision.value++
        }
    }

    private fun insertMemberships(
        conn: java.sql.Connection,
        collectionId: Long,
        bookIds: List<String>,
        addedAtMs: Long
    ) {
        conn.prepareStatement(
            "INSERT OR IGNORE INTO collection_books (collection_id, book_id, added_at_ms) VALUES (?, ?, ?)"
        ).use { ps ->
            for (bookId in bookIds) {
                ps.setLong(1, collectionId)
                ps.setString(2, bookId)
                ps.setLong(3, addedAtMs)
                ps.addBatch()
            }
            ps.executeBatch()
        }
    }

    private fun queryCollections(): List<BookCollection> = db.withConnection { conn ->
        val rawCollections = mutableListOf<Pair<Long, String>>()
        conn.prepareStatement(
            "SELECT collection_id, name FROM book_collections ORDER BY name COLLATE NOCASE ASC"
        ).use { ps ->
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    rawCollections.add(rs.getLong(1) to rs.getString(2))
                }
            }
        }
        val memberships = mutableMapOf<Long, MutableSet<String>>()
        conn.prepareStatement("SELECT collection_id, book_id FROM collection_books").use { ps ->
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    memberships.getOrPut(rs.getLong(1)) { LinkedHashSet() }.add(rs.getString(2))
                }
            }
        }
        rawCollections.map { (id, name) ->
            BookCollection(id = id, name = name, bookIds = memberships[id].orEmpty())
        }
    }
}
