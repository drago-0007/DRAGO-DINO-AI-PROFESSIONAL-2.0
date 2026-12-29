package com.example

import com.example.domain.AppError
import com.example.domain.ControlMode
import com.example.domain.EngineState
import com.example.domain.ErrorCode
import com.example.domain.PermissionSnapshot
import com.example.domain.SessionSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionSettingsAndErrorTest {

    @Test
    fun `settings validate and clamp invalid values safely including volume`() {
        val bad = SessionSettings(
            detectionSensitivity = Float.NaN,
            minActionCooldownMs = 10L,
            soundVolume = 250,
        )
        val (clamped, corrected) = bad.validated()
        assertTrue(corrected)
        assertEquals(SessionSettings.DEFAULT_SENSITIVITY, clamped.detectionSensitivity)
        assertEquals(SessionSettings.MIN_COOLDOWN_MS, clamped.minActionCooldownMs)
        assertEquals(100, clamped.soundVolume)

        val valid = SessionSettings()
        val (_, wasCorrected) = valid.validated()
        assertFalse(wasCorrected)
        assertFalse(valid.autoRestartEnabled)
    }

    @Test
    fun `diagnostic report sanitizes file paths and excludes secrets`() {
        val error = AppError(
            code = ErrorCode.CAPTURE_INTERRUPTED,
            occurredAtEpochMs = 123456L,
            diagnosticNote = "Failed at /data/user/0/com.drago.dinoai/cache/tmp",
        )
        val report = error.toSafeDiagnosticReport(
            appVersion = "1.0",
            androidApiLevel = 36,
            engineState = EngineState.ERROR,
            controlMode = ControlMode.MANUAL_ASSIST,
        )
        assertTrue(report.contains("DD-E008"))
        assertFalse(report.contains("/data/user/0"))
        assertTrue(report.contains("[path]"))
    }

    @Test
    fun `canRunAssistedGestures requires both setting enabled and live binding`() {
        val enabledOnly = PermissionSnapshot(
            chromeInstalled = true,
            accessibilityEnabled = true,
            accessibilityConnected = false,
            serviceAvailable = true,
        )
        assertFalse(enabledOnly.canRunAssistedGestures)

        val fullyReady = enabledOnly.copy(accessibilityConnected = true)
        assertTrue(fullyReady.canRunAssistedGestures)
    }
}
