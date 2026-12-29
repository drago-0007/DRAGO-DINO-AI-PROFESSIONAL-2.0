package com.example.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ControlSnapshot
import com.example.core.PermissionSnapshot
import com.example.ui.theme.LocalDragoSemanticColors

@Composable
internal fun SetupCheckerCard(
    permissions: PermissionSnapshot,
    floatingShortcutsEnabled: Boolean,
    accessibilityDisconnectReason: String?,
    overlayAttached: Boolean,
    overlayError: String?,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
) {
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
        SetupRow(
            "Android & layout compatible",
            permissions.androidApiSupported && permissions.supportedScreenLayout,
            null,
            {},
        )
    }
}

@Composable
internal fun DiagnosticsCard(
    snapshot: ControlSnapshot,
    onCopyDiagnostics: () -> Unit,
) {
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

@Composable
internal fun MiniBadge(label: String, ok: Boolean) {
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
