package com.heartratemonitor.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.heartratemonitor.data.entity.HeartRateEntity
import com.heartratemonitor.data.pref.PreferencesManager
import com.heartratemonitor.data.repository.HeartRateRepository
import com.heartratemonitor.data.repository.TimerSessionRepository
import com.heartratemonitor.data.repository.AlarmRecordRepository
import com.heartratemonitor.data.dao.AlertEventDao
import com.heartratemonitor.data.entity.AlarmRecordEntity
import com.heartratemonitor.data.entity.AlertEventEntity
import com.heartratemonitor.data.entity.TimerSessionEntity
import com.heartratemonitor.data.pref.PairedDevice
import com.heartratemonitor.ui.theme.ThemeMode
import com.heartratemonitor.util.CsvExporter
import com.heartratemonitor.util.HeartRateZones
import com.heartratemonitor.util.HrvCalculator
import com.heartratemonitor.util.MinuteAggregator
import com.heartratemonitor.util.MinuteHeartRateBucket
import com.heartratemonitor.util.WaveformPoint
import androidx.core.content.FileProvider
import java.io.File
import java.util.Calendar
import com.heartratemonitor.data.sync.SyncRepository
import com.heartratemonitor.data.sync.SyncResult
import com.heartratemonitor.data.dao.DateCountPair
import com.heartratemonitor.data.dao.DailyHeartRateStats
import com.heartratemonitor.ble.BleConnectionManager
import com.heartratemonitor.ble.BleScanner
import kotlinx.coroutines.flow.combine
import com.heartratemonitor.ble.DeviceInfo
import com.heartratemonitor.ble.ConnectionState
import com.heartratemonitor.ble.AutoReconnectState
import com.heartratemonitor.util.HeartRateValidator
import com.heartratemonitor.util.ThresholdValidator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.heartratemonitor.service.BleHeartRateService
import com.heartratemonitor.service.TimerCountdownService
import dagger.hilt.android.qualifiers.ApplicationContext

/**
 * 心率数据ViewModel
 */
// 倒计时标签预设列表（用户无最近使用记录时回退）
private val DEFAULT_TIMER_TAGS = listOf("平板支撑", "煮鸡蛋", "跳绳", "烧水", "冥想", "拉伸")

