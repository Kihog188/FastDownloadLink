package com.fdv.videodownloader.core.database

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Upgrades a database written by an older version. The exported schemas are assets of this test APK. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, FdvDatabase::class.java)

    @Test
    fun migrate1To2_keepsRowsAndTheRateLimitBarrier() = runBlocking {
        helper.createDatabase(NAME, 1).use { db ->
            insertV1(db, 1, "QUEUED", "VIDEO", "YOUTUBE", null)
            insertV1(db, 2, "COMPLETED", "AUDIO", "YOUTUBE", null)
            insertV1(db, 3, "FAILED", "ORIGINAL", "PIXELDRAIN", "RATE_LIMITED")
            insertV1(db, 4, "QUEUED", "ORIGINAL", "PIXELDRAIN", null)
        }

        helper.runMigrationsAndValidate(NAME, 2, true, *FdvDatabase.MIGRATIONS).close()

        val room = Room.databaseBuilder(instrumentation.targetContext, FdvDatabase::class.java, NAME)
            .addMigrations(*FdvDatabase.MIGRATIONS)
            .build()
        helper.closeWhenFinished(room)
        val dao = room.downloadItemDao()
        (1L..4L).forEach { id ->
            val row = dao.get(id)!!
            assertEquals("MP4", row.videoContainer)
            assertNull(row.archiveType)
            assertEquals("Title $id", row.title)
        }
        assertTrue(dao.hasRateLimitBarrier(excludingId = 0))
        assertEquals(1L, dao.nextQueued()?.id)
        assertEquals("RATE_LIMITED", dao.get(3)?.errorCode)
    }

    private fun insertV1(
        db: SupportSQLiteDatabase,
        id: Long,
        status: String,
        choice: String,
        platform: String,
        errorCode: String?,
    ) = db.execSQL(
        "INSERT INTO download_items (id, source_url, normalized_url, platform, title, choice_type, status, error_code, " +
            "created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)",
        arrayOf<Any?>(id, "https://example.com/$id", "https://example.com/$id", platform, "Title $id", choice, status, errorCode),
    )

    private companion object {
        const val NAME = "migration-test.db"
    }
}
