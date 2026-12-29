package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.SessionSettings
import com.example.domain.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.dragoSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "drago_dino_settings",
)

class DataStoreSettingsRepository(
    context: Context,
) : SettingsRepository {

    private val dataStore = context.applicationContext.dragoSettingsDataStore

    override val settings: Flow<SessionSettings> = dataStore.data
        .catch { ex ->
            if (ex is IOException) emit(emptyPreferences()) else throw ex
        }
        .map { prefs -> readAndValidate(prefs) }

    override suspend fun updateSettings(
        transform: (SessionSettings) -> SessionSettings,
    ): Result<SessionSettings> = try {
        var result = SessionSettings()
        dataStore.edit { prefs ->
            val current = readAndValidate(prefs)
            val (validated, _) = transform(current).validated()
            write(prefs, validated)
            result = validated
        }
        Result.success(result)
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

    override suspend fun resetSettingsPreservingOnboarding(): Result<SessionSettings> = try {
        var result = SessionSettings()
        dataStore.edit { prefs ->
            val current = readAndValidate(prefs)
            val reset = SessionSettings(onboardingCompleted = current.onboardingCompleted)
            write(prefs, reset)
            result = reset
        }
        Result.success(result)
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

    private fun readAndValidate(prefs: Preferences): SessionSettings {
        val raw = SessionSettings(
            detectionSensitivity = prefs[KEY_SENSITIVITY] ?: SessionSettings.DEFAULT_SENSITIVITY,
            autoRestartEnabled = prefs[KEY_AUTO_RESTART] ?: false,
            forceManualAssist = prefs[KEY_FORCE_MANUAL] ?: false,
            minActionCooldownMs = prefs[KEY_MIN_COOLDOWN_MS] ?: SessionSettings.DEFAULT_COOLDOWN_MS,
            soundEnabled = prefs[KEY_SOUND_ENABLED] ?: true,
            soundVolume = prefs[KEY_SOUND_VOLUME] ?: SessionSettings.DEFAULT_SOUND_VOLUME,
            hapticsEnabled = prefs[KEY_HAPTICS_ENABLED] ?: true,
            darkTheme = prefs[KEY_DARK_THEME] ?: true,
            showDiagnostics = prefs[KEY_SHOW_DIAGNOSTICS] ?: false,
            floatingShortcutsEnabled = prefs[KEY_FLOATING_SHORTCUTS] ?: true,
            onboardingCompleted = prefs[KEY_ONBOARDING_COMPLETED] ?: false,
        )
        return raw.validated().first
    }

    private fun write(prefs: MutablePreferences, s: SessionSettings) {
        prefs[KEY_SENSITIVITY] = s.detectionSensitivity
        prefs[KEY_AUTO_RESTART] = s.autoRestartEnabled
        prefs[KEY_FORCE_MANUAL] = s.forceManualAssist
        prefs[KEY_MIN_COOLDOWN_MS] = s.minActionCooldownMs
        prefs[KEY_SOUND_ENABLED] = s.soundEnabled
        prefs[KEY_SOUND_VOLUME] = s.soundVolume
        prefs[KEY_HAPTICS_ENABLED] = s.hapticsEnabled
        prefs[KEY_DARK_THEME] = s.darkTheme
        prefs[KEY_SHOW_DIAGNOSTICS] = s.showDiagnostics
        prefs[KEY_FLOATING_SHORTCUTS] = s.floatingShortcutsEnabled
        prefs[KEY_ONBOARDING_COMPLETED] = s.onboardingCompleted
    }

    companion object {
        private val KEY_SENSITIVITY = floatPreferencesKey("detection_sensitivity")
        private val KEY_AUTO_RESTART = booleanPreferencesKey("auto_restart_enabled")
        private val KEY_FORCE_MANUAL = booleanPreferencesKey("force_manual_assist")
        private val KEY_MIN_COOLDOWN_MS = longPreferencesKey("min_action_cooldown_ms")
        private val KEY_SOUND_ENABLED = booleanPreferencesKey("sound_enabled")
        private val KEY_SOUND_VOLUME = intPreferencesKey("sound_volume")
        private val KEY_HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        private val KEY_DARK_THEME = booleanPreferencesKey("dark_theme")
        private val KEY_SHOW_DIAGNOSTICS = booleanPreferencesKey("show_diagnostics")
        private val KEY_FLOATING_SHORTCUTS = booleanPreferencesKey("floating_shortcuts_enabled")
        private val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
    }
}