@HiltViewModel
class HeartRateViewModel @Inject constructor(
    private val heartRateRepository: HeartRateRepository,
    private val timerSessionRepository: TimerSessionRepository,
    private val alarmRecordRepository: AlarmRecordRepository,
    private val preferencesManager: PreferencesManager,
    private val bleScanner: BleScanner,
    private val bleConnectionManager: BleConnectionManager,
    private val syncRepository: SyncRepository,
    private val alertEventDao: AlertEventDao,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _currentHeartRate = MutableStateFlow<Int?>(null)
    val currentHeartRate: StateFlow<Int?> = _currentHeartRate

    // 最近 N 个实时心率样本，用于主屏迷你折线图（有界内存队列，不落库）
    private val recentHeartRateWindowSize = 30
    private val _recentHeartRates = MutableStateFlow<List<Int>>(emptyList())
    val recentHeartRates: StateFlow<List<Int>> = _recentHeartRates

    private val _sensorContactWarning = MutableStateFlow(false)
    val sensorContactWarning: StateFlow<Boolean> = _sensorContactWarning

    private val _hrvRmssdMs = MutableStateFlow<Double?>(null)
    val hrvRmssdMs: StateFlow<Double?> = _hrvRmssdMs
    private var rrWindow: List<Int> = emptyList()

    val connectedDeviceName: StateFlow<String?> = bleConnectionManager.connectedDeviceName
    val batteryLevel: StateFlow<Int?> = bleConnectionManager.batteryLevel

    val themeMode: StateFlow<ThemeMode> = preferencesManager.themeModeFlow
        .map { ThemeMode.fromStorage(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.SYSTEM)

    val maxHeartRate: StateFlow<Int> = preferencesManager.maxHeartRateFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_MAX_HEART_RATE
    )

    val keepScreenOn: StateFlow<Boolean> = preferencesManager.keepScreenOnFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, PreferencesManager.DEFAULT_KEEP_SCREEN_ON
    )

    val pairedDevices: StateFlow<List<PairedDevice>> = preferencesManager.pairedDevicesFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, emptyList()
    )

    val lastDeviceName: StateFlow<String?> = preferencesManager.lastDeviceNameFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, null
    )

    val recentAlerts: StateFlow<List<AlertEventEntity>> = alertEventDao.getRecent(20).stateIn(
        viewModelScope, SharingStarted.Eagerly, emptyList()
    )

    private val _selectedHistoryDayStart = MutableStateFlow(startOfDay(System.currentTimeMillis()))
    val selectedHistoryDayStart: StateFlow<Long> = _selectedHistoryDayStart

    private val _dayHeartRates = MutableStateFlow<List<HeartRateEntity>>(emptyList())
    val dayHeartRates: StateFlow<List<HeartRateEntity>> = _dayHeartRates

    private val _minuteHistory = MutableStateFlow<List<MinuteHeartRateBucket>>(emptyList())
    val minuteHistory: StateFlow<List<MinuteHeartRateBucket>> = _minuteHistory

    private val _dayZoneBreakdown = MutableStateFlow(HeartRateZones.breakdown(emptyList(), PreferencesManager.DEFAULT_MAX_HEART_RATE))
    val dayZoneBreakdown: StateFlow<List<HeartRateZones.ZoneBreakdown>> = _dayZoneBreakdown

    private val _exportMessage = MutableStateFlow<String?>(null)
    val exportMessage: StateFlow<String?> = _exportMessage

    // 跟踪是否已尝试自动连接（跨 Activity 切换不丢失）
    private val _hasAutoConnectAttempted = MutableStateFlow(false)
    val hasAutoConnectAttempted: StateFlow<Boolean> = _hasAutoConnectAttempted
    private val _hasAutoConnectedDevice = MutableStateFlow(false)
    val hasAutoConnectedDevice: StateFlow<Boolean> = _hasAutoConnectedDevice

    fun resetAutoConnectAttempted() {
        _hasAutoConnectAttempted.value = false
        _hasAutoConnectedDevice.value = false
    }

    // 心率声音开关
    @Volatile private var isBeepEnabled = preferencesManager.cachedHeartbeatSoundEnabled

    val heartbeatSoundEnabled: StateFlow<Boolean> = preferencesManager.heartbeatSoundEnabledFlow.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        PreferencesManager.DEFAULT_HEARTBEAT_SOUND_ENABLED
    )

    // Use connection state from BleConnectionManager
    val connectionState: StateFlow<ConnectionState> = bleConnectionManager.connectionState
    val sessionStartTime: StateFlow<Long?> = bleConnectionManager.sessionStartTime
    val autoReconnectState: StateFlow<AutoReconnectState> = bleConnectionManager.autoReconnectState

    val scannedDevices: StateFlow<Set<DeviceInfo>> = bleScanner.devices

    val scanState: StateFlow<BleScanner.ScanState> = bleScanner.scanState

    private val _heartRateHistory = MutableStateFlow<List<HeartRateEntity>>(emptyList())
    val heartRateHistory: StateFlow<List<HeartRateEntity>> = _heartRateHistory

    private val _heartRateStats = MutableStateFlow<HeartRateStats?>(null)
    val heartRateStats: StateFlow<HeartRateStats?> = _heartRateStats

    private val _dailyStats = MutableStateFlow<List<DailyHeartRateStats>>(emptyList())
    val dailyStats: StateFlow<List<DailyHeartRateStats>> = _dailyStats

    private val _serviceState = MutableStateFlow<ServiceState>(ServiceState.IDLE)
    val serviceState: StateFlow<ServiceState> = _serviceState

    val highThreshold: StateFlow<Int> = preferencesManager.highThresholdFlow.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        PreferencesManager.DEFAULT_HIGH_THRESHOLD
    )

    val lowThreshold: StateFlow<Int> = preferencesManager.lowThresholdFlow.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        PreferencesManager.DEFAULT_LOW_THRESHOLD
    )

    val themeColor: StateFlow<String> = preferencesManager.themeColorFlow.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        PreferencesManager.DEFAULT_THEME_COLOR
    )
    
    val lastDeviceAddress: StateFlow<String?> = preferencesManager.lastDeviceAddressFlow.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        null
    )

    // 最近使用的倒计时标签，空时回退到预设列表
    val recentTimerTags: StateFlow<List<String>> = preferencesManager.recentTimerTagsFlow.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        DEFAULT_TIMER_TAGS
    )

    val timerSoundUri: StateFlow<String?> = preferencesManager.timerSoundUriFlow.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        null
    )

    val siliconFlowApiKey: StateFlow<String?> = preferencesManager.siliconFlowApiKeyFlow.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        null
    )

    val syncToken: StateFlow<String?> = preferencesManager.syncTokenFlow.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        null
    )

    val timerSessionHistory: StateFlow<List<TimerSessionEntity>> = timerSessionRepository.getAllSessions().stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        emptyList()
    )

    val activeAlarmRecord: StateFlow<AlarmRecordEntity?> = alarmRecordRepository.getActiveAlarm().stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        null
    )

    val timerCountByDate: StateFlow<List<DateCountPair>> = timerSessionRepository.getCountByDate().stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        emptyList()
    )

    // Timer countdown service state (from TimerCountdownService)
    private val _timerServiceState = MutableStateFlow<TimerCountdownService.TimerServiceState>(
        TimerCountdownService.TimerServiceState.IDLE
    )
    val timerServiceState: StateFlow<TimerCountdownService.TimerServiceState> = _timerServiceState
    private var timerStateCollectJob: Job? = null

    // Timer sessions filtered by time range
    private val _timerFilterDays = MutableStateFlow(7)
    val timerFilterDays: StateFlow<Int> = _timerFilterDays

    // Timer sessions filtered by tag (null = show all)
    private val _timerFilterTag = MutableStateFlow<String?>(null)
    val timerFilterTag: StateFlow<String?> = _timerFilterTag

    // History page top-level tab: timer sessions vs alarm records
    private val _historyTab = MutableStateFlow(HistoryTab.TIMER)
    val historyTab: StateFlow<HistoryTab> = _historyTab

    // Alarm records filtered by the same time range as timer sessions
    private val _alarmsInTimeRange = MutableStateFlow<List<AlarmRecordEntity>>(emptyList())
    val alarmsInTimeRange: StateFlow<List<AlarmRecordEntity>> = _alarmsInTimeRange

    // Time-range filtered sessions (before tag filter)
    private val _sessionsInTimeRange = MutableStateFlow<List<TimerSessionEntity>>(emptyList())
    val sessionsInTimeRange: StateFlow<List<TimerSessionEntity>> = _sessionsInTimeRange

    // Final filtered sessions = time range filter + tag filter
    val filteredTimerSessions: StateFlow<List<TimerSessionEntity>> = combine(
        _sessionsInTimeRange, _timerFilterTag
    ) { sessions, tag ->
        if (tag.isNullOrBlank()) sessions else sessions.filter { it.tag == tag }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // Tag-filtered count by date for chart (used by 7天/30天 views)
    val filteredTimerCountByDate: StateFlow<List<DateCountPair>> = combine(
        _sessionsInTimeRange, _timerFilterTag
    ) { sessions, tag ->
        val filtered = if (tag.isNullOrBlank()) sessions else sessions.filter { it.tag == tag }
        filtered
            .groupBy { session ->
                java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                    .format(java.util.Date(session.timestamp))
            }
            .map { (date, list) -> DateCountPair(date, list.size) }
            .sortedBy { it.date }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // Tag-filtered count by month for chart (used by 6个月/1年 views)
    val filteredTimerCountByMonth: StateFlow<List<DateCountPair>> = combine(
        _sessionsInTimeRange, _timerFilterTag
    ) { sessions, tag ->
        val filtered = if (tag.isNullOrBlank()) sessions else sessions.filter { it.tag == tag }
        filtered
            .groupBy { session ->
                java.text.SimpleDateFormat("yyyy-MM", java.util.Locale.US)
                    .format(java.util.Date(session.timestamp))
            }
            .map { (month, list) -> DateCountPair(month, list.size) }
            .sortedBy { it.date }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _syncState = MutableStateFlow<SyncState>(SyncState.IDLE)
    val syncState: StateFlow<SyncState> = _syncState

    val lastSyncTime: StateFlow<Long> = preferencesManager.lastSyncTimeFlow.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        0L
    )

    val hasLocalBackup: Boolean
        get() = syncRepository.hasLocalBackup()

    val localBackupTime: String?
        get() = syncRepository.getLocalBackupTime()

    sealed class SyncState {
        data object IDLE : SyncState()
        data object SYNCING : SyncState()
        data class SUCCESS(val syncedHeartRates: Int, val syncedTimerSessions: Int, val syncedAlarmRecords: Int = 0) : SyncState()
        data class ERROR(val message: String) : SyncState()
    }

    private val _restoreState = MutableStateFlow<RestoreState>(RestoreState.IDLE)
    val restoreState: StateFlow<RestoreState> = _restoreState

    sealed class RestoreState {
        data object IDLE : RestoreState()
        data object RESTORING : RestoreState()
        data class SUCCESS(val restoredHeartRates: Int, val restoredTimerSessions: Int, val restoredAlarmRecords: Int = 0) : RestoreState()
        data class ERROR(val message: String) : RestoreState()
    }

    sealed class ServiceState {
        data object IDLE : ServiceState()
        data object SCANNING : ServiceState()
        data object CONNECTING : ServiceState()
        data object MONITORING : ServiceState()
        data class ERROR(val message: String) : ServiceState()
    }

    enum class HistoryTab { TIMER, ALARM }

    data class HeartRateStats(
        val avg: Double,
        val max: Int,
        val min: Int,
        val count: Int
    )

    init {
        // 只加载最近时间窗内的心率，并在列表未变化时跳过 UI 刷新
        viewModelScope.launch {
            val since = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            heartRateRepository.getRecentSince(since, 600)
                .distinctUntilChanged()
                .collect { entities ->
                    _heartRateHistory.value = entities
                }
        }

        // 24 小时统计走聚合查询，低频刷新，避免被 600 条展示上限截断
        viewModelScope.launch {
            while (true) {
                refreshWindowStats()
                delay(30_000L)
            }
        }

        // Listen to heart rate data from BleConnectionManager
        viewModelScope.launch {
            bleConnectionManager.heartRateFlow.collect { heartRateData ->
                if (heartRateData == null) {
                    clearLiveHeartRate()
                    return@collect
                }
                updateCurrentHeartRate(heartRateData.value)
                _sensorContactWarning.value =
                    heartRateData.sensorContactSupported && !heartRateData.sensorContactDetected
                if (heartRateData.rrIntervalsMs.isNotEmpty()) {
                    rrWindow = HrvCalculator.appendWindow(rrWindow, heartRateData.rrIntervalsMs)
                    _hrvRmssdMs.value = HrvCalculator.rmssdMs(rrWindow)
                }
            }
        }

        viewModelScope.launch {
            bleConnectionManager.connectionState.collect { state ->
                if (state is ConnectionState.DISCONNECTED || state is ConnectionState.ERROR) {
                    clearLiveHeartRate()
                }
                if (state is ConnectionState.CONNECTED) {
                    val address = bleConnectionManager.connectedDeviceAddress.value
                        ?: lastDeviceAddress.value
                    val name = bleConnectionManager.connectedDeviceName.value ?: "心率设备"
                    if (!address.isNullOrBlank()) {
                        preferencesManager.rememberPairedDevice(
                            name = name,
                            address = address,
                            batteryPercent = bleConnectionManager.batteryLevel.value
                        )
                    }
                }
            }
        }

        viewModelScope.launch {
            bleConnectionManager.batteryLevel.collect { battery ->
                val address = bleConnectionManager.connectedDeviceAddress.value ?: return@collect
                val name = bleConnectionManager.connectedDeviceName.value ?: "心率设备"
                if (battery != null) {
                    preferencesManager.rememberPairedDevice(name, address, batteryPercent = battery)
                }
            }
        }

        viewModelScope.launch {
            combine(_selectedHistoryDayStart, maxHeartRate) { dayStart, maxHr -> dayStart to maxHr }
                .collectLatest { (dayStart, maxHr) ->
                    loadHistoryDay(dayStart, maxHr)
                }
        }

        // 同步声音开关状态到 BleConnectionManager
        viewModelScope.launch {
            preferencesManager.heartbeatSoundEnabledFlow.collect { enabled ->
                isBeepEnabled = enabled
                bleConnectionManager.setBeepEnabled(enabled)
            }
        }


        // 加载上次连接的设备地址
        viewModelScope.launch {
            lastDeviceAddress.collect { address ->
                address?.let {
                    bleConnectionManager.setLastDeviceAddress(it)
                }
            }
        }

        // 7 天聚合统计独立低频刷新，不再跟随每次写入
        viewModelScope.launch {
            while (true) {
                val sevenDaysAgo = System.currentTimeMillis() - 7 * 24 * 3600 * 1000
                _dailyStats.value = heartRateRepository.getDailyStats(sevenDaysAgo)
                delay(60_000L)
            }
        }

        // Load timer sessions filtered by time range (tag filter applied via combine above)
        // Use collectLatest to cancel previous inner Flow collection when filter changes
        viewModelScope.launch {
            _timerFilterDays.collectLatest { days ->
                val afterTimestamp = System.currentTimeMillis() - days.toLong() * 24 * 3600 * 1000
                timerSessionRepository.getSessionsAfter(afterTimestamp).collect { sessions ->
                    _sessionsInTimeRange.value = sessions
                }
            }
        }

        // Load alarm records filtered by the same time range (created_at based)
        viewModelScope.launch {
            _timerFilterDays.collectLatest { days ->
                val afterTimestamp = System.currentTimeMillis() - days.toLong() * 24 * 3600 * 1000
                alarmRecordRepository.getAlarmsAfter(afterTimestamp).collect { alarms ->
                    _alarmsInTimeRange.value = alarms
                }
            }
        }
    }

    fun startScan() {
        bleScanner.startScan()
    }

    fun markAutoConnectAttempted() {
        _hasAutoConnectAttempted.value = true
    }

    fun markAutoConnectedDevice() {
        _hasAutoConnectedDevice.value = true
    }

    fun stopScan() {
        bleScanner.stopScan()
    }

    fun connectToDevice(address: String, name: String? = null) {
        viewModelScope.launch {
            bleScanner.stopScan()

            preferencesManager.saveLastDeviceAddress(address)
            val resolvedName = name
                ?: scannedDevices.value.firstOrNull { it.address == address }?.name
                ?: pairedDevices.value.firstOrNull { it.address == address }?.name
                ?: "心率设备"
            preferencesManager.rememberPairedDevice(resolvedName, address)

            bleConnectionManager.connectToDevice(address)
        }
    }

    // 连接成功后启动前台服务（避免在连接过程中弹通知把其他 Activity 顶掉）
    init {
        viewModelScope.launch {
            bleConnectionManager.connectionState.collect { state ->
                if (state is ConnectionState.CONNECTED) {
                    val intent = Intent(context, BleHeartRateService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(intent)
                    } else {
                        context.startService(intent)
                    }
                }
            }
        }
    }

    fun disconnect() {
        bleConnectionManager.disconnect()
        clearLiveHeartRate()
        // 手动断开后重置自动连接标记，下次启动时可以重新尝试
        _hasAutoConnectAttempted.value = false
        _hasAutoConnectedDevice.value = false
    }

    private fun clearLiveHeartRate() {
        _currentHeartRate.value = null
        _recentHeartRates.value = emptyList()
        _sensorContactWarning.value = false
        _hrvRmssdMs.value = null
        rrWindow = emptyList()
    }
    
    fun setAutoReconnectEnabled(enabled: Boolean) {
        bleConnectionManager.setAutoReconnectEnabled(enabled)
    }
    
    fun stopAutoReconnect() {
        bleConnectionManager.stopAutoReconnect()
    }

    /**
     * 更新当前心率
     */
    fun updateCurrentHeartRate(heartRate: Int) {
        // 校验心率数据有效性：心率不能为0，也不能超过300
        // 正常人体心率范围约为40-220 BPM，允许一定的容差
        if (!HeartRateValidator.isValid(heartRate)) {
            Log.w("HeartRateViewModel", "Invalid heart rate value: $heartRate, ignoring")
            return
        }

        _currentHeartRate.value = heartRate

        // 维护最近样本滑动窗口（保留最近 windowSize 个）
        _recentHeartRates.value = (_recentHeartRates.value + heartRate).takeLast(recentHeartRateWindowSize)
    }

    /**
     * 更新服务状态
     */
    fun updateServiceState(state: ServiceState) {
        _serviceState.value = state
    }

    /**
     * 计算统计数据
     */
    private suspend fun refreshWindowStats() {
        val now = System.currentTimeMillis()
        val oneDayAgo = now - 24 * 60 * 60 * 1000L
        val stats = heartRateRepository.getHeartRateStats(oneDayAgo, now)
        if (stats.count <= 0) {
            _heartRateStats.value = null
            return
        }
        _heartRateStats.value = HeartRateStats(
            avg = stats.avgHeartRate ?: 0.0,
            max = stats.maxHeartRate ?: 0,
            min = stats.minHeartRate ?: 0,
            count = stats.count
        )
    }

    private fun calculateStats(entities: List<HeartRateEntity>) {
        val oneDayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        val recentEntities = entities.filter { it.timestamp >= oneDayAgo }
        if (recentEntities.isEmpty()) {
            _heartRateStats.value = null
            return
        }
        _heartRateStats.value = HeartRateStats(
            avg = recentEntities.map { it.heartRate }.average(),
            max = recentEntities.maxOfOrNull { it.heartRate } ?: 0,
            min = recentEntities.minOfOrNull { it.heartRate } ?: 0,
            count = recentEntities.size
        )
    }

    /**
     * 保存高心率阈值
     */
    fun saveHighThreshold(value: Int): Boolean {
        val low = lowThreshold.value
        if (!ThresholdValidator.isValidRange(low, value)) return false
        viewModelScope.launch {
            preferencesManager.saveHighThreshold(value)
        }
        return true
    }

    /**
     * 保存低心率阈值
     */
    fun saveLowThreshold(value: Int): Boolean {
        val high = highThreshold.value
        if (!ThresholdValidator.isValidRange(value, high)) return false
        viewModelScope.launch {
            preferencesManager.saveLowThreshold(value)
        }
        return true
    }

    fun saveThresholds(low: Int, high: Int): Boolean {
        if (!ThresholdValidator.isValidRange(low, high)) return false
        viewModelScope.launch {
            preferencesManager.saveLowThreshold(low)
            preferencesManager.saveHighThreshold(high)
        }
        return true
    }

    /**
     * Set timer history filter time range in days
     */
    fun setTimerFilterDays(days: Int) {
        _timerFilterDays.value = days
    }

    fun setTimerFilterTag(tag: String?) {
        _timerFilterTag.value = tag
    }

    /**
     * Switch history page between timer sessions and alarm records
     */
    fun setHistoryTab(tab: HistoryTab) {
        _historyTab.value = tab
    }

    /**
     * Delete a timer session by timestamp, both local and cloud.
     * Local deletion first for instant UI feedback.
     */
    fun deleteTimerSession(timestamp: Long) {
        viewModelScope.launch {
            timerSessionRepository.deleteSession(timestamp)
            syncRepository.deleteFromCloud(listOf(timestamp))
        }
    }

    /**
     * Delete an alarm record by created_at, both local and cloud.
     * Local deletion first for instant UI feedback.
     */
    fun deleteAlarmRecord(createdAt: Long) {
        viewModelScope.launch {
            alarmRecordRepository.deleteAlarm(createdAt)
            syncRepository.deleteFromCloud(alarmCreatedAts = listOf(createdAt))
        }
    }

    /**
     * Save timer session when countdown finishes
     */
    fun saveTimerSession(durationSeconds: Int, tag: String? = null) {
        viewModelScope.launch {
            timerSessionRepository.saveSession(durationSeconds, tag)
        }
    }

    /**
     * 保存主题颜色
     */
    fun saveThemeColor(value: String) {
        viewModelScope.launch {
            preferencesManager.saveThemeColor(value)
        }
    }

    /**
     * 记录一个最近使用的倒计时标签：去重、置顶、限 5 个，并持久化。
     */
    fun addRecentTimerTag(tag: String) {
        val trimmed = tag.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val updated = (listOf(trimmed) + recentTimerTags.value.filter { it != trimmed }).take(5)
            preferencesManager.saveRecentTimerTags(updated)
        }
    }

    /**
     * 保存倒计时铃声 URI
     */
    fun saveTimerSoundUri(value: String) {
        viewModelScope.launch {
            preferencesManager.saveTimerSoundUri(value)
        }
    }

    /**
     * 保存硅基流动 API Key
     */
    fun saveSiliconFlowApiKey(value: String) {
        viewModelScope.launch {
            preferencesManager.saveSiliconFlowApiKey(value)
        }
    }

    fun saveSyncToken(value: String) {
        viewModelScope.launch {
            preferencesManager.saveSyncToken(value)
        }
    }

    /**
     * Sync local data to Cloudflare D1
     */
    fun syncToCloud() {
        viewModelScope.launch {
            _syncState.value = SyncState.SYNCING
            _restoreState.value = RestoreState.IDLE
            val result = syncRepository.syncToCloud()
            _syncState.value = if (result.success) {
                SyncState.SUCCESS(result.syncedHeartRates, result.syncedTimerSessions, result.syncedAlarmRecords)
            } else {
                SyncState.ERROR(result.error ?: "Sync failed")
            }
        }
    }

    /**
     * Restore data: local backup first, fallback to cloud
     */
    fun restoreFromBackup() {
        viewModelScope.launch {
            _restoreState.value = RestoreState.RESTORING
            _syncState.value = SyncState.IDLE
            val result = syncRepository.restoreFromBackup()
            _restoreState.value = if (result.success) {
                RestoreState.SUCCESS(result.restoredHeartRates, result.restoredTimerSessions, result.restoredAlarmRecords)
            } else {
                RestoreState.ERROR(result.error ?: "Restore failed")
            }
        }
    }

    /**
     * @deprecated Use restoreFromBackup() instead
     */
    fun restoreFromCloud() {
        restoreFromBackup()
    }

    /**
     * 清空历史数据
     */
    fun clearHistory() {
        viewModelScope.launch {
            heartRateRepository.deleteAll()
        }
    }

    /**
     * 格式化时间戳为中国时间
     */
    fun formatTimestamp(timestamp: Long): String {
        val sdf = SimpleDateFormat("HH:mm:ss", Locale.CHINA)
        return sdf.format(Date(timestamp))
    }

    /**
     * 格式化日期为中文格式
     */
    fun formatDate(timestamp: Long): String {
        val sdf = SimpleDateFormat("yyyy年MM月dd日 HH:mm:ss", Locale.CHINA)
        return sdf.format(Date(timestamp))
    }

    /**
     * 获取指定时间范围的数据
     */
    fun getHeartRatesBetween(startTime: Long, endTime: Long) {
        viewModelScope.launch {
            heartRateRepository.getHeartRatesBetween(startTime, endTime).collect { entities ->
                _heartRateHistory.value = entities.take(600)
                calculateStats(entities)
            }
        }
    }

    /**
     * 保存心率声音开关
     */
    fun saveHeartbeatSoundEnabled(value: Boolean) {
        isBeepEnabled = value
        bleConnectionManager.setBeepEnabled(value)
        viewModelScope.launch {
            preferencesManager.saveHeartbeatSoundEnabled(value)
        }
    }

    /**
     * Bind to TimerCountdownService to observe its state
     */
    fun bindTimerService(service: TimerCountdownService) {
        timerStateCollectJob?.cancel()
        timerStateCollectJob = viewModelScope.launch {
            service.serviceState.collect { state ->
                _timerServiceState.value = state
            }
        }
    }

    fun unbindTimerService() {
        timerStateCollectJob?.cancel()
        timerStateCollectJob = null
    }

    /**
     * Start timer countdown via foreground service
     */
    fun startTimerService(totalSeconds: Int, tag: String?, alarmRecordId: Long? = null) {
        val intent = Intent(context, TimerCountdownService::class.java).apply {
            action = TimerCountdownService.ACTION_START
            putExtra(TimerCountdownService.EXTRA_TOTAL_SECONDS, totalSeconds)
            putExtra(TimerCountdownService.EXTRA_TAG, tag)
            alarmRecordId?.let {
                putExtra(TimerCountdownService.EXTRA_ALARM_RECORD_ID, it)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun startAlarmService(durationSeconds: Int, label: String, targetTimeMillis: Long) {
        viewModelScope.launch {
            val cleanLabel = label.ifBlank { "智能闹钟" }
            val alarmId = alarmRecordRepository.createAlarm(cleanLabel, targetTimeMillis, durationSeconds)
            startTimerService(durationSeconds, "闹钟：$cleanLabel", alarmId)
        }
    }

    fun cancelAlarm(alarmId: Long) {
        viewModelScope.launch {
            alarmRecordRepository.markCanceled(alarmId)
            stopTimerService()
        }
    }

    fun pauseTimerService() {
        val intent = Intent(context, TimerCountdownService::class.java).apply {
            action = TimerCountdownService.ACTION_PAUSE
        }
        startTimerServiceIntent(intent)
    }

    fun resumeTimerService() {
        val intent = Intent(context, TimerCountdownService::class.java).apply {
            action = TimerCountdownService.ACTION_RESUME
        }
        startTimerServiceIntent(intent)
    }

    fun selectHistoryDay(dayStartMillis: Long) {
        _selectedHistoryDayStart.value = startOfDay(dayStartMillis)
    }

    fun shiftHistoryDay(deltaDays: Int) {
        val next = _selectedHistoryDayStart.value + deltaDays * 24L * 60 * 60 * 1000
        val minDay = startOfDay(System.currentTimeMillis() - 29L * 24 * 60 * 60 * 1000)
        val maxDay = startOfDay(System.currentTimeMillis())
        _selectedHistoryDayStart.value = next.coerceIn(minDay, maxDay)
    }

    fun dayWaveformPoints(): List<WaveformPoint> {
        return _dayHeartRates.value
            .sortedBy { it.timestamp }
            .map { WaveformPoint(it.timestamp, it.heartRate.coerceIn(40, 220)) }
    }

    suspend fun loadSessionHeartRates(session: TimerSessionEntity): List<HeartRateEntity> {
        val end = session.endTimeMillis ?: session.timestamp
        val start = session.startTimeMillis ?: (end - session.durationSeconds * 1000L)
        return heartRateRepository.getHeartRatesBetweenSync(start, end)
    }

    fun exportCsv(scopeAll: Boolean) {
        viewModelScope.launch {
            try {
                val exportDir = File(context.cacheDir, "exports").also { it.mkdirs() }
                val dayStart = _selectedHistoryDayStart.value
                val dayEnd = dayStart + 24L * 60 * 60 * 1000 - 1
                val heartRates = if (scopeAll) {
                    heartRateRepository.getHeartRatesBetweenSync(0L, System.currentTimeMillis())
                } else {
                    heartRateRepository.getHeartRatesBetweenSync(dayStart, dayEnd)
                }
                val sessionSnapshot = timerSessionRepository.getAllSessions().first()
                val hrFile = File(exportDir, if (scopeAll) "heart_rates_all.csv" else "heart_rates_day.csv")
                val timerFile = File(exportDir, "timer_sessions.csv")
                hrFile.writeText(CsvExporter.heartRatesCsv(heartRates))
                timerFile.writeText(CsvExporter.timerSessionsCsv(sessionSnapshot))
                val uris = arrayListOf(
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", hrFile),
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", timerFile)
                )
                val share = android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "text/csv"
                    putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(android.content.Intent.createChooser(share, "导出 CSV").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                _exportMessage.value = "已生成 CSV，可分享保存"
            } catch (e: Exception) {
                _exportMessage.value = "导出失败: ${e.message}"
            }
        }
    }

    private suspend fun loadHistoryDay(dayStart: Long, maxHr: Int) {
        val dayEnd = dayStart + 24L * 60 * 60 * 1000 - 1
        val samples = heartRateRepository.getHeartRatesBetweenSync(dayStart, dayEnd)
        _dayHeartRates.value = samples.sortedByDescending { it.timestamp }
        _minuteHistory.value = MinuteAggregator.aggregate(samples)
        _dayZoneBreakdown.value = HeartRateZones.breakdown(samples.map { it.heartRate }, maxHr)
        if (samples.isEmpty()) {
            _heartRateStats.value = null
        } else {
            _heartRateStats.value = HeartRateStats(
                avg = samples.map { it.heartRate }.average(),
                max = samples.maxOf { it.heartRate },
                min = samples.minOf { it.heartRate },
                count = samples.size
            )
        }
    }

    fun stopTimerService() {
        val intent = Intent(context, TimerCountdownService::class.java).apply {
            action = TimerCountdownService.ACTION_STOP
        }
        startTimerServiceIntent(intent)
    }

    private fun startTimerServiceIntent(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    override fun onCleared() {
        super.onCleared()
    }

    companion object {
        fun startOfDay(timeMillis: Long): Long {
            return Calendar.getInstance().apply {
                timeInMillis = timeMillis
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
    }
}
