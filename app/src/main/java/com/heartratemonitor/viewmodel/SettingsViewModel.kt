package com.heartratemonitor.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.heartratemonitor.data.dao.AlertEventDao
import com.heartratemonitor.data.entity.AlertEventEntity
import com.heartratemonitor.data.pref.PreferencesManager
import com.heartratemonitor.data.sync.SyncRepository
import com.heartratemonitor.service.AutoSyncWorker
import com.heartratemonitor.ui.theme.ThemeMode
import com.heartratemonitor.util.HeartRateZones
import com.heartratemonitor.util.ThresholdValidator
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.map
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
    private val syncRepository: SyncRepository,
    private val alertEventDao: AlertEventDao,
    @ApplicationContext private val context: Context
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
    val deepSeekApiKey: StateFlow<String?> = preferencesManager.deepSeekApiKeyFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, null
    )
    val hasLegacySiliconFlowApiKey: Boolean
        get() = preferencesManager.hasLegacySiliconFlowApiKey
    val syncToken: StateFlow<String?> = preferencesManager.syncTokenFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, null
    )
    val heartbeatSoundEnabled: StateFlow<Boolean> = preferencesManager.heartbeatSoundEnabledFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_HEARTBEAT_SOUND_ENABLED
    )
    val lastSyncTime: StateFlow<Long> = preferencesManager.lastSyncTimeFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, 0L
    )
    val themeMode: StateFlow<ThemeMode> = preferencesManager.themeModeFlow
        .map { ThemeMode.fromStorage(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.SYSTEM)
    val maxHeartRate: StateFlow<Int> = preferencesManager.maxHeartRateFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_MAX_HEART_RATE
    )
    val userAge: StateFlow<Int?> = preferencesManager.userAgeFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, null
    )
    val disconnectAlertEnabled: StateFlow<Boolean> = preferencesManager.disconnectAlertEnabledFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_DISCONNECT_ALERT_ENABLED
    )
    val disconnectAlertSound: StateFlow<Boolean> = preferencesManager.disconnectAlertSoundFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_DISCONNECT_ALERT_SOUND
    )
    val keepScreenOn: StateFlow<Boolean> = preferencesManager.keepScreenOnFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_KEEP_SCREEN_ON
    )
    val highAlertEnabled: StateFlow<Boolean> = preferencesManager.highAlertEnabledFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_HIGH_ALERT_ENABLED
    )
    val lowAlertEnabled: StateFlow<Boolean> = preferencesManager.lowAlertEnabledFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_LOW_ALERT_ENABLED
    )
    val autoCloudSync: StateFlow<Boolean> = preferencesManager.autoCloudSyncFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_AUTO_CLOUD_SYNC
    )
    val recentAlerts: StateFlow<List<AlertEventEntity>> = alertEventDao.getRecent(12).stateIn(
        viewModelScope, SharingStarted.Eagerly, emptyList()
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

    fun saveThemeMode(mode: ThemeMode) {
        viewModelScope.launch { preferencesManager.saveThemeMode(mode.storageValue) }
    }

    fun saveMaxHeartRate(value: Int): Boolean {
        if (value !in HeartRateZones.MIN_MAX_HR..HeartRateZones.MAX_MAX_HR) return false
        viewModelScope.launch { preferencesManager.saveMaxHeartRate(value) }
        return true
    }

    fun saveUserAge(age: Int?) {
        viewModelScope.launch {
            preferencesManager.saveUserAge(age)
            if (age != null) {
                preferencesManager.saveMaxHeartRate(HeartRateZones.maxHrFromAge(age))
            }
        }
    }

    fun saveDisconnectAlertEnabled(value: Boolean) {
        viewModelScope.launch { preferencesManager.saveDisconnectAlertEnabled(value) }
    }

    fun saveDisconnectAlertSound(value: Boolean) {
        viewModelScope.launch { preferencesManager.saveDisconnectAlertSound(value) }
    }

    fun saveKeepScreenOn(value: Boolean) {
        viewModelScope.launch { preferencesManager.saveKeepScreenOn(value) }
    }

    fun saveHighAlertEnabled(value: Boolean) {
        viewModelScope.launch { preferencesManager.saveHighAlertEnabled(value) }
    }

    fun saveLowAlertEnabled(value: Boolean) {
        viewModelScope.launch { preferencesManager.saveLowAlertEnabled(value) }
    }

    fun saveAutoCloudSync(value: Boolean) {
        viewModelScope.launch {
            preferencesManager.saveAutoCloudSync(value)
            if (value) AutoSyncWorker.schedulePeriodic(context) else AutoSyncWorker.cancelPeriodic(context)
        }
    }

    fun saveHeartbeatSoundEnabled(value: Boolean) {
        viewModelScope.launch { preferencesManager.saveHeartbeatSoundEnabled(value) }
    }

    fun saveTimerSoundUri(value: String) {
        viewModelScope.launch { preferencesManager.saveTimerSoundUri(value) }
    }

    fun saveDeepSeekApiKey(value: String) {
        viewModelScope.launch { preferencesManager.saveDeepSeekApiKey(value) }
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
