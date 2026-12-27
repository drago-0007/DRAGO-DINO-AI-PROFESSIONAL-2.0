package com.example.domain

enum class ErrorCode(val wireCode: String) {
    MISSING_PERMISSION("DD-E001"),
    PERMISSION_DENIED("DD-E002"),
    PERMISSION_REVOKED("DD-E003"),
    CHROME_UNAVAILABLE("DD-E004"),
    GAME_NOT_DETECTED("DD-E005"),
    CALIBRATION_FAILED("DD-E006"),
    STALE_FRAME("DD-E007"),
    CAPTURE_INTERRUPTED("DD-E008"),
    SERVICE_DISCONNECTED("DD-E009"),
    UNSUPPORTED_ANDROID("DD-E010"),
    STORAGE_UNAVAILABLE("DD-E011"),
    DB_MIGRATION_FAILED("DD-E012"),
    LOW_MEMORY("DD-E013"),
    INVALID_CONFIG("DD-E014"),
    INTERNAL_ERROR("DD-E099"),
}

/**
 * Typed error model that never exposes stack traces, file paths, secrets,
 * screenshots, or personal data to the UI or diagnostic clipboard payload.
 */
data class AppError(
    val code: ErrorCode,
    val occurredAtEpochMs: Long = System.currentTimeMillis(),
    val diagnosticNote: String = "",
) {
    fun toSafeDiagnosticReport(
        appVersion: String,
        androidApiLevel: Int,
        engineState: EngineState,
        controlMode: ControlMode,
        snapshot: ControlSnapshot? = null,
    ): String = buildString {
        appendLine("DRAGO DINO AI Diagnostics")
        appendLine("Code: ${code.wireCode} (${code.name})")
        appendLine("Version: $appVersion")
        appendLine("Android API: $androidApiLevel")
        appendLine("State: ${engineState.name}")
        appendLine("Mode: ${controlMode.name}")
        if (snapshot != null) {
            val d = snapshot.diagnostics
            appendLine("Capture active: ${d.captureActive}")
            appendLine("Frames analyzed: ${snapshot.framesAnalyzed}")
            appendLine("Dropped frames: ${d.droppedFrames}")
            appendLine("Processing latency ms: last=${d.lastProcessingMs}, avg=${d.averageProcessingMs}")
            appendLine("Gestures sent: ${snapshot.gesturesSent}")
            val recent = if (d.recentErrorCodes.isEmpty()) "None" else d.recentErrorCodes.joinToString(", ")
            appendLine("Recent errors: $recent")
        }
        appendLine("TimestampMs: $occurredAtEpochMs")
        if (diagnosticNote.isNotBlank()) {
            appendLine("Note: ${sanitizeDiagnosticNote(diagnosticNote)}")
        }
        append("Privacy: No screenshots, frame data, keystore paths, or personal info included.")
    }

    companion object {
        fun sanitizeDiagnosticNote(raw: String): String =
            raw.replace(Regex("[/\\\\][\\w./\\\\-]+"), "[path]")
                .take(140)
                .trim()
    }
}
