package com.xylora.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        WatchProgressEntity::class,
        DownloadEntity::class,
        SubscriptionEntity::class,
        SearchHistoryEntity::class,
        PlaylistEntity::class,
        PlaylistVideoEntity::class,
        WatchLaterEntity::class,
        ListenEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun watchProgressDao(): WatchProgressDao
    abstract fun downloadDao(): DownloadDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun libraryDao(): LibraryDao
    abstract fun listenDao(): ListenDao

    companion object {
        private val ADD_PLAYLIST_NAME = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN playlistName TEXT NOT NULL DEFAULT ''")
            }
        }

        private val ADD_LISTEN_EVENTS = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS listen_events (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "videoId TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, " +
                        "thumbnailUrl TEXT NOT NULL, startedAt INTEGER NOT NULL, listenedMs INTEGER NOT NULL)"
                )
            }
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "vitreo.db")
                .addMigrations(ADD_PLAYLIST_NAME, ADD_LISTEN_EVENTS)
                .build()
    }
}
