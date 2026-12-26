package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.RoomSessionRepository
import com.example.data.SessionDatabase
import com.example.data.SessionEntity
import com.example.domain.ControlMode
import com.example.domain.SessionOutcome
import com.example.domain.SessionRecord
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36]) // Pinned to API 36 for Robolectric 4.16.1 compatibility and Android 16 target parity
class ExampleRobolectricTest {

    @Test
    fun `app identity and offline manifest have no internet permission`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("DRAGO DINO AI", context.getString(R.string.app_name))
        assertEquals("com.drago.dinoai", context.packageName)

        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS,
        )
        val permissions = pkgInfo.requestedPermissions?.toSet() ?: emptySet()
        assertFalse("Offline app must omit INTERNET permission", permissions.contains(Manifest.permission.INTERNET))
        assertTrue(permissions.contains(Manifest.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION))
    }

    @Test
    fun `room session repository persists clears and recovers invalid enums`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SessionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = RoomSessionRepository(db.sessionDao())
            // Verify write-side guard sanitizes NaN before hitting SQLite NOT NULL REAL column
            repo.recordSession(
                SessionRecord(
                    startedAtEpochMs = 10_000L,
                    endedAtEpochMs = 25_000L,
                    durationMs = 15_000L,
                    outcome = SessionOutcome.STOPPED_BY_USER,
                    controlMode = ControlMode.MANUAL_ASSIST,
                    verifiedScore = null,
                    averageConfidence = Float.NaN,
                    framesAnalyzed = 48,
                    gesturesSent = 0,
                ),
            ).getOrThrow()

            // Simulate corrupted enum / out-of-range numeric values stored directly in SQLite
            db.sessionDao().insert(
                SessionEntity(
                    startedAtEpochMs = 30_000L,
                    endedAtEpochMs = 35_000L,
                    durationMs = 5_000L,
                    outcome = "CORRUPTED_STATE",
                    controlMode = "CORRUPTED_MODE",
                    verifiedScore = -5,
                    averageConfidence = -0.8f,
                    framesAnalyzed = -1,
                    gesturesSent = 0,
                ),
            )

            val items = repo.observeSessions().first().getOrThrow()
            assertEquals(2, items.size)
            val recovered = items.first()
            assertEquals(SessionOutcome.ERROR, recovered.outcome)
            assertEquals(ControlMode.MANUAL_ASSIST, recovered.controlMode)
            assertNull(recovered.verifiedScore)
            assertEquals(0f, recovered.averageConfidence)
            assertEquals(0, recovered.framesAnalyzed)

            val sanitizedWrite = items.last()
            assertEquals(0f, sanitizedWrite.averageConfidence)

            repo.clearAllSessions().getOrThrow()
            assertTrue(repo.observeSessions().first().getOrThrow().isEmpty())
        } finally {
            db.close()
        }
    }
}
