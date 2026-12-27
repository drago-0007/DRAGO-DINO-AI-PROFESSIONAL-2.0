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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.OpenInBrowser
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
import com.example.domain.DinoAction
import com.example.domain.EngineState
import com.example.domain.PermissionSnapshot
import com.example.ui.theme.LocalDragoSemanticColors
import com.example.ui.theme.LocalDragoSpacing
import kotlin.math.roundToInt

/**
 * Simplified unified Home screen:
 * - Branding & live status pill
 * - Error recovery banner (only when needed)
 * - State-valid session controls (Start OR Pause/Resume + Stop + Emergency Stop)
 * - Live Calibration & Detection status (when active)
 * - Smart Setup Checker checklist
 * - Optional Diagnostics panel (only when enabled in Settings)
 */
@Composable
fun HomeScreen(
    snapshot: ControlSnapshot,
    permissions: PermissionSnapshot,
    showDiagnostics: Boolean,
    floatingShortcutsEnabled: Boolean,
    accessibilityDisconnectReason: String?,
    overlayAttached: Boolean,
    overlayError: String?,
    onRequestStartSession: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onEmergencyStop: () -> Unit,
    onOpenChrome: () -> Unit,
    onCopyDinoUrl: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onCopyDiagnostics: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalDragoSpacing.current
    val sem = LocalDragoSemanticColors.current
    val status = engineStatusVisual(
        state = snapshot.engineState,
        chromeInstalled = permissions.chromeInstalled,
        lastSessionStopped = snapshot.lastSessionStopped,
    )
    var showConsentDialog by remember { mutableStateOf(false) }

    val startEnabled = !snapshot.isSessionActive &&
        permissions.chromeInstalled &&
        permissions.androidApiSupported &&
        permissions.supportedScreenLayout &&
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
                .widthIn(max = 620.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            // Branding + Live status pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = if (snapshot.controlMode == ControlMode.ASSISTED_GESTURE) {
                            stringResource(R.string.control_mode_auto)
                        } else {
                            stringResource(R.string.control_mode_manual)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                StatusPill(
                    label = stringResource(status.labelRes),
                    color = status.color,
                    containerColor = status.containerColor,
                    icon = status.icon,
                    modifier = Modifier.testTag("home_status_pill"),
                )
            }

            if (snapshot.activeError != null) {
                ErrorBanner(
                    error = snapshot.activeError,
                    onCopyDiagnostics = onCopyDiagnostics,
                    onDismiss = onDismissError,
                )
            }

            // State-valid controls only (no dead or duplicate buttons)
            LabCard(borderColor = MaterialTheme.colorScheme.outline) {
                if (!snapshot.isSessionActive) {
                    Button(
                        onClick = { showConsentDialog = true },
                        enabled = startEnabled,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("home_start_button"),
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(
                                if (permissions.chromeInstalled) R.string.control_start
                                else R.string.home_primary_install_chrome,
                            ),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (!permissions.accessibilityEnabled && permissions.chromeInstalled) {
                        Text(
                            text = stringResource(R.string.control_prereq_manual_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (snapshot.lastStopWasEmergency) {
                        Text(
                            text = stringResource(R.string.home_emergency_stopped_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = sem.warning,
                            modifier = Modifier.testTag("home_emergency_stopped_note"),
                        )
                    }
                    if (permissions.chromeInstalled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                        ) {
                            OutlinedButton(
                                onClick = onOpenChrome,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("home_open_chrome_button"),
                            ) {
                                Icon(Icons.Outlined.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.home_open_chrome_button))
                            }
                            OutlinedButton(
                                onClick = onCopyDinoUrl,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("home_copy_dino_url_button"),
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.home_copy_dino_url_button))
                            }
                        }
                    }
                } else {
                    Button(
                        onClick = onEmergencyStop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("emergency_stop_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = sem.danger,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) {
                        Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.control_emergency_stop), fontWeight = FontWeight.Bold)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        if (canResume) {
                            Button(
                                onClick = onResume,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("control_resume_button"),
                            ) {
                                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.control_resume))
                            }
                        } else if (canPause) {
                            OutlinedButton(
                                onClick = onPause,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("control_pause_button"),
                            ) {
                                Icon(Icons.Outlined.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.control_pause))
                            }
                        }
                        OutlinedButton(
                            onClick = onStop,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("control_stop_button"),
                        ) {
                            Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.control_stop))
                        }
                    }
                }

                // Live Gameplay & Calibration Status
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val det = snapshot.lastDetection
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.control_confidence_label),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (det != null) "${(det.confidence * 100f).roundToInt()}%" else "—",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (det?.gameDetected == true) sem.ready else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LinearProgressIndicator(
                    progress = { (det?.confidence ?: 0f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp),
                    color = if (det?.gameDetected == true) sem.ready else sem.info,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )
                Text(
                    text = snapshot.lastEventMessage.ifBlank { stringResource(R.string.control_last_event_none) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("home_last_event_text"),
                )

                if (snapshot.isSessionActive) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        MiniBadge("Dino", snapshot.calibration.dinoDetected)
                        MiniBadge("Ground", snapshot.calibration.groundLineDetected)
                        MiniBadge("Layout", snapshot.calibration.supportedLayout)
                        MiniBadge("Ready", snapshot.calibration.isReady)
                    }
                }
            }

            if (snapshot.manualCueAction != DinoAction.NONE) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = sem.infoContainer,
                    border = BorderStroke(1.dp, sem.info),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Manual-Assist Cue: ${snapshot.manualCueAction.name}",
                        style = MaterialTheme.typography.titleMedium,
                        color = sem.info,
                        modifier = Modifier.padding(spacing.md),
                    )
                }
            }

            // Smart Setup Checker
            LabCard {
                SectionHeader("Smart Setup Checker")
                SetupRow("Google Chrome (chrome://dino)", permissions.chromeInstalled, null, {})
                val a11ySubtitle = if (permissions.accessibilityEnabled && !permissions.accessibilityConnected) {
                    stringResource(R.string.home_accessibility_setting_only_hint)
                } else {
                    null
                }
                SetupRow(
                    label = "Accessibility gestures",
                    ok = permissions.accessibilityConnected,
                    actionLabel = if (!permissions.accessibilityConnected) stringResource(R.string.home_enable_accessibility) else null,
                    onAction = onOpenAccessibilitySettings,
                    subtitle = a11ySubtitle,
                )
                val shortcutsActive = permissions.accessibilityConnected &&
                    floatingShortcutsEnabled &&
                    overlayAttached &&
                    overlayError.isNullOrBlank()
                val shortcutSubtitle = when {
                    shortcutsActive -> stringResource(R.string.shortcut_status_active)
                    !floatingShortcutsEnabled -> stringResource(R.string.shortcut_status_disabled)
                    !permissions.accessibilityConnected && !accessibilityDisconnectReason.isNullOrBlank() ->
                        stringResource(R.string.shortcut_status_disconnect_reason, accessibilityDisconnectReason)
                    !permissions.accessibilityConnected -> stringResource(R.string.shortcut_status_disconnected)
                    !overlayError.isNullOrBlank() -> stringResource(R.string.shortcut_status_overlay_error, overlayError)
                    else -> stringResource(R.string.shortcut_status_overlay_waiting)
                }
                SetupRow(
                    label = stringResource(R.string.shortcut_status_label),
                    ok = shortcutsActive,
                    actionLabel = if (!permissions.accessibilityConnected && floatingShortcutsEnabled) {
                        stringResource(R.string.home_enable_accessibility)
                    } else {
                        null
                    },
                    onAction = onOpenAccessibilitySettings,
                    subtitle = shortcutSubtitle,
                )
                SetupRow(
                    "Session notifications",
                    permissions.notificationGranted,
                    if (!permissions.notificationGranted) stringResource(R.string.home_allow_notifications) else null,
                    onRequestNotificationPermission,
                )
                SetupRow("Screen capture", permissions.projectionActive, null, {})
                SetupRow("Android & layout compatible", permissions.androidApiSupported && permissions.supportedScreenLayout, null, {})
            }

            // Optional Diagnostics (hidden by default to keep UI uncluttered)
            if (showDiagnostics) {
                LabCard {
                    SectionHeader("Diagnostics")
                    val d = snapshot.diagnostics
                    DiagRow("Processing latency", "${d.lastProcessingMs} ms (avg ${d.averageProcessingMs} ms)")
                    DiagRow("Frames analyzed / dropped", "${snapshot.framesAnalyzed} / ${d.droppedFrames}")
                    DiagRow("Gestures sent", snapshot.gesturesSent.toString())
                    DiagRow("Capture active", if (d.captureActive) "Yes" else "No")
                    DiagRow("Recent errors", d.recentErrorCodes.joinToString(", ").ifBlank { "None" })
                    OutlinedButton(
                        onClick = onCopyDiagnostics,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("diagnostics_panel_copy_button"),
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.control_copy_diagnostics))
                    }
                }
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
private fun MiniBadge(label: String, ok: Boolean) {
    val sem = LocalDragoSemanticColors.current
    val color = if (ok) sem.ready else sem.neutral
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(13.dp),
        )
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
private fun SetupRow(
    label: String,
    ok: Boolean,
    actionLabel: String?,
    onAction: () -> Unit,
    subtitle: String? = null,
) {
    val sem = LocalDragoSemanticColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = if (ok) sem.ready else sem.warning,
                modifier = Modifier.size(18.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else sem.warning,
                    )
                }
            }
        }
        if (actionLabel != null) {
            TextButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = value, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
    }
}
