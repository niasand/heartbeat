package com.heartratemonitor.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.core.app.NotificationCompat
import com.heartratemonitor.R
import com.heartratemonitor.ble.BleConnectionManager
import com.heartratemonitor.ble.BleScanner
import com.heartratemonitor.ui.MainActivity
import com.heartratemonitor.data.pref.PreferencesManager
import com.heartratemonitor.data.HeartRateIngestor
import com.heartratemonitor.data.dao.AlertEventDao
import com.heartratemonitor.data.entity.AlertEventEntity
import com.heartratemonitor.data.entity.AlertEventType
import com.heartratemonitor.util.HeartRateValidator
import com.heartratemonitor.util.NotificationThrottle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

import android.media.RingtoneManager

/**
 * 前台服务
 * 负责在后台持续监听心率带数据
 */
@AndroidEntryPoint
class BleHeartRateService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "heart_rate_monitor_channel"
        const val NOTIFICATION_ID = 1
        private const val TAG = "BleHeartRateService"
        const val ACTION_STOP = "ACTION_STOP"
    }

    @Inject
    lateinit var bleScanner: BleScanner

    @Inject
    lateinit var bleConnectionManager: BleConnectionManager

    @Inject
    lateinit var preferencesManager: PreferencesManager

    @Inject
    lateinit var heartRateIngestor: HeartRateIngestor

    @Inject
    lateinit var alertEventDao: AlertEventDao

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val binder = LocalBinder()

    private var textToSpeech: TextToSpeech? = null
    private var isTtsReady = false
    private var vibrator: Vibrator? = null

    private var lastAlertTime = 0L
    private val alertCooldown = 30000L
    private var lastDisconnectAlertTime = 0L
    private val disconnectAlertCooldown = 30000L
    private var wasConnected = false
    private var lastNotifiedHeartRate = 0
    private var lastNotificationAt = 0L

    private val _serviceState = MutableStateFlow<ServiceState>(ServiceState.IDLE)
    val serviceState: StateFlow<ServiceState> = _serviceState

    sealed class ServiceState {
        data object IDLE : ServiceState()
        data object SCANNING : ServiceState()
        data object CONNECTING : ServiceState()
        data object MONITORING : ServiceState()
        data class ERROR(val message: String) : ServiceState()
    }

    inner class LocalBinder : Binder() {
        fun getService(): BleHeartRateService = this@BleHeartRateService
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Service created")

        textToSpeech = TextToSpeech(this, this)
        vibrator = getSystemService(VIBRATOR_SERVICE) as Vibrator
        createNotificationChannel()
        observeBleStates()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundWithType(createNotification(lastNotifiedHeartRate))
        if (intent?.action == ACTION_STOP) {
            stopMonitoring()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    fun startMonitoring() {
        serviceScope.launch {
            _serviceState.value = ServiceState.SCANNING
            bleScanner.startScan()
        }
    }

    fun connectToDevice(deviceAddress: String) {
        bleScanner.stopScan()
        serviceScope.launch {
            _serviceState.value = ServiceState.CONNECTING
            val success = bleConnectionManager.connectToDevice(deviceAddress)
            if (!success) {
                _serviceState.value = ServiceState.ERROR("连接失败")
            }
            serviceScope.launch {
                kotlinx.coroutines.delay(15000)
                if (_serviceState.value is ServiceState.CONNECTING) {
                    bleConnectionManager.disconnect()
                    _serviceState.value = ServiceState.ERROR("连接超时")
                }
            }
        }
    }

    fun stopMonitoring() {
        bleConnectionManager.disconnect()
        bleScanner.stopScan()
        _serviceState.value = ServiceState.IDLE
        serviceScope.launch {
            heartRateIngestor.flush()
        }
    }

    fun setThresholds(high: Int, low: Int) {
        // No-op, using PreferencesManager
    }

    private fun observeBleStates() {
        serviceScope.launch {
            bleConnectionManager.connectionState.collect { state ->
                when (state) {
                    is com.heartratemonitor.ble.ConnectionState.CONNECTED -> {
                        _serviceState.value = ServiceState.MONITORING
                        wasConnected = true
                        updateNotification(lastNotifiedHeartRate, force = true)
                    }
                    is com.heartratemonitor.ble.ConnectionState.DISCONNECTED -> {
                        _serviceState.value = ServiceState.IDLE
                        updateNotification(lastNotifiedHeartRate, reconnecting = true, force = true)
                        maybeAlertDisconnect()
                    }
                    is com.heartratemonitor.ble.ConnectionState.CONNECTING -> {
                        _serviceState.value = ServiceState.CONNECTING
                        updateNotification(lastNotifiedHeartRate, reconnecting = true, force = true)
                    }
                    is com.heartratemonitor.ble.ConnectionState.ERROR -> {
                        _serviceState.value = ServiceState.ERROR(state.message)
                        updateNotification(lastNotifiedHeartRate, reconnecting = true, force = true)
                    }
                }
            }
        }

        serviceScope.launch {
            bleConnectionManager.heartRateFlow.collect { heartRateData ->
                heartRateData?.let { data ->
                    if (!HeartRateValidator.isValid(data.value)) {
                        Log.w(TAG, "Ignoring invalid heart rate in service: ${data.value}")
                        return@let
                    }
                    val previousBpm = lastNotifiedHeartRate
                    lastNotifiedHeartRate = data.value
                    val alert = data.value > preferencesManager.cachedHighThreshold ||
                        data.value < preferencesManager.cachedLowThreshold
                    updateNotification(data.value, force = alert, previousBpm = previousBpm)
                    checkThresholds(data.value)
                }
            }
        }
    }

    private fun checkThresholds(heartRate: Int) {
        if (!HeartRateValidator.isValid(heartRate)) return

        val highThreshold = preferencesManager.cachedHighThreshold
        val lowThreshold = preferencesManager.cachedLowThreshold

        if (heartRate in lowThreshold..highThreshold) {
            return
        }

        val now = System.currentTimeMillis()
        if (now - lastAlertTime < alertCooldown) {
            return
        }

        when {
            heartRate > highThreshold && preferencesManager.cachedHighAlertEnabled -> {
                triggerAlert("心率过高警告，当前心率$heartRate")
                recordAlert(AlertEventType.HIGH_HR, heartRate, "心率过高：$heartRate BPM")
                lastAlertTime = now
            }
            heartRate < lowThreshold && preferencesManager.cachedLowAlertEnabled -> {
                triggerAlert("心率过低警告，当前心率$heartRate")
                recordAlert(AlertEventType.LOW_HR, heartRate, "心率过低：$heartRate BPM")
                lastAlertTime = now
            }
        }
    }

    private fun maybeAlertDisconnect() {
        if (!wasConnected) return
        if (bleConnectionManager.wasUserInitiatedDisconnect()) {
            wasConnected = false
            return
        }
        if (!preferencesManager.cachedDisconnectAlertEnabled) {
            wasConnected = false
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastDisconnectAlertTime < disconnectAlertCooldown) {
            wasConnected = false
            return
        }
        lastDisconnectAlertTime = now
        wasConnected = false
        val timeout = bleConnectionManager.wasDisconnectedByTimeout()
        val message = if (timeout) "心率数据中断超过20秒" else "心率设备已断开"
        triggerDisconnectAlert(message)
        recordAlert(
            if (timeout) AlertEventType.NO_DATA else AlertEventType.DISCONNECT,
            lastNotifiedHeartRate.takeIf { it > 0 },
            message
        )
    }

    private fun triggerDisconnectAlert(message: String) {
        vibrator?.let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                it.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 150, 400), -1))
            } else {
                @Suppress("DEPRECATION")
                it.vibrate(longArrayOf(0, 400, 150, 400), -1)
            }
        }
        if (preferencesManager.cachedDisconnectAlertSound) {
            try {
                val notification = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                RingtoneManager.getRingtone(applicationContext, notification)?.play()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to play disconnect alert sound", e)
            }
        }
        if (isTtsReady) {
            textToSpeech?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "disconnect")
        }
    }

    private fun recordAlert(type: String, heartRate: Int?, message: String) {
        serviceScope.launch {
            try {
                alertEventDao.insert(
                    AlertEventEntity(
                        timestamp = System.currentTimeMillis(),
                        type = type,
                        heartRate = heartRate,
                        message = message
                    )
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to record alert event", e)
            }
        }
    }

    private fun triggerAlert(message: String) {
        Log.d(TAG, "Alert: $message")

        vibrator?.let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = VibrationEffect.createWaveform(
                    longArrayOf(0, 500, 200, 500),
                    -1
                )
                it.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                it.vibrate(longArrayOf(0, 500, 200, 500), -1)
            }
        }

        try {
            val notification = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val r = RingtoneManager.getRingtone(applicationContext, notification)
            r.play()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to play ringtone", e)
        }

        if (isTtsReady) {
            textToSpeech?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "alert")
        }
    }

    private fun updateNotification(
        heartRate: Int,
        reconnecting: Boolean = false,
        force: Boolean = false,
        previousBpm: Int = lastNotifiedHeartRate
    ) {
        val now = System.currentTimeMillis()
        if (!NotificationThrottle.shouldUpdateHeartRate(
                now = now,
                lastUpdateAt = lastNotificationAt,
                lastBpm = previousBpm,
                newBpm = heartRate,
                force = force || reconnecting
            )
        ) {
            return
        }
        lastNotificationAt = now
        val notification = createNotification(heartRate, reconnecting)
        startForegroundWithType(notification)
    }

    private fun startForegroundWithType(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @SuppressLint("NotificationPermission")
    private fun createNotification(heartRate: Int, reconnecting: Boolean = false): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

        val stopIntent = Intent(this, BleHeartRateService::class.java).apply {
            action = ACTION_STOP
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val content = if (reconnecting && heartRate <= 0) {
            "正在保持后台监测"
        } else if (reconnecting) {
            "连接中断，正在重连 · ${heartRate} BPM"
        } else {
            getString(R.string.service_content, heartRate)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.service_title))
            .setContentText(content)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setNumber(heartRate)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "停止",
                stopPendingIntent
            )
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "心率监测",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "持续监测心率数据"
                setShowBadge(true)
            }

            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            textToSpeech?.language = Locale.CHINA
            isTtsReady = true
            Log.d(TAG, "TTS initialized")
        } else {
            Log.e(TAG, "TTS initialization failed")
            isTtsReady = false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "Service destroyed")
        stopMonitoring()
        kotlinx.coroutines.runBlocking {
            heartRateIngestor.flush()
        }
        textToSpeech?.shutdown()
        serviceScope.cancel()
    }
}
