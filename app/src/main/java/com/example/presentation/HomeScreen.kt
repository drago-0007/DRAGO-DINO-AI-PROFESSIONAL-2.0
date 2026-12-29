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
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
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
import com.example.core.ControlMode
import com.example.core.ControlSnapshot
import com.example.core.DinoAction
import com.example.core.EngineState
import com.example.core.PermissionSnapshot
import com.example.ui.theme.LocalDragoSemanticColors
import com.example.ui.theme.LocalDragoSpacing
import kotlin.math.roundToInt

/**
 * Simplified unified Home screen delegating setup checklist and diagnostics
 * panels to [HomeStatusCards.kt] so each composable file stays focused.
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

            SetupCheckerCard(
                permissions = permissions,
                floatingShortcutsEnabled = floatingShortcutsEnabled,
                accessibilityDisconnectReason = accessibilityDisconnectReason,
                overlayAttached = overlayAttached,
                overlayError = overlayError,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                onRequestNotificationPermission = onRequestNotificationPermission,
            )

            if (showDiagnostics) {
                DiagnosticsCard(
                    snapshot = snapshot,
                    onCopyDiagnostics = onCopyDiagnostics,
                )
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
