package com.example.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.ScreenShare
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.domain.ControlSnapshot
import com.example.domain.PermissionSnapshot
import com.example.ui.theme.LocalDragoSemanticColors
import com.example.ui.theme.LocalDragoSpacing

@Composable
fun HomeScreen(
    snapshot: ControlSnapshot,
    permissions: PermissionSnapshot,
    onOpenControl: () -> Unit,
    onEmergencyStop: () -> Unit,
    onOpenChrome: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onCopyDiagnostics: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalDragoSpacing.current
    val sem = LocalDragoSemanticColors.current
    val status = engineStatusVisual(snapshot.engineState, permissions.chromeInstalled)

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
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = stringResource(R.string.app_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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

            val previewPainter = if (LocalInspectionMode.current) {
                painterResource(R.drawable.img_lab_banner)
            } else {
                null
            }
            Surface(
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
            ) {
                AsyncImage(
                    model = R.drawable.img_lab_banner,
                    contentDescription = stringResource(R.string.home_hero_cd),
                    placeholder = previewPainter,
                    error = previewPainter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(2.2f),
                )
            }

            // One clear primary action depending on live state
            if (snapshot.isSessionActive) {
                Button(
                    onClick = onEmergencyStop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("home_primary_stop_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = sem.danger,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.home_primary_stop))
                }
            } else {
                Button(
                    onClick = onOpenControl,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("home_primary_action_button"),
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(
                            if (permissions.chromeInstalled) R.string.home_primary_open_control
                            else R.string.home_primary_install_chrome,
                        ),
                    )
                }
            }

            // Compact system readiness summary
            LabCard {
                SectionHeader(stringResource(R.string.home_summary_title))
                ReadinessRow(
                    icon = Icons.Outlined.OpenInBrowser,
                    title = stringResource(R.string.home_perm_chrome),
                    statusText = stringResource(
                        if (permissions.chromeInstalled) R.string.home_state_installed else R.string.home_state_missing,
                    ),
                    positive = permissions.chromeInstalled,
                    actionLabel = if (permissions.chromeInstalled) stringResource(R.string.home_open_chrome_button) else null,
                    onAction = onOpenChrome,
                    actionTag = "home_open_chrome_button",
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ReadinessRow(
                    icon = Icons.Outlined.AccessibilityNew,
                    title = stringResource(R.string.home_perm_accessibility),
                    statusText = stringResource(
                        if (permissions.accessibilityEnabled) R.string.home_state_enabled else R.string.home_state_disabled,
                    ),
                    positive = permissions.accessibilityEnabled,
                    actionLabel = if (!permissions.accessibilityEnabled) stringResource(R.string.home_enable_accessibility) else null,
                    onAction = onOpenAccessibilitySettings,
                    actionTag = "home_enable_accessibility_button",
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ReadinessRow(
                    icon = Icons.Outlined.ScreenShare,
                    title = stringResource(R.string.home_perm_projection),
                    statusText = stringResource(
                        if (permissions.projectionActive) R.string.home_state_active else R.string.home_state_per_session,
                    ),
                    positive = permissions.projectionActive,
                    actionLabel = null,
                    onAction = {},
                    actionTag = "",
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ReadinessRow(
                    icon = Icons.Outlined.Notifications,
                    title = stringResource(R.string.home_perm_notifications),
                    statusText = stringResource(
                        if (permissions.notificationGranted) R.string.home_state_granted else R.string.home_state_optional_off,
                    ),
                    positive = permissions.notificationGranted,
                    actionLabel = if (!permissions.notificationGranted) stringResource(R.string.home_allow_notifications) else null,
                    onAction = onRequestNotificationPermission,
                    actionTag = "home_allow_notifications_button",
                )
            }

            // Chrome Dino launch guide
            LabCard {
                SectionHeader(stringResource(R.string.home_guide_title))
                Text(
                    text = stringResource(R.string.home_guide_step_1),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.home_guide_step_2),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.home_guide_step_3),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (permissions.chromeInstalled) {
                    Spacer(Modifier.height(2.dp))
                    OutlinedButton(
                        onClick = onOpenChrome,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("guide_open_chrome_button"),
                    ) {
                        Icon(Icons.Outlined.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.home_open_chrome_button))
                    }
                }
            }

            Text(
                text = stringResource(R.string.home_disclaimer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = spacing.sm),
            )
        }
    }
}

@Composable
private fun ReadinessRow(
    icon: ImageVector,
    title: String,
    statusText: String,
    positive: Boolean,
    actionLabel: String?,
    onAction: () -> Unit,
    actionTag: String,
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
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = if (positive) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = if (positive) sem.ready else sem.warning,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (positive) sem.ready else sem.warning,
                    )
                }
            }
        }
        if (actionLabel != null) {
            TextButton(
                onClick = onAction,
                modifier = Modifier.testTag(actionTag),
            ) {
                Text(actionLabel)
            }
        }
    }
}
