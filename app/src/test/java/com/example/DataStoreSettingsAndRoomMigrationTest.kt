package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.DataStoreSettingsRepository
import com.example.data.RoomSessionRepository
import com.example.data.SessionDatabase
import com.example.data.SessionEntity
import com.example.core.ControlMode
import com.example.core.SessionOutcome
import com.example.core.SessionRecord
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DataStoreSettingsAndRoomMigrationTest {

    @Test
    fun `concurrent DataStore updateSettings calls never lose updates`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = DataStoreSettingsRepository(context)
        repo.resetSettingsPreservingOnboarding()

        // Fire 10 distinct field updates concurrently in parallel coroutines
        val jobs = listOf(
            async { repo.updateSettings { it.copy(onboardingCompleted = true) } },
            async { repo.updateSettings { it.copy(detectionSensitivity = 0.85f) } },
            async { repo.updateSettings { it.copy(autoRestartEnabled = true) } },
            async { repo.updateSettings { it.copy(forceManualAssist = true) } },
            async { repo.updateSettings { it.copy(minActionCooldownMs = 600L) } },
            async { repo.updateSettings { it.copy(soundEnabled = false) } },
            async { repo.updateSettings { it.copy(soundVolume = 33) } },
            async { repo.updateSettings { it.copy(hapticsEnabled = false) } },
            async { repo.updateSettings { it.copy(darkTheme = false) } },
            async { repo.updateSettings { it.copy(showDiagnostics = true) } },
        )
        jobs.awaitAll()

        val finalSettings = repo.settings.first()
        assertTrue(finalSettings.onboardingCompleted)
        assertEquals(0.85f, finalSettings.detectionSensitivity, 0.01f)
        assertTrue(finalSettings.autoRestartEnabled)
        assertTrue(finalSettings.forceManualAssist)
        assertEquals(600L, finalSettings.minActionCooldownMs)
        assertEquals(false, finalSettings.soundEnabled)
        assertEquals(33, finalSettings.soundVolume)
        assertEquals(false, finalSettings.hapticsEnabled)
        assertEquals(false, finalSettings.darkTheme)
        assertTrue(finalSettings.showDiagnostics)
    }

    @Test
    fun `room MIGRATION_1_2 preserves existing v1 records with null errorCode`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_v1_to_v2.db"
        context.deleteDatabase(dbName)

        // Create a real v1 SQLite database using Room's schema shape before errorCode existed
        val callback = object : SupportSQLiteOpenHelper.Callback(1) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `session_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `startedAtEpochMs` INTEGER NOT NULL,
                        `endedAtEpochMs` INTEGER NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `outcome` TEXT NOT NULL,
                        `controlMode` TEXT NOT NULL,
                        `verifiedScore` INTEGER,
                        `averageConfidence` REAL NOT NULL,
                        `framesAnalyzed` INTEGER NOT NULL,
                        `gesturesSent` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO `session_history`
                    (startedAtEpochMs, endedAtEpochMs, durationMs, outcome, controlMode, verifiedScore, averageConfidence, framesAnalyzed, gesturesSent)
                    VALUES (1700000000000, 1700000025000, 25000, 'STOPPED_BY_USER', 'MANUAL_ASSIST', NULL, 0.82, 120, 4)
                    """.trimIndent(),
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(callback)
                .build(),
        )
        helper.writableDatabase.close()
        helper.close()

        // Open with Room v2 and apply real MIGRATION_1_2
        val migratedDb = Room.databaseBuilder(context, SessionDatabase::class.java, dbName)
            .addMigrations(SessionDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = RoomSessionRepository(migratedDb.sessionDao())
            val sessions = repo.observeSessions().first().getOrThrow()
            assertEquals(1, sessions.size)
            assertEquals(1700000000000L, sessions.first().startedAtEpochMs)
            assertEquals(SessionOutcome.STOPPED_BY_USER, sessions.first().outcome)
            assertEquals(120, sessions.first().framesAnalyzed)
            assertEquals(4, sessions.first().gesturesSent)
            assertNull(sessions.first().errorCode)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `room repository clamps corrupted row fields and sanitizes NaN confidence on insert`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SessionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            db.sessionDao().insert(
                SessionEntity(
                    startedAtEpochMs = 1700000100000L,
                    endedAtEpochMs = 1700000090000L, // inverted end time
                    durationMs = -500L,
                    outcome = "NOT_A_REAL_OUTCOME",
                    controlMode = "NOT_A_REAL_MODE",
                    verifiedScore = -10,
                    averageConfidence = Float.POSITIVE_INFINITY,
                    framesAnalyzed = -3,
                    gesturesSent = -2,
                    errorCode = "DD-E099",
                ),
            )
            val repo = RoomSessionRepository(db.sessionDao())
            // recordSession must sanitize NaN before SQLite insert (SQLite converts NaN -> NULL).
            val nanSave = repo.recordSession(
                SessionRecord(
                    startedAtEpochMs = 1700000200000L,
                    endedAtEpochMs = 1700000210000L,
                    durationMs = 10_000L,
                    outcome = SessionOutcome.STOPPED_BY_USER,
                    controlMode = ControlMode.MANUAL_ASSIST,
                    verifiedScore = null,
                    averageConfidence = Float.NaN,
                    framesAnalyzed = 5,
                    gesturesSent = 0,
                ),
            )
            assertTrue(nanSave.isSuccess)

            val records = repo.observeSessions().first().getOrThrow()
            assertEquals(2, records.size)
            val nanRecord = records.first { it.startedAtEpochMs == 1700000200000L }
            assertEquals(0f, nanRecord.averageConfidence, 0.0001f)

            val r = records.first { it.startedAtEpochMs == 1700000100000L }
            assertEquals(SessionOutcome.ERROR, r.outcome)
            assertEquals(0L, r.durationMs)
            assertEquals(0f, r.averageConfidence, 0.0001f)
            assertNull(r.verifiedScore)
            assertEquals(0, r.framesAnalyzed)
            assertEquals(0, r.gesturesSent)
            assertEquals("DD-E099", r.errorCode)
        } finally {
            db.close()
        }
    }
}
