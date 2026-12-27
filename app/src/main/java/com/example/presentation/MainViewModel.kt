package com.example.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.domain.ControlSnapshot
import com.example.domain.PermissionSnapshot
import com.example.domain.SessionRecord
import com.example.domain.SessionRepository
import com.example.domain.SessionSettings
import com.example.domain.SettingsRepository
import com.example.platform.ChromePermissionProvider
import com.example.platform.DinoSessionCoordinator
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface HistoryUiState {
    data object Loading : HistoryUiState
    data class Success(val sessions: List<SessionRecord>) : HistoryUiState
    data class Error(val message: String) : HistoryUiState
}

sealed interface UiMessage {
    data object HistoryCleared : UiMessage
    data class HistoryClearFailed(val detail: String?) : UiMessage
    data object SettingsReset : UiMessage
    data class SettingsSaveFailed(val detail: String?) : UiMessage
}

class MainViewModel(
    val coordinator: DinoSessionCoordinator,
    private val sessionRepository: SessionRepository,
    private val settingsRepository: SettingsRepository,
    val permissionProvider: ChromePermissionProvider,
) : ViewModel() {

    val controlSnapshot: StateFlow<ControlSnapshot> = coordinator.snapshot

    val settings: StateFlow<SessionSettings> = settingsRepository.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SessionSettings(),
    )

    private val _settingsLoaded = MutableStateFlow(false)
    val settingsLoaded: StateFlow<Boolean> = _settingsLoaded.asStateFlow()

    private val _permissions = MutableStateFlow(permissionProvider.snapshot(projectionActive = false))
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _uiMessages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 8)
    val uiMessages: SharedFlow<UiMessage> = _uiMessages.asSharedFlow()

    private var historyJob: Job? = null

    private val _historyState = MutableStateFlow<HistoryUiState>(HistoryUiState.Loading)
    val historyState: StateFlow<HistoryUiState> = _historyState.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect {
                _settingsLoaded.value = true
                coordinator.refreshControlMode()
            }
        }
        observeHistory()
        refreshPermissions()
    }

    fun observeHistory() {
        historyJob?.cancel()
        historyJob = viewModelScope.launch {
            _historyState.value = HistoryUiState.Loading
            sessionRepository.observeSessions()
                .map { result ->
                    result.fold(
                        onSuccess = { HistoryUiState.Success(it) },
                        onFailure = { HistoryUiState.Error(it.message ?: "Storage error") },
                    )
                }
                .catch { ex ->
                    emit(HistoryUiState.Error(ex.message ?: "Storage unavailable"))
                }
                .collect { state ->
                    _historyState.value = state
                }
        }
    }

    fun refreshPermissions() {
        _permissions.value = permissionProvider.snapshot(
            projectionActive = coordinator.isCaptureActive(),
        )
        coordinator.refreshControlMode()
    }

    private fun applySettingUpdate(transform: (SessionSettings) -> SessionSettings) {
        viewModelScope.launch {
            val result = settingsRepository.updateSettings(transform)
            if (result.isFailure) {
                _uiMessages.tryEmit(UiMessage.SettingsSaveFailed(result.exceptionOrNull()?.message))
            }
        }
    }

    fun completeOnboarding() = applySettingUpdate { it.copy(onboardingCompleted = true) }

    fun replayOnboarding() = applySettingUpdate { it.copy(onboardingCompleted = false) }

    fun updateSensitivity(value: Float) = applySettingUpdate { it.copy(detectionSensitivity = value) }

    fun updateAutoRestart(enabled: Boolean) = applySettingUpdate { it.copy(autoRestartEnabled = enabled) }

    fun updateForceManualAssist(enabled: Boolean) = applySettingUpdate { it.copy(forceManualAssist = enabled) }

    fun updateMinCooldownMs(ms: Long) = applySettingUpdate { it.copy(minActionCooldownMs = ms) }

    fun updateSoundEnabled(enabled: Boolean) = applySettingUpdate { it.copy(soundEnabled = enabled) }

    fun updateSoundVolume(volume: Int) = applySettingUpdate { it.copy(soundVolume = volume) }

    fun updateHapticsEnabled(enabled: Boolean) = applySettingUpdate { it.copy(hapticsEnabled = enabled) }

    fun updateDarkTheme(enabled: Boolean) = applySettingUpdate { it.copy(darkTheme = enabled) }

    fun updateShowDiagnostics(enabled: Boolean) = applySettingUpdate { it.copy(showDiagnostics = enabled) }

    fun updateFloatingShortcutsEnabled(enabled: Boolean) =
        applySettingUpdate { it.copy(floatingShortcutsEnabled = enabled) }

    fun resetSettingsOnly() {
        viewModelScope.launch {
            val result = settingsRepository.resetSettingsPreservingOnboarding()
            if (result.isSuccess) {
                _uiMessages.tryEmit(UiMessage.SettingsReset)
            } else {
                _uiMessages.tryEmit(UiMessage.SettingsSaveFailed(result.exceptionOrNull()?.message))
            }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            val result = sessionRepository.clearAllSessions()
            if (result.isSuccess) {
                _uiMessages.tryEmit(UiMessage.HistoryCleared)
            } else {
                val msg = result.exceptionOrNull()?.message ?: "Could not clear history"
                _historyState.value = HistoryUiState.Error(msg)
                _uiMessages.tryEmit(UiMessage.HistoryClearFailed(msg))
            }
        }
    }

    fun dismissError() = coordinator.dismissError()

    class Factory(
        private val coordinator: DinoSessionCoordinator,
        private val sessionRepository: SessionRepository,
        private val settingsRepository: SettingsRepository,
        private val permissionProvider: ChromePermissionProvider,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(
                coordinator = coordinator,
                sessionRepository = sessionRepository,
                settingsRepository = settingsRepository,
                permissionProvider = permissionProvider,
            ) as T
        }
    }
}
