package com.heartratemonitor.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.heartratemonitor.data.pref.PreferencesManager
import com.heartratemonitor.data.sync.SyncRepository
import com.heartratemonitor.util.ThresholdValidator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Settings-only ViewModel. Does not subscribe to 1Hz heart-rate samples.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val preferencesManager: PreferencesManager,
    private val syncRepository: SyncRepository
) : ViewModel() {

    val highThreshold: StateFlow<Int> = preferencesManager.highThresholdFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_HIGH_THRESHOLD
    )
    val lowThreshold: StateFlow<Int> = preferencesManager.lowThresholdFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_LOW_THRESHOLD
    )
    val themeColor: StateFlow<String> = preferencesManager.themeColorFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_THEME_COLOR
    )
    val timerSoundUri: StateFlow<String?> = preferencesManager.timerSoundUriFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, null
    )
    val siliconFlowApiKey: StateFlow<String?> = preferencesManager.siliconFlowApiKeyFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, null
    )
    val syncToken: StateFlow<String?> = preferencesManager.syncTokenFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, null
    )
    val heartbeatSoundEnabled: StateFlow<Boolean> = preferencesManager.heartbeatSoundEnabledFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_HEARTBEAT_SOUND_ENABLED
    )
    val lastSyncTime: StateFlow<Long> = preferencesManager.lastSyncTimeFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, 0L
    )

    private val _syncState = MutableStateFlow<HeartRateViewModel.SyncState>(HeartRateViewModel.SyncState.IDLE)
    val syncState: StateFlow<HeartRateViewModel.SyncState> = _syncState

    private val _restoreState = MutableStateFlow<HeartRateViewModel.RestoreState>(HeartRateViewModel.RestoreState.IDLE)
    val restoreState: StateFlow<HeartRateViewModel.RestoreState> = _restoreState

    val hasLocalBackup: Boolean
        get() = syncRepository.hasLocalBackup()

    val localBackupTime: String?
        get() = syncRepository.getLocalBackupTime()

    fun saveThresholds(low: Int, high: Int): Boolean {
        if (!ThresholdValidator.isValidRange(low, high)) return false
        viewModelScope.launch {
            preferencesManager.saveLowThreshold(low)
            preferencesManager.saveHighThreshold(high)
        }
        return true
    }

    fun saveHighThreshold(value: Int): Boolean {
        if (!ThresholdValidator.isValidRange(lowThreshold.value, value)) return false
        viewModelScope.launch { preferencesManager.saveHighThreshold(value) }
        return true
    }

    fun saveLowThreshold(value: Int): Boolean {
        if (!ThresholdValidator.isValidRange(value, highThreshold.value)) return false
        viewModelScope.launch { preferencesManager.saveLowThreshold(value) }
        return true
    }

    fun saveThemeColor(value: String) {
        viewModelScope.launch { preferencesManager.saveThemeColor(value) }
    }

    fun saveHeartbeatSoundEnabled(value: Boolean) {
        viewModelScope.launch { preferencesManager.saveHeartbeatSoundEnabled(value) }
    }

    fun saveTimerSoundUri(value: String) {
        viewModelScope.launch { preferencesManager.saveTimerSoundUri(value) }
    }

    fun saveSiliconFlowApiKey(value: String) {
        viewModelScope.launch { preferencesManager.saveSiliconFlowApiKey(value) }
    }

    fun saveSyncToken(value: String) {
        viewModelScope.launch { preferencesManager.saveSyncToken(value) }
    }

    fun syncToCloud() {
        viewModelScope.launch {
            _syncState.value = HeartRateViewModel.SyncState.SYNCING
            _restoreState.value = HeartRateViewModel.RestoreState.IDLE
            val result = syncRepository.syncToCloud()
            _syncState.value = if (result.success) {
                HeartRateViewModel.SyncState.SUCCESS(
                    result.syncedHeartRates,
                    result.syncedTimerSessions,
                    result.syncedAlarmRecords
                )
            } else {
                HeartRateViewModel.SyncState.ERROR(result.error ?: "Sync failed")
            }
        }
    }

    fun restoreFromBackup() {
        viewModelScope.launch {
            _restoreState.value = HeartRateViewModel.RestoreState.RESTORING
            _syncState.value = HeartRateViewModel.SyncState.IDLE
            val result = syncRepository.restoreFromBackup()
            _restoreState.value = if (result.success) {
                HeartRateViewModel.RestoreState.SUCCESS(
                    result.restoredHeartRates,
                    result.restoredTimerSessions,
                    result.restoredAlarmRecords
                )
            } else {
                HeartRateViewModel.RestoreState.ERROR(result.error ?: "Restore failed")
            }
        }
    }
}
