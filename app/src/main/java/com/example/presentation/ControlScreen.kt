package com.example.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.ControlMode
import com.example.domain.ControlSnapshot
import com.example.domain.EngineState
import com.example.domain.PermissionSnapshot
import com.example.ui.theme.LocalDragoSemanticColors
import com.example.ui.theme.LocalDragoSpacing
import kotlin.math.roundToInt

@Composable
fun ControlScreen(
    snapshot: ControlSnapshot,
    permissions: PermissionSnapshot,
    onRequestStartSession: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onEmergencyStop: () -> Unit,
    onCopyDiagnostics: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalDragoSpacing.current
    val sem = LocalDragoSemanticColors.current
    val status = engineStatusVisual(snapshot.engineState, permissions.chromeInstalled)
    var showConsentDialog by remember { mutableStateOf(false) }

    val startEnabled = !snapshot.isSessionActive &&
        permissions.chromeInstalled &&
        snapshot.engineState != EngineState.ERROR

    val canPause = snapshot.engineState in setOf(
        EngineState.WAITING_FOR_CHROME,
        EngineState.CALIBRATING,
        EngineState.READY,
        EngineState.RUNNING,
        EngineState.GAME_OVER,
    )
    val canResume = snapshot.engineState == EngineState.PAUSED

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = spacing.lg, vertical = spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.control_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                StatusPill(
                    label = stringResource(status.labelRes),
                    color = status.color,
                    containerColor = status.containerColor,
                    icon = status.icon,
                    modifier = Modifier.testTag("control_status_pill"),
                )
            }

            if (snapshot.activeError != null) {
                ErrorBanner(
                    error = snapshot.activeError,
                    onCopyDiagnostics = onCopyDiagnostics,
                    onDismiss = onDismissError,
                )
            }

            // Always-accessible Emergency Stop control
            Button(
                onClick = onEmergencyStop,
                enabled = snapshot.isSessionActive || snapshot.engineState == EngineState.ERROR,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .testTag("emergency_stop_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = sem.danger,
                    contentColor = MaterialTheme.colorScheme.onError,
                    disabledContainerColor = sem.dangerContainer.copy(alpha = 0.45f),
                    disabledContentColor = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.5f),
                ),
            ) {
                Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.control_emergency_stop),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
            }

            // Primary Start / Pause / Resume controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                Button(
                    onClick = { showConsentDialog = true },
                    enabled = startEnabled,
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                        .testTag("control_start_button"),
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.control_start))
                }

                if (canResume) {
                    OutlinedButton(
                        onClick = onResume,
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .testTag("control_resume_button"),
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.control_resume))
                    }
                } else {
                    OutlinedButton(
                        onClick = onPause,
                        enabled = canPause,
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .testTag("control_pause_button"),
                    ) {
                        Icon(Icons.Outlined.Pause, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.control_pause))
                    }
                }
            }

            // Prerequisite / mode notice
            if (!permissions.chromeInstalled) {
                NoticeCard(
                    text = stringResource(R.string.control_prereq_blocked),
                    isWarning = true,
                )
            } else if (snapshot.controlMode == ControlMode.MANUAL_ASSIST) {
                NoticeCard(
                    text = stringResource(R.string.control_prereq_manual_hint),
                    isWarning = false,
                )
            }

            // Mode & Confidence readout
            LabCard {
                SectionHeader(stringResource(R.string.control_mode_label))
                Text(
                    text = stringResource(
                        if (snapshot.controlMode == ControlMode.ASSISTED_GESTURE) {
                            R.string.control_mode_auto
                        } else {
                            R.string.control_mode_manual
                        },
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (snapshot.controlMode == ControlMode.MANUAL_ASSIST) {
                    Text(
                        text = stringResource(R.string.control_mode_manual_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(vertical = 4.dp),
                )

                val detection = snapshot.lastDetection
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.control_confidence_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (detection != null) {
                            "${(detection.confidence * 100f).roundToInt()}%"
                        } else {
                            stringResource(R.string.control_confidence_unavailable)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (detection != null && detection.gameDetected) sem.ready else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LinearProgressIndicator(
                    progress = { (detection?.confidence ?: 0f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                    color = if (detection?.gameDetected == true) sem.ready else sem.info,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )

                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.control_last_event_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = snapshot.lastEventMessage.ifBlank { stringResource(R.string.control_last_event_none) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("control_last_event_text"),
                )
            }

            // Real Vision Pipeline Telemetry (no fabricated values)
            LabCard {
                SectionHeader(stringResource(R.string.control_vision_telemetry))
                val det = snapshot.lastDetection
                TelemetryRow(
                    label = stringResource(R.string.control_game_detected),
                    value = when {
                        det == null -> stringResource(R.string.control_unknown)
                        det.gameDetected -> stringResource(R.string.control_yes)
                        else -> stringResource(R.string.control_no)
                    },
                )
                TelemetryRow(
                    label = stringResource(R.string.control_dino_detected),
                    value = when {
                        det == null -> stringResource(R.string.control_unknown)
                        det.dinosaurDetected -> stringResource(R.string.control_yes)
                        else -> stringResource(R.string.control_no)
                    },
                )
                TelemetryRow(
                    label = stringResource(R.string.control_obstacles),
                    value = det?.obstacleCandidates?.size?.toString() ?: "—",
                )
                TelemetryRow(
                    label = stringResource(R.string.control_frames_analyzed),
                    value = snapshot.framesAnalyzed.toString(),
                )
                TelemetryRow(
                    label = stringResource(R.string.control_gestures_sent),
                    value = snapshot.gesturesSent.toString(),
                )
                if (det != null) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                    Text(
                        text = stringResource(R.string.control_diag_reason_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = det.diagnosticReason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            if (snapshot.manualJumpHintActive) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = sem.infoContainer,
                    border = BorderStroke(1.dp, sem.info),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.control_action_jump_now),
                        style = MaterialTheme.typography.titleMedium,
                        color = sem.info,
                        modifier = Modifier.padding(spacing.lg),
                    )
                }
            }

            OutlinedButton(
                onClick = onCopyDiagnostics,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("control_copy_diagnostics_button"),
            ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.control_copy_diagnostics))
            }
        }
    }

    if (showConsentDialog) {
        AlertDialog(
            onDismissRequest = { showConsentDialog = false },
            title = { Text(stringResource(R.string.control_consent_title)) },
            text = { Text(stringResource(R.string.control_consent_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showConsentDialog = false
                        onRequestStartSession()
                    },
                    modifier = Modifier.testTag("consent_confirm_button"),
                ) {
                    Text(stringResource(R.string.control_consent_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showConsentDialog = false },
                    modifier = Modifier.testTag("consent_cancel_button"),
                ) {
                    Text(stringResource(R.string.control_consent_cancel))
                }
            },
        )
    }
}

@Composable
private fun NoticeCard(text: String, isWarning: Boolean) {
    val sem = LocalDragoSemanticColors.current
    val accent = if (isWarning) sem.warning else sem.info
    val bg = if (isWarning) sem.warningContainer else sem.infoContainer
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = bg,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (isWarning) Icons.Outlined.WarningAmber else Icons.Outlined.Info,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun TelemetryRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
