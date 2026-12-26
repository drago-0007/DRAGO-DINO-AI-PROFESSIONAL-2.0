package com.example.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.SessionSettings
import com.example.ui.theme.LocalDragoSemanticColors
import com.example.ui.theme.LocalDragoSpacing
import java.util.Locale
import kotlin.math.roundToLong

@Composable
fun SettingsScreen(
    settings: SessionSettings,
    onSensitivityChange: (Float) -> Unit,
    onAutoRestartChange: (Boolean) -> Unit,
    onForceManualAssistChange: (Boolean) -> Unit,
    onMinCooldownChange: (Long) -> Unit,
    onSoundChange: (Boolean) -> Unit,
    onHapticsChange: (Boolean) -> Unit,
    onReducedMotionChange: (Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onResetSettingsOnly: () -> Unit,
    onReplayOnboarding: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalDragoSpacing.current
    val sem = LocalDragoSemanticColors.current
    var showResetDialog by remember { mutableStateOf(false) }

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
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )

            LabCard {
                SectionHeader(stringResource(R.string.settings_section_detection))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.settings_sensitivity_label),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = String.format(Locale.US, "%.2f", settings.detectionSensitivity),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                Slider(
                    value = settings.detectionSensitivity,
                    onValueChange = onSensitivityChange,
                    valueRange = SessionSettings.MIN_SENSITIVITY..SessionSettings.MAX_SENSITIVITY,
                    modifier = Modifier.testTag("settings_sensitivity_slider"),
                )
                Text(
                    text = stringResource(R.string.settings_sensitivity_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.settings_min_cooldown_label),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = "${settings.minActionCooldownMs} ms",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                Slider(
                    value = settings.minActionCooldownMs.toFloat(),
                    onValueChange = { onMinCooldownChange(it.roundToLong()) },
                    valueRange = SessionSettings.MIN_COOLDOWN_MS.toFloat()..SessionSettings.MAX_COOLDOWN_MS.toFloat(),
                    modifier = Modifier.testTag("settings_cooldown_slider"),
                )
                Text(
                    text = stringResource(R.string.settings_min_cooldown_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingToggleRow(
                    title = stringResource(R.string.settings_auto_restart_label),
                    description = stringResource(R.string.settings_auto_restart_desc),
                    checked = settings.autoRestartEnabled,
                    onCheckedChange = onAutoRestartChange,
                    testTag = "settings_auto_restart_switch",
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingToggleRow(
                    title = stringResource(R.string.settings_manual_assist_label),
                    description = stringResource(R.string.settings_manual_assist_desc),
                    checked = settings.forceManualAssist,
                    onCheckedChange = onForceManualAssistChange,
                    testTag = "settings_manual_assist_switch",
                )
            }

            LabCard {
                SectionHeader(stringResource(R.string.settings_section_feedback))
                SettingToggleRow(
                    title = stringResource(R.string.settings_sound_label),
                    description = stringResource(R.string.settings_sound_desc),
                    checked = settings.soundEnabled,
                    onCheckedChange = onSoundChange,
                    testTag = "settings_sound_switch",
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingToggleRow(
                    title = stringResource(R.string.settings_haptics_label),
                    description = stringResource(R.string.settings_haptics_desc),
                    checked = settings.hapticsEnabled,
                    onCheckedChange = onHapticsChange,
                    testTag = "settings_haptics_switch",
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingToggleRow(
                    title = stringResource(R.string.settings_reduced_motion_label),
                    description = stringResource(R.string.settings_reduced_motion_desc),
                    checked = settings.reducedMotion,
                    onCheckedChange = onReducedMotionChange,
                    testTag = "settings_reduced_motion_switch",
                )
            }

            LabCard {
                SectionHeader(stringResource(R.string.settings_section_permissions))
                Text(
                    text = stringResource(R.string.settings_privacy_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = onOpenAccessibilitySettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("settings_accessibility_button"),
                ) {
                    Text(stringResource(R.string.settings_manage_accessibility))
                }
                OutlinedButton(
                    onClick = onOpenNotificationSettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("settings_notifications_button"),
                ) {
                    Text(stringResource(R.string.settings_manage_notifications))
                }
                OutlinedButton(
                    onClick = onOpenAppInfo,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("settings_app_info_button"),
                ) {
                    Text(stringResource(R.string.settings_manage_app_info))
                }
            }

            LabCard {
                SectionHeader(stringResource(R.string.settings_section_maintenance))
                Text(
                    text = stringResource(R.string.settings_reset_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = { showResetDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("settings_reset_button"),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = sem.warning),
                ) {
                    Text(stringResource(R.string.settings_reset_button))
                }
                TextButton(
                    onClick = onReplayOnboarding,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_replay_onboarding_button"),
                ) {
                    Text(stringResource(R.string.settings_replay_onboarding))
                }
            }
            Spacer(Modifier.height(spacing.sm))
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.settings_reset_confirm_title)) },
            text = { Text(stringResource(R.string.settings_reset_confirm_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showResetDialog = false
                        onResetSettingsOnly()
                    },
                    modifier = Modifier.testTag("settings_reset_confirm_button"),
                ) {
                    Text(stringResource(R.string.settings_reset_confirm_yes))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(stringResource(R.string.history_cancel))
                }
            },
        )
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(text = description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}
