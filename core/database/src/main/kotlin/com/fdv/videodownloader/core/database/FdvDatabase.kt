package com.fdv.videodownloader.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import com.fdv.videodownloader.core.database.dao.DownloadItemDao
import com.fdv.videodownloader.core.database.entity.DownloadItemEntity

/**
 * Single Room database of the app. Schema JSON is exported to core/database/schemas/ (commit it);
 * any schema change needs a version bump and a Migration (no destructive fallback: the history is user data).
 */
@Database(
    entities = [DownloadItemEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class FdvDatabase : RoomDatabase() {
    abstract fun downloadItemDao(): DownloadItemDao

    companion object {
        const val NAME = "fdv.db"
    }
}
