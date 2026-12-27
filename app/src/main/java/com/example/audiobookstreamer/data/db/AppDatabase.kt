package com.example.audiobookstreamer.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Local Room database persisting audiobook playback progress, extracted chapter lists,
 * cached flat WebDAV .m4b catalog, and user-created local collections.
 */
@Database(
    entities = [
        BookProgressEntity::class,
        BookChapterEntity::class,
        LibraryBookEntity::class,
        BookCollectionEntity::class,
        CollectionBookEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookProgressDao(): BookProgressDao
    abstract fun bookChapterDao(): BookChapterDao
    abstract fun libraryBookDao(): LibraryBookDao
    abstract fun bookCollectionDao(): BookCollectionDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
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
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `library_books` (
                        `book_id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `relative_path` TEXT NOT NULL,
                        `size_bytes` INTEGER,
                        `synced_at_ms` INTEGER NOT NULL,
                        PRIMARY KEY(`book_id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_collections` (
                        `collection_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `created_at_ms` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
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
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_collection_books_collection_id` ON `collection_books` (`collection_id`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_collection_books_book_id` ON `collection_books` (`book_id`)"
                )
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `library_books` ADD COLUMN `account_id` TEXT NOT NULL DEFAULT 'primary'"
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "audiobook_streamer.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { db ->
                        instance = db
                    }
            }
        }
    }
}
