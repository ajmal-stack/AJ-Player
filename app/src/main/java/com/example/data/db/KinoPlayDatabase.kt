package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [VideoEntity::class, SubtitleEntity::class, YouTubeItemEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class KinoPlayDatabase : RoomDatabase() {
    abstract fun videoDao(): VideoDao
    abstract fun youTubeDao(): YouTubeDao

    companion object {
        @Volatile
        private var INSTANCE: KinoPlayDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `youtube_items` (
                        `id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `channelName` TEXT NOT NULL,
                        `sourceUrl` TEXT NOT NULL,
                        `videoId` TEXT,
                        `playlistId` TEXT,
                        `isPlaylist` INTEGER NOT NULL,
                        `thumbnailUrl` TEXT,
                        `startIndex` INTEGER NOT NULL,
                        `addedAtMs` INTEGER NOT NULL,
                        `lastPlayedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): KinoPlayDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    KinoPlayDatabase::class.java,
                    "kinoplay.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
