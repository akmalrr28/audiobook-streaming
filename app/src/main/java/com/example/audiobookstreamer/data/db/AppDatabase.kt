package com.example.audiobookstreamer.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Local Room database persisting audiobook playback progress and extracted chapter lists.
 */
@Database(
    entities = [BookProgressEntity::class, BookChapterEntity::class],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookProgressDao(): BookProgressDao
    abstract fun bookChapterDao(): BookChapterDao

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

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "audiobook_streamer.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { db ->
                        instance = db
                    }
            }
        }
    }
}
