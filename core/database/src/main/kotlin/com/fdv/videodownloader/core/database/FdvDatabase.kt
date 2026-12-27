package com.fdv.videodownloader.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.fdv.videodownloader.core.database.dao.DownloadItemDao
import com.fdv.videodownloader.core.database.entity.DownloadItemEntity

/**
 * Single Room database of the app. Schema JSON is exported to core/database/schemas/ (commit it);
 * any schema change needs a version bump and a Migration (no destructive fallback: the history is user data).
 */
@Database(
    entities = [DownloadItemEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class FdvDatabase : RoomDatabase() {
    abstract fun downloadItemDao(): DownloadItemDao

    companion object {
        const val NAME = "fdv.db"

        /** Adds the video container and the archive type. Existing rows are MP4 video or audio. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_items ADD COLUMN video_container TEXT NOT NULL DEFAULT 'MP4'")
                db.execSQL("ALTER TABLE download_items ADD COLUMN archive_type TEXT")
            }
        }

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)
    }
}
