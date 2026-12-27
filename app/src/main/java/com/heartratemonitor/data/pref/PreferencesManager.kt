package com.heartratemonitor.data.pref

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * 用户设置管理器
 * 使用DataStore保存用户配置
 */
@Singleton
class PreferencesManager @Inject constructor(
    @ApplicationContext context: Context,
    private val secureCredentialStore: SecureCredentialStore
) {

    private val dataStore = context.dataStore
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile
    private var _cachedHighThreshold = DEFAULT_HIGH_THRESHOLD
    val cachedHighThreshold: Int
        get() = _cachedHighThreshold

    @Volatile
    private var _cachedLowThreshold = DEFAULT_LOW_THRESHOLD
    val cachedLowThreshold: Int
        get() = _cachedLowThreshold

    @Volatile
    private var _cachedHeartbeatSoundEnabled = DEFAULT_HEARTBEAT_SOUND_ENABLED
    val cachedHeartbeatSoundEnabled: Boolean
        get() = _cachedHeartbeatSoundEnabled

    @Volatile
    private var _cachedTimerSoundUri: String? = null
    val cachedTimerSoundUri: String?
        get() = _cachedTimerSoundUri

    @Volatile
    private var _cachedDisconnectAlertEnabled = DEFAULT_DISCONNECT_ALERT_ENABLED
    val cachedDisconnectAlertEnabled: Boolean
        get() = _cachedDisconnectAlertEnabled

    @Volatile
    private var _cachedDisconnectAlertSound = DEFAULT_DISCONNECT_ALERT_SOUND
    val cachedDisconnectAlertSound: Boolean
        get() = _cachedDisconnectAlertSound

    @Volatile
    private var _cachedHighAlertEnabled = DEFAULT_HIGH_ALERT_ENABLED
    val cachedHighAlertEnabled: Boolean
        get() = _cachedHighAlertEnabled

    @Volatile
    private var _cachedLowAlertEnabled = DEFAULT_LOW_ALERT_ENABLED
    val cachedLowAlertEnabled: Boolean
        get() = _cachedLowAlertEnabled

    @Volatile
    private var _cachedAutoCloudSync = DEFAULT_AUTO_CLOUD_SYNC
    val cachedAutoCloudSync: Boolean
        get() = _cachedAutoCloudSync

    @Volatile
    private var _cachedMaxHeartRate = DEFAULT_MAX_HEART_RATE
    val cachedMaxHeartRate: Int
        get() = _cachedMaxHeartRate

    companion object {
        // 高心率阈值
        private val HIGH_THRESHOLD_KEY = intPreferencesKey("high_threshold")
        // 低心率阈值
        private val LOW_THRESHOLD_KEY = intPreferencesKey("low_threshold")
        // 主题颜色（以RGB格式存储）
        private val THEME_COLOR_KEY = stringPreferencesKey("theme_color")
        // 上次使用的设备地址
        private val LAST_DEVICE_ADDRESS_KEY = stringPreferencesKey("last_device_address")
        // 倒计时铃声 URI
        private val TIMER_SOUND_URI_KEY = stringPreferencesKey("timer_sound_uri")
        // 上次同步时间
        private val LAST_SYNC_TIME_KEY = longPreferencesKey("last_sync_time")
        // 心率声音开关
        private val HEARTBEAT_SOUND_KEY = booleanPreferencesKey("heartbeat_sound_enabled")
        // 旧版硅基流动 API Key（仅迁移到加密存储，不再用于解析）
        private val SILICONFLOW_API_KEY = stringPreferencesKey("siliconflow_api_key")
        // DeepSeek API Key 明文遗留键（迁移到加密存储后删除）
        private val DEEPSEEK_API_KEY = stringPreferencesKey("deepseek_api_key")
        // 最近使用的倒计时标签（逗号分隔，最多 5 个）
        private val RECENT_TIMER_TAGS_KEY = stringPreferencesKey("recent_timer_tags")
        private val THEME_MODE_KEY = stringPreferencesKey("theme_mode")
        private val MAX_HEART_RATE_KEY = intPreferencesKey("max_heart_rate")
        private val USER_AGE_KEY = intPreferencesKey("user_age")
        private val DISCONNECT_ALERT_KEY = booleanPreferencesKey("disconnect_alert_enabled")
        private val DISCONNECT_ALERT_SOUND_KEY = booleanPreferencesKey("disconnect_alert_sound")
        private val KEEP_SCREEN_ON_KEY = booleanPreferencesKey("keep_screen_on")
        private val HIGH_ALERT_ENABLED_KEY = booleanPreferencesKey("high_alert_enabled")
        private val LOW_ALERT_ENABLED_KEY = booleanPreferencesKey("low_alert_enabled")
        private val AUTO_CLOUD_SYNC_KEY = booleanPreferencesKey("auto_cloud_sync")
        private val PAIRED_DEVICES_KEY = stringPreferencesKey("paired_devices")
        private val LAST_DEVICE_NAME_KEY = stringPreferencesKey("last_device_name")

        // 默认值
        const val DEFAULT_HIGH_THRESHOLD = 180
        const val DEFAULT_LOW_THRESHOLD = 60
        const val DEFAULT_THEME_COLOR = "#FF6200EE"
        const val DEFAULT_HEARTBEAT_SOUND_ENABLED = false
        const val DEFAULT_THEME_MODE = "system"
        const val DEFAULT_MAX_HEART_RATE = 190
        const val DEFAULT_DISCONNECT_ALERT_ENABLED = true
        const val DEFAULT_DISCONNECT_ALERT_SOUND = false
        const val DEFAULT_KEEP_SCREEN_ON = false
        const val DEFAULT_HIGH_ALERT_ENABLED = true
        const val DEFAULT_LOW_ALERT_ENABLED = true
        const val DEFAULT_AUTO_CLOUD_SYNC = false
        val DEFAULT_TIMER_TAGS = listOf("平板支撑", "煮鸡蛋", "跳绳", "烧水", "冥想", "拉伸")
    }

    /**
     * 获取高心率阈值
     */
    val highThresholdFlow: Flow<Int> = dataStore.data.map { preferences ->
        preferences[HIGH_THRESHOLD_KEY] ?: DEFAULT_HIGH_THRESHOLD
    }

    /**
     * 获取低心率阈值
     */
    val lowThresholdFlow: Flow<Int> = dataStore.data.map { preferences ->
        preferences[LOW_THRESHOLD_KEY] ?: DEFAULT_LOW_THRESHOLD
    }

    /**
     * 获取主题颜色
     */
    val themeColorFlow: Flow<String> = dataStore.data.map { preferences ->
        preferences[THEME_COLOR_KEY] ?: DEFAULT_THEME_COLOR
    }

    /**
     * 获取上次使用的设备地址
     */
    val lastDeviceAddressFlow: Flow<String?> = dataStore.data.map { preferences ->
        preferences[LAST_DEVICE_ADDRESS_KEY]
    }

    /**
     * 获取倒计时铃声 URI
     */
    val timerSoundUriFlow: Flow<String?> = dataStore.data.map { preferences ->
        preferences[TIMER_SOUND_URI_KEY]
    }

    /**
     * 获取上次同步时间
     */
    val lastSyncTimeFlow: Flow<Long> = dataStore.data.map { preferences ->
        preferences[LAST_SYNC_TIME_KEY] ?: 0L
    }

    /**
     * 获取心率声音开关
     */
    val heartbeatSoundEnabledFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[HEARTBEAT_SOUND_KEY] ?: DEFAULT_HEARTBEAT_SOUND_ENABLED
    }

    /**
     * 获取 DeepSeek API Key
     */
    val deepSeekApiKeyFlow: Flow<String?> = secureCredentialStore.deepSeekApiKeyFlow

    val hasLegacySiliconFlowApiKey: Boolean
        get() = secureCredentialStore.hasLegacySiliconFlowApiKey()

    val syncTokenFlow: Flow<String?> = secureCredentialStore.syncTokenFlow

    /**
     * 获取最近使用的倒计时标签列表（逗号分隔解析）
     */
    val recentTimerTagsFlow: Flow<List<String>> = dataStore.data.map { preferences ->
        val parsed = preferences[RECENT_TIMER_TAGS_KEY]
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        parsed.ifEmpty { DEFAULT_TIMER_TAGS }
    }

    val themeModeFlow: Flow<String> = dataStore.data.map { preferences ->
        preferences[THEME_MODE_KEY] ?: DEFAULT_THEME_MODE
    }

    val maxHeartRateFlow: Flow<Int> = dataStore.data.map { preferences ->
        preferences[MAX_HEART_RATE_KEY] ?: DEFAULT_MAX_HEART_RATE
    }

    val userAgeFlow: Flow<Int?> = dataStore.data.map { preferences ->
        preferences[USER_AGE_KEY]
    }

    val disconnectAlertEnabledFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[DISCONNECT_ALERT_KEY] ?: DEFAULT_DISCONNECT_ALERT_ENABLED
    }

    val disconnectAlertSoundFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[DISCONNECT_ALERT_SOUND_KEY] ?: DEFAULT_DISCONNECT_ALERT_SOUND
    }

    val keepScreenOnFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[KEEP_SCREEN_ON_KEY] ?: DEFAULT_KEEP_SCREEN_ON
    }

    val highAlertEnabledFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[HIGH_ALERT_ENABLED_KEY] ?: DEFAULT_HIGH_ALERT_ENABLED
    }

    val lowAlertEnabledFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[LOW_ALERT_ENABLED_KEY] ?: DEFAULT_LOW_ALERT_ENABLED
    }

    val autoCloudSyncFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[AUTO_CLOUD_SYNC_KEY] ?: DEFAULT_AUTO_CLOUD_SYNC
    }

    val pairedDevicesFlow: Flow<List<PairedDevice>> = dataStore.data.map { preferences ->
        PairedDeviceStore.deserialize(preferences[PAIRED_DEVICES_KEY])
    }

    val lastDeviceNameFlow: Flow<String?> = dataStore.data.map { preferences ->
        preferences[LAST_DEVICE_NAME_KEY]
    }

    init {
        scope.launch {
            highThresholdFlow.collect {
                _cachedHighThreshold = it
            }
        }
        scope.launch {
            lowThresholdFlow.collect {
                _cachedLowThreshold = it
            }
        }
        scope.launch {
            heartbeatSoundEnabledFlow.collect {
                _cachedHeartbeatSoundEnabled = it
            }
        }
        scope.launch {
            timerSoundUriFlow.collect {
                _cachedTimerSoundUri = it
            }
        }
        scope.launch {
            disconnectAlertEnabledFlow.collect { _cachedDisconnectAlertEnabled = it }
        }
        scope.launch {
            disconnectAlertSoundFlow.collect { _cachedDisconnectAlertSound = it }
        }
        scope.launch {
            highAlertEnabledFlow.collect { _cachedHighAlertEnabled = it }
        }
        scope.launch {
            lowAlertEnabledFlow.collect { _cachedLowAlertEnabled = it }
        }
        scope.launch {
            autoCloudSyncFlow.collect { _cachedAutoCloudSync = it }
        }
        scope.launch {
            maxHeartRateFlow.collect { _cachedMaxHeartRate = it }
        }
        scope.launch {
            dataStore.data.collect { preferences ->
                val legacySiliconFlow = preferences[SILICONFLOW_API_KEY]
                if (!legacySiliconFlow.isNullOrBlank()) {
                    secureCredentialStore.migrateLegacySiliconFlowApiKey(legacySiliconFlow)
                    dataStore.edit { it.remove(SILICONFLOW_API_KEY) }
                }
                val legacyDeepSeek = preferences[DEEPSEEK_API_KEY]
                if (!legacyDeepSeek.isNullOrBlank()) {
                    if (secureCredentialStore.getDeepSeekApiKey().isNullOrBlank()) {
                        secureCredentialStore.saveDeepSeekApiKey(legacyDeepSeek)
                    }
                    dataStore.edit { it.remove(DEEPSEEK_API_KEY) }
                }
            }
        }
        secureCredentialStore.getOrCreateDeviceId()
    }

    /**
     * 保存高心率阈值
     */
    suspend fun saveHighThreshold(value: Int) {
        dataStore.edit { preferences ->
            preferences[HIGH_THRESHOLD_KEY] = value
        }
    }

    /**
     * 保存低心率阈值
     */
    suspend fun saveLowThreshold(value: Int) {
        dataStore.edit { preferences ->
            preferences[LOW_THRESHOLD_KEY] = value
        }
    }

    /**
     * 保存主题颜色
     */
    suspend fun saveThemeColor(value: String) {
        dataStore.edit { preferences ->
            preferences[THEME_COLOR_KEY] = value
        }
    }

    /**
     * 保存上次使用的设备地址
     */
    suspend fun saveLastDeviceAddress(value: String) {
        dataStore.edit { preferences ->
            preferences[LAST_DEVICE_ADDRESS_KEY] = value
        }
    }

    /**
     * 保存倒计时铃声 URI
     */
    suspend fun saveTimerSoundUri(value: String) {
        dataStore.edit { preferences ->
            preferences[TIMER_SOUND_URI_KEY] = value
        }
    }

    /**
     * 保存上次同步时间
     */
    suspend fun saveLastSyncTime(value: Long) {
        dataStore.edit { preferences ->
            preferences[LAST_SYNC_TIME_KEY] = value
        }
    }

    /**
     * 保存心率声音开关
     */
    suspend fun saveHeartbeatSoundEnabled(value: Boolean) {
        dataStore.edit { preferences ->
            preferences[HEARTBEAT_SOUND_KEY] = value
        }
    }

    /**
     * 保存 DeepSeek API Key
     */
    suspend fun saveDeepSeekApiKey(value: String) {
        secureCredentialStore.saveDeepSeekApiKey(value)
        dataStore.edit { preferences ->
            preferences.remove(DEEPSEEK_API_KEY)
            preferences.remove(SILICONFLOW_API_KEY)
        }
    }

    suspend fun saveSyncToken(value: String) {
        secureCredentialStore.saveSyncToken(value)
    }

    fun getSyncToken(): String? = secureCredentialStore.getSyncToken()

    fun getSyncDeviceId(): String = secureCredentialStore.getOrCreateDeviceId()

    /**
     * 保存最近使用的倒计时标签列表（逗号分隔序列化）
     */
    suspend fun saveRecentTimerTags(tags: List<String>) {
        dataStore.edit { preferences ->
            preferences[RECENT_TIMER_TAGS_KEY] = tags.joinToString(",")
        }
    }

    suspend fun saveThemeMode(value: String) {
        dataStore.edit { preferences ->
            preferences[THEME_MODE_KEY] = value
        }
    }

    suspend fun saveMaxHeartRate(value: Int) {
        dataStore.edit { preferences ->
            preferences[MAX_HEART_RATE_KEY] = value
        }
    }

    suspend fun saveUserAge(value: Int?) {
        dataStore.edit { preferences ->
            if (value == null) preferences.remove(USER_AGE_KEY) else preferences[USER_AGE_KEY] = value
        }
    }

    suspend fun saveDisconnectAlertEnabled(value: Boolean) {
        dataStore.edit { preferences ->
            preferences[DISCONNECT_ALERT_KEY] = value
        }
    }

    suspend fun saveDisconnectAlertSound(value: Boolean) {
        dataStore.edit { preferences ->
            preferences[DISCONNECT_ALERT_SOUND_KEY] = value
        }
    }

    suspend fun saveKeepScreenOn(value: Boolean) {
        dataStore.edit { preferences ->
            preferences[KEEP_SCREEN_ON_KEY] = value
        }
    }

    suspend fun saveHighAlertEnabled(value: Boolean) {
        dataStore.edit { preferences ->
            preferences[HIGH_ALERT_ENABLED_KEY] = value
        }
    }

    suspend fun saveLowAlertEnabled(value: Boolean) {
        dataStore.edit { preferences ->
            preferences[LOW_ALERT_ENABLED_KEY] = value
        }
    }

    suspend fun saveAutoCloudSync(value: Boolean) {
        dataStore.edit { preferences ->
            preferences[AUTO_CLOUD_SYNC_KEY] = value
        }
    }

    suspend fun saveLastDeviceName(value: String) {
        dataStore.edit { preferences ->
            preferences[LAST_DEVICE_NAME_KEY] = value
        }
    }

    suspend fun rememberPairedDevice(
        name: String,
        address: String,
        connectedAt: Long = System.currentTimeMillis(),
        batteryPercent: Int? = null
    ) {
        dataStore.edit { preferences ->
            val current = PairedDeviceStore.deserialize(preferences[PAIRED_DEVICES_KEY])
            val updated = PairedDeviceStore.remember(current, name, address, connectedAt, batteryPercent)
            preferences[PAIRED_DEVICES_KEY] = PairedDeviceStore.serialize(updated)
            preferences[LAST_DEVICE_ADDRESS_KEY] = address
            preferences[LAST_DEVICE_NAME_KEY] = name.ifBlank { "心率设备" }
        }
    }
}
