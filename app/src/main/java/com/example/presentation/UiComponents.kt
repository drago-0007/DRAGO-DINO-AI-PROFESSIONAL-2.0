package com.example.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.AppError
import com.example.domain.EngineState
import com.example.domain.ErrorCode
import com.example.ui.theme.LocalDragoSemanticColors
import com.example.ui.theme.LocalDragoSpacing

@Composable
fun LabCard(
    modifier: Modifier = Modifier,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier.padding(LocalDragoSpacing.current.lg),
            verticalArrangement = Arrangement.spacedBy(LocalDragoSpacing.current.sm),
            content = content,
        )
    }
}

@Composable
fun StatusPill(
    label: String,
    color: Color,
    containerColor: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = containerColor,
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color),
            )
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = color,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

data class StatusVisual(
    val labelRes: Int,
    val color: Color,
    val containerColor: Color,
    val icon: ImageVector,
)

@Composable
fun engineStatusVisual(
    state: EngineState,
    chromeInstalled: Boolean,
    lastSessionStopped: Boolean = false,
): StatusVisual {
    val sem = LocalDragoSemanticColors.current
    return when {
        state == EngineState.ERROR -> StatusVisual(
            R.string.status_error,
            sem.danger,
            sem.dangerContainer,
            Icons.Outlined.ErrorOutline,
        )
        state == EngineState.STOPPING -> StatusVisual(
            R.string.status_stopping,
            sem.danger,
            sem.dangerContainer,
            Icons.Outlined.StopCircle,
        )
        state == EngineState.IDLE && lastSessionStopped -> StatusVisual(
            R.string.status_stopped,
            sem.neutral,
            MaterialTheme.colorScheme.surfaceContainerHighest,
            Icons.Outlined.StopCircle,
        )
        state == EngineState.RUNNING -> StatusVisual(
            R.string.status_running,
            sem.ready,
            sem.readyContainer,
            Icons.Outlined.PlayCircle,
        )
        state == EngineState.PAUSED -> StatusVisual(
            R.string.status_paused,
            sem.warning,
            sem.warningContainer,
            Icons.Outlined.PauseCircle,
        )
        state == EngineState.GAME_OVER -> StatusVisual(
            R.string.status_game_over,
            sem.warning,
            sem.warningContainer,
            Icons.Outlined.WarningAmber,
        )
        state == EngineState.WAITING_FOR_CHROME -> StatusVisual(
            R.string.status_waiting_for_chrome,
            sem.warning,
            sem.warningContainer,
            Icons.Outlined.HourglassEmpty,
        )
        state == EngineState.CALIBRATING || state == EngineState.CHECKING_PERMISSIONS -> StatusVisual(
            if (state == EngineState.CALIBRATING) R.string.status_calibrating else R.string.status_checking_permissions,
            sem.info,
            sem.infoContainer,
            Icons.Outlined.HourglassEmpty,
        )
        state == EngineState.READY -> StatusVisual(
            R.string.status_ready,
            sem.ready,
            sem.readyContainer,
            Icons.Outlined.CheckCircle,
        )
        !chromeInstalled -> StatusVisual(
            R.string.status_chrome_not_detected,
            sem.warning,
            sem.warningContainer,
            Icons.Outlined.WarningAmber,
        )
        else -> StatusVisual(
            R.string.status_idle,
            sem.ready,
            sem.readyContainer,
            Icons.Outlined.CheckCircle,
        )
    }
}

@Composable
fun ErrorBanner(
    error: AppError,
    onCopyDiagnostics: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sem = LocalDragoSemanticColors.current
    val (msgRes, nextRes) = errorStrings(error.code)
    LabCard(
        modifier = modifier,
        borderColor = sem.danger.copy(alpha = 0.5f),
        containerColor = sem.dangerContainer,
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = sem.danger,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(msgRes),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = stringResource(nextRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f),
                )
                Text(
                    text = stringResource(R.string.error_code_prefix, error.code.wireCode),
                    style = MaterialTheme.typography.labelSmall,
                    color = sem.danger,
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onCopyDiagnostics,
                modifier = Modifier.testTag("copy_diagnostics_button"),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.control_copy_diagnostics))
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dismiss_error_button"),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
            ) {
                Text(stringResource(R.string.control_dismiss_error))
            }
        }
    }
}

fun errorStrings(code: ErrorCode): Pair<Int, Int> = when (code) {
    ErrorCode.MISSING_PERMISSION -> R.string.error_missing_permission_msg to R.string.error_missing_permission_next
    ErrorCode.PERMISSION_DENIED -> R.string.error_permission_denied_msg to R.string.error_permission_denied_next
    ErrorCode.PERMISSION_REVOKED -> R.string.error_permission_revoked_msg to R.string.error_permission_revoked_next
    ErrorCode.CHROME_UNAVAILABLE -> R.string.error_chrome_unavailable_msg to R.string.error_chrome_unavailable_next
    ErrorCode.GAME_NOT_DETECTED -> R.string.error_game_not_detected_msg to R.string.error_game_not_detected_next
    ErrorCode.CALIBRATION_FAILED -> R.string.error_calibration_failed_msg to R.string.error_calibration_failed_next
    ErrorCode.STALE_FRAME -> R.string.error_stale_frame_msg to R.string.error_stale_frame_next
    ErrorCode.CAPTURE_INTERRUPTED -> R.string.error_capture_interrupted_msg to R.string.error_capture_interrupted_next
    ErrorCode.SERVICE_DISCONNECTED -> R.string.error_service_disconnected_msg to R.string.error_service_disconnected_next
    ErrorCode.UNSUPPORTED_ANDROID -> R.string.error_unsupported_android_msg to R.string.error_unsupported_android_next
    ErrorCode.STORAGE_UNAVAILABLE -> R.string.error_storage_unavailable_msg to R.string.error_storage_unavailable_next
    ErrorCode.DB_MIGRATION_FAILED -> R.string.error_db_migration_msg to R.string.error_db_migration_next
    ErrorCode.LOW_MEMORY -> R.string.error_low_memory_msg to R.string.error_low_memory_next
    ErrorCode.INVALID_CONFIG -> R.string.error_invalid_config_msg to R.string.error_invalid_config_next
    ErrorCode.INTERNAL_ERROR -> R.string.error_internal_msg to R.string.error_internal_next
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.secondary,
        modifier = modifier.padding(top = 4.dp, bottom = 2.dp),
    )
}
