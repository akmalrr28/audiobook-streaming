package com.example.audiobookstreamer.desktop.data

import java.io.Closeable
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * Lightweight SQLite JDBC database for Windows Desktop implementing the exact 5-table schema
 * used by Android's Room v3 (`audiobook_streamer.db`):
 * `book_progress`, `book_chapters`, `library_books`, `book_collections`, and `collection_books`.
 */
class DesktopDatabase(
    private val dbFile: File
) : Closeable {

    private val lock = Any()
    private val connection: Connection

    init {
        dbFile.parentFile?.mkdirs()
        connection = DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}")
        initializeSchema()
    }

    fun <T> withConnection(block: (Connection) -> T): T = synchronized(lock) {
        block(connection)
    }

    fun <T> inTransaction(block: (Connection) -> T): T = synchronized(lock) {
        val prevAutoCommit = connection.autoCommit
        connection.autoCommit = false
        try {
            val result = block(connection)
            connection.commit()
            result
        } catch (t: Throwable) {
            runCatching { connection.rollback() }
            throw t
        } finally {
            connection.autoCommit = prevAutoCommit
        }
    }

    private fun initializeSchema() = withConnection { conn ->
        conn.createStatement().use { st ->
            st.execute("PRAGMA journal_mode=WAL;")
            st.execute("PRAGMA foreign_keys=ON;")
            st.execute("PRAGMA busy_timeout=5000;")

            st.execute(
                """
                CREATE TABLE IF NOT EXISTS `book_progress` (
                    `book_id` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `relative_path` TEXT NOT NULL,
                    `position_ms` INTEGER NOT NULL,
                    `duration_ms` INTEGER NOT NULL,
                    `last_played_at` INTEGER NOT NULL,
                    `playback_speed` REAL NOT NULL DEFAULT 1.0,
                    PRIMARY KEY(`book_id`)
                )
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS `book_chapters` (
                    `book_id` TEXT NOT NULL,
                    `chapter_index` INTEGER NOT NULL,
                    `title` TEXT NOT NULL,
                    `start_ms` INTEGER NOT NULL,
                    `end_ms` INTEGER NOT NULL,
                    PRIMARY KEY(`book_id`, `chapter_index`)
                )
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS `library_books` (
                    `book_id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `relative_path` TEXT NOT NULL,
                    `size_bytes` INTEGER,
                    `synced_at_ms` INTEGER NOT NULL,
                    `account_id` TEXT NOT NULL DEFAULT 'primary',
                    PRIMARY KEY(`book_id`)
                )
                """.trimIndent()
            )
            // Non-destructive additive migration for existing Desktop DBs created before v1.1.0.
            var hasAccountIdCol = false
            st.executeQuery("PRAGMA table_info(`library_books`)").use { rs ->
                while (rs.next()) {
                    if (rs.getString("name").equals("account_id", ignoreCase = true)) {
                        hasAccountIdCol = true
                        break
                    }
                }
            }
            if (!hasAccountIdCol) {
                st.execute("ALTER TABLE `library_books` ADD COLUMN `account_id` TEXT NOT NULL DEFAULT 'primary'")
            }
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS `book_collections` (
                    `collection_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `created_at_ms` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS `collection_books` (
                    `collection_id` INTEGER NOT NULL,
                    `book_id` TEXT NOT NULL,
                    `added_at_ms` INTEGER NOT NULL,
                    PRIMARY KEY(`collection_id`, `book_id`),
                    FOREIGN KEY(`collection_id`) REFERENCES `book_collections`(`collection_id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            st.execute(
                "CREATE INDEX IF NOT EXISTS `index_collection_books_collection_id` ON `collection_books` (`collection_id`)"
            )
            st.execute(
                "CREATE INDEX IF NOT EXISTS `index_collection_books_book_id` ON `collection_books` (`book_id`)"
            )
        }
    }

    override fun close() = synchronized(lock) {
        runCatching { connection.close() }
        Unit
    }
}
