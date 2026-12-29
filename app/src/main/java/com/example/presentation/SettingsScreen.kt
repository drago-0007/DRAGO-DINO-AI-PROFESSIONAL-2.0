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
import com.example.BuildConfig
import com.example.R
import com.example.domain.SessionSettings
import com.example.ui.theme.LocalDragoSemanticColors
import com.example.ui.theme.LocalDragoSpacing
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private enum class SettingsInfoDialog { NONE, PRIVACY, HELP, ABOUT }

@Composable
fun SettingsScreen(
    settings: SessionSettings,
    onSensitivityChange: (Float) -> Unit,
    onAutoRestartChange: (Boolean) -> Unit,
    onForceManualAssistChange: (Boolean) -> Unit,
    onMinCooldownChange: (Long) -> Unit,
    onSoundChange: (Boolean) -> Unit,
    onSoundVolumeChange: (Int) -> Unit,
    onHapticsChange: (Boolean) -> Unit,
    onDarkThemeChange: (Boolean) -> Unit,
    onShowDiagnosticsChange: (Boolean) -> Unit,
    onFloatingShortcutsChange: (Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onClearHistory: () -> Unit,
    onResetSettingsOnly: () -> Unit,
    onReplayOnboarding: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalDragoSpacing.current
    val sem = LocalDragoSemanticColors.current
    var showResetDialog by remember { mutableStateOf(false) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var infoDialog by remember { mutableStateOf(SettingsInfoDialog.NONE) }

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
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )

            LabCard {
                SectionHeader("Automation & Safety")
                SliderHeader(
                    label = stringResource(R.string.settings_sensitivity_label),
                    valueText = String.format(Locale.US, "%.2f", settings.detectionSensitivity),
                )
                Slider(
                    value = settings.detectionSensitivity,
                    onValueChange = onSensitivityChange,
                    valueRange = SessionSettings.MIN_SENSITIVITY..SessionSettings.MAX_SENSITIVITY,
                    modifier = Modifier.testTag("settings_sensitivity_slider"),
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SliderHeader(
                    label = stringResource(R.string.settings_min_cooldown_label),
                    valueText = "${settings.minActionCooldownMs} ms",
                )
                Slider(
                    value = settings.minActionCooldownMs.toFloat(),
                    onValueChange = { onMinCooldownChange(it.roundToLong()) },
                    valueRange = SessionSettings.MIN_COOLDOWN_MS.toFloat()..SessionSettings.MAX_COOLDOWN_MS.toFloat(),
                    modifier = Modifier.testTag("settings_cooldown_slider"),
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
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingToggleRow(
                    title = stringResource(R.string.settings_floating_shortcuts_title),
                    description = stringResource(R.string.settings_floating_shortcuts_desc),
                    checked = settings.floatingShortcutsEnabled,
                    onCheckedChange = onFloatingShortcutsChange,
                    testTag = "settings_floating_shortcuts_switch",
                )
            }

            LabCard {
                SectionHeader("Audio, Haptics & Appearance")
                SettingToggleRow(
                    title = stringResource(R.string.settings_sound_label),
                    description = stringResource(R.string.settings_sound_desc),
                    checked = settings.soundEnabled,
                    onCheckedChange = onSoundChange,
                    testTag = "settings_sound_switch",
                )
                if (settings.soundEnabled) {
                    SliderHeader(label = "Sound volume", valueText = "${settings.soundVolume}%")
                    Slider(
                        value = settings.soundVolume.toFloat(),
                        onValueChange = { onSoundVolumeChange(it.roundToInt()) },
                        valueRange = 0f..100f,
                        modifier = Modifier.testTag("settings_volume_slider"),
                    )
                }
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
                    title = "Dark theme",
                    description = "Use dark charcoal hacker-lab theme (recommended for low glare).",
                    checked = settings.darkTheme,
                    onCheckedChange = onDarkThemeChange,
                    testTag = "settings_dark_theme_switch",
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingToggleRow(
                    title = "Show diagnostics on Home",
                    description = "Display latency, dropped frames, and error codes when needed.",
                    checked = settings.showDiagnostics,
                    onCheckedChange = onShowDiagnosticsChange,
                    testTag = "settings_diagnostics_switch",
                )
            }

            LabCard {
                SectionHeader("Setup & Data")
                OutlinedButton(
                    onClick = onOpenAccessibilitySettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("settings_accessibility_button"),
                ) {
                    Text("Accessibility Setup")
                }
                OutlinedButton(
                    onClick = { showClearHistoryDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("settings_clear_history_button"),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = sem.danger),
                ) {
                    Text(stringResource(R.string.history_clear))
                }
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
            }

            LabCard {
                SectionHeader("Information")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    TextButton(onClick = { infoDialog = SettingsInfoDialog.PRIVACY }, modifier = Modifier.weight(1f)) {
                        Text("Privacy", maxLines = 1)
                    }
                    TextButton(onClick = { infoDialog = SettingsInfoDialog.HELP }, modifier = Modifier.weight(1f)) {
                        Text("Help", maxLines = 1)
                    }
                    TextButton(onClick = { infoDialog = SettingsInfoDialog.ABOUT }, modifier = Modifier.weight(1f)) {
                        Text("About", maxLines = 1)
                    }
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
                Button(onClick = { showResetDialog = false; onResetSettingsOnly() }) {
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

    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            title = { Text(stringResource(R.string.history_clear_confirm_title)) },
            text = { Text(stringResource(R.string.history_clear_confirm_body)) },
            confirmButton = {
                Button(
                    onClick = { showClearHistoryDialog = false; onClearHistory() },
                    colors = ButtonDefaults.buttonColors(containerColor = sem.danger),
                ) {
                    Text(stringResource(R.string.history_clear_confirm_yes))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) {
                    Text(stringResource(R.string.history_cancel))
                }
            },
        )
    }

    when (infoDialog) {
        SettingsInfoDialog.PRIVACY -> AlertDialog(
            onDismissRequest = { infoDialog = SettingsInfoDialog.NONE },
            title = { Text(stringResource(R.string.about_privacy_title)) },
            text = {
                Text(
                    "${stringResource(R.string.about_privacy_body)}\n\n" +
                        stringResource(R.string.about_play_protect_body),
                )
            },
            confirmButton = { TextButton(onClick = { infoDialog = SettingsInfoDialog.NONE }) { Text("Close") } },
        )
        SettingsInfoDialog.HELP -> AlertDialog(
            onDismissRequest = { infoDialog = SettingsInfoDialog.NONE },
            title = { Text(stringResource(R.string.home_guide_title)) },
            text = {
                Text(
                    "${stringResource(R.string.home_guide_step_1)}\n\n" +
                        "${stringResource(R.string.home_guide_step_2)}\n\n" +
                        stringResource(R.string.home_guide_step_3),
                )
            },
            dismissButton = {
                TextButton(onClick = { infoDialog = SettingsInfoDialog.NONE; onReplayOnboarding() }) {
                    Text("Replay Guide")
                }
            },
            confirmButton = { TextButton(onClick = { infoDialog = SettingsInfoDialog.NONE }) { Text("Close") } },
        )
        SettingsInfoDialog.ABOUT -> AlertDialog(
            onDismissRequest = { infoDialog = SettingsInfoDialog.NONE },
            title = { Text(stringResource(R.string.about_title)) },
            text = {
                Text(
                    "Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
                        "Package: ${BuildConfig.APPLICATION_ID}\n" +
                        "Build: ${BuildConfig.BUILD_TYPE}\n" +
                        "SDK: compile 37 / target 37 / min 24\n\n" +
                        "${stringResource(R.string.about_separate_body)}\n\n" +
                        stringResource(R.string.about_limitations_body),
                )
            },
            confirmButton = { TextButton(onClick = { infoDialog = SettingsInfoDialog.NONE }) { Text("Close") } },
        )
        SettingsInfoDialog.NONE -> Unit
    }
}

@Composable
private fun SliderHeader(label: String, valueText: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = MaterialTheme.typography.titleSmall)
        Text(text = valueText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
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
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.testTag(testTag))
    }
}
