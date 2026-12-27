package com.heartratemonitor.service

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.util.Log
import androidx.core.app.NotificationCompat
import com.heartratemonitor.R
import com.heartratemonitor.data.pref.PreferencesManager
import com.heartratemonitor.data.repository.AlarmRecordRepository
import com.heartratemonitor.data.repository.HeartRateRepository
import com.heartratemonitor.data.repository.TimerSessionRepository
import com.heartratemonitor.ui.MainActivity
import com.heartratemonitor.util.NotificationThrottle
import com.heartratemonitor.util.TimerCompletionGuard
import com.heartratemonitor.util.TimerHeartRateStats
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground service for countdown timer.
 * Uses endTimeMs (wall clock) for drift-free countdown.
 * AlarmManager.setExactAndAllowWhileIdle() ensures timer fires in Doze mode.
 * WakeLock ensures CPU stays awake during sound playback on timer completion.
 */
@AndroidEntryPoint
class TimerCountdownService : Service() {

    companion object {
        private const val TAG = "TimerCountdown"
        const val CHANNEL_ID = "timer_countdown_channel"
        const val ALERT_CHANNEL_ID = "timer_countdown_alert_channel"
        const val NOTIFICATION_ID = 2
        const val ACTION_START = "com.heartratemonitor.timer.START"
        const val ACTION_PAUSE = "com.heartratemonitor.timer.PAUSE"
        const val ACTION_RESUME = "com.heartratemonitor.timer.RESUME"
        const val ACTION_STOP = "com.heartratemonitor.timer.STOP"
        const val ACTION_ALARM_FIRE = "com.heartratemonitor.timer.ALARM_FIRE"
        const val EXTRA_TOTAL_SECONDS = "extra_total_seconds"
        const val EXTRA_TAG = "extra_tag"
        const val EXTRA_ALARM_RECORD_ID = "extra_alarm_record_id"
        private const val WAKE_LOCK_TIMEOUT_MS = 15_000L
        private const val MAX_SOUND_WAIT_MS = 15_000L
        private const val PREFS = "timer_countdown_state"
    }

    sealed class TimerServiceState {
        data object IDLE : TimerServiceState()
        data class RUNNING(
            val totalSeconds: Int,
            val remainingSeconds: Int,
            val endTimeMs: Long,
            val tag: String?,
            val alarmRecordId: Long? = null
        ) : TimerServiceState()
        data class PAUSED(
            val totalSeconds: Int,
            val remainingSeconds: Int,
            val tag: String?,
            val alarmRecordId: Long? = null
        ) : TimerServiceState()
        data class COMPLETED(
            val totalSeconds: Int,
            val tag: String?,
            val alarmRecordId: Long? = null
        ) : TimerServiceState()
    }

    @Inject
    lateinit var preferencesManager: PreferencesManager

    @Inject
    lateinit var timerSessionRepository: TimerSessionRepository

    @Inject
    lateinit var alarmRecordRepository: AlarmRecordRepository

    @Inject
    lateinit var heartRateRepository: HeartRateRepository

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val binder = LocalBinder()
    private val completionGuard = TimerCompletionGuard()

    private val _serviceState = MutableStateFlow<TimerServiceState>(TimerServiceState.IDLE)
    val serviceState: StateFlow<TimerServiceState> = _serviceState

    private var countdownJob: Job? = null
    @Volatile private var totalSeconds = 0
    @Volatile private var remainingSeconds = 0
    @Volatile private var endTimeMs = 0L
    @Volatile private var tag: String? = null
    @Volatile private var alarmRecordId: Long? = null
    @Volatile private var startedAtMillis = 0L
    private var alarmPendingIntent: PendingIntent? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaPlayer: MediaPlayer? = null
    private var lastTimerNotificationAt = 0L

    inner class LocalBinder : Binder() {
        fun getService(): TimerCountdownService = this@TimerCountdownService
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        mediaPlayer = MediaPlayer()
        restorePersistedState()
        Log.d(TAG, "Service created")
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafely(createRunningNotification())
        when (intent?.action) {
            ACTION_START -> {
                val seconds = intent.getIntExtra(EXTRA_TOTAL_SECONDS, 0)
                val timerTag = intent.getStringExtra(EXTRA_TAG)
                val recordId = intent.getLongExtra(EXTRA_ALARM_RECORD_ID, 0L).takeIf { it > 0L }
                if (seconds > 0) startCountdown(seconds, timerTag, recordId)
            }
            ACTION_PAUSE -> pauseCountdown()
            ACTION_RESUME -> resumeCountdown()
            ACTION_STOP -> stopCountdown()
            ACTION_ALARM_FIRE -> {
                if (_serviceState.value is TimerServiceState.RUNNING || endTimeMs > 0L) {
                    onTimerComplete()
                } else {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            null -> {
                if (_serviceState.value is TimerServiceState.RUNNING) {
                    startTickLoop()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "Service destroying")
        countdownJob?.cancel()
        releaseWakeLock()
        try { mediaPlayer?.release() } catch (_: Exception) {}
        serviceScope.cancel()
    }

    private fun startCountdown(totalSecs: Int, timerTag: String?, recordId: Long?) {
        val previousAlarmRecordId = alarmRecordId
        countdownJob?.cancel()
        cancelExactAlarm()
        if (previousAlarmRecordId != null && previousAlarmRecordId != recordId) {
            serviceScope.launch {
                alarmRecordRepository.markCanceled(previousAlarmRecordId)
            }
        }
        completionGuard.reset()

        this.totalSeconds = totalSecs
        this.remainingSeconds = totalSecs
        this.tag = timerTag
        this.alarmRecordId = recordId
        this.endTimeMs = System.currentTimeMillis() + totalSecs.toLong() * 1000L
        this.startedAtMillis = System.currentTimeMillis()

        _serviceState.value = TimerServiceState.RUNNING(totalSeconds, remainingSeconds, endTimeMs, tag, alarmRecordId)
        persistState(running = true)
        startForegroundSafely(createRunningNotification())
        setExactAlarm(endTimeMs)
        startTickLoop()
    }

    private fun startTickLoop() {
        countdownJob?.cancel()
        countdownJob = serviceScope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                val remaining = ((endTimeMs - now) / 1000).toInt().coerceAtLeast(0)

                if (remaining <= 0) {
                    this@TimerCountdownService.remainingSeconds = 0
                    onTimerComplete()
                    break
                }

                this@TimerCountdownService.remainingSeconds = remaining
                _serviceState.value = TimerServiceState.RUNNING(
                    totalSeconds, remaining, endTimeMs, tag, alarmRecordId
                )
                updateRunningNotification()
                delay(1000L)
            }
        }
    }

    private fun pauseCountdown() {
        countdownJob?.cancel()
        cancelExactAlarm()

        val pausedRemaining = remainingSeconds
        _serviceState.value = TimerServiceState.PAUSED(totalSeconds, pausedRemaining, tag, alarmRecordId)
        persistState(running = false, paused = true)
        updatePausedNotification(pausedRemaining)
    }

    private fun resumeCountdown() {
        this.endTimeMs = System.currentTimeMillis() + remainingSeconds.toLong() * 1000L

        _serviceState.value = TimerServiceState.RUNNING(
            totalSeconds, remainingSeconds, endTimeMs, tag, alarmRecordId
        )
        persistState(running = true)
        setExactAlarm(endTimeMs)
        startTickLoop()
    }

    private fun stopCountdown() {
        val canceledAlarmRecordId = alarmRecordId
        val elapsedSeconds = (totalSeconds - remainingSeconds).coerceAtLeast(0)
        val start = startedAtMillis
        val end = System.currentTimeMillis()
        val sessionTag = tag
        countdownJob?.cancel()
        cancelExactAlarm()
        releaseWakeLock()
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        if (canceledAlarmRecordId != null) {
            serviceScope.launch {
                alarmRecordRepository.markCanceled(canceledAlarmRecordId)
            }
        } else if (TimerHeartRateStats.isMeaningfulDuration(elapsedSeconds) && start > 0L) {
            serviceScope.launch {
                saveSessionWithHeartRate(elapsedSeconds, sessionTag, start, end)
            }
        }
        alarmRecordId = null
        startedAtMillis = 0L
        clearPersistedState()
        _serviceState.value = TimerServiceState.IDLE
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun onTimerComplete() {
        if (!completionGuard.tryComplete()) return

        countdownJob?.cancel()
        cancelExactAlarm()
        acquireWakeLock()

        val completedAlarmRecordId = alarmRecordId
        _serviceState.value = TimerServiceState.COMPLETED(totalSeconds, tag, completedAlarmRecordId)

        vibrate()
        playCompletionSound()

        val start = startedAtMillis.takeIf { it > 0L } ?: (System.currentTimeMillis() - totalSeconds * 1000L)
        val end = System.currentTimeMillis()
        serviceScope.launch {
            saveSessionWithHeartRate(totalSeconds, tag, start, end)
            completedAlarmRecordId?.let {
                alarmRecordRepository.markFired(it)
            }
            if (preferencesManager.cachedAutoCloudSync) {
                AutoSyncWorker.enqueueOnce(this@TimerCountdownService)
            }
        }

        showCompletionNotification()
        clearPersistedState()

        serviceScope.launch {
            waitForSoundOrTimeout()
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_DETACH)
            alarmRecordId = null
            _serviceState.value = TimerServiceState.IDLE
            stopSelf()
        }
    }

    private suspend fun waitForSoundOrTimeout() {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < MAX_SOUND_WAIT_MS) {
            val playing = try {
                mediaPlayer?.isPlaying == true
            } catch (_: Exception) {
                false
            }
            if (!playing && System.currentTimeMillis() - started > 800L) {
                break
            }
            delay(200L)
        }
    }

    private fun setExactAlarm(triggerTime: Long) {
        cancelExactAlarm()
        try {
            val alarmManager = getSystemService(ALARM_SERVICE) as AlarmManager
            val intent = Intent(this, TimerAlarmReceiver::class.java).apply {
                action = ACTION_ALARM_FIRE
            }
            alarmPendingIntent = PendingIntent.getBroadcast(
                this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP, triggerTime, alarmPendingIntent!!
                )
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerTime, alarmPendingIntent!!)
            }
            Log.d(TAG, "Exact alarm set for trigger at $triggerTime")
        } catch (e: SecurityException) {
            Log.e(TAG, "No permission to set exact alarm — timer relies on foreground service tick", e)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set exact alarm", e)
        }
    }

    private fun cancelExactAlarm() {
        try {
            alarmPendingIntent?.let {
                (getSystemService(ALARM_SERVICE) as AlarmManager).cancel(it)
                it.cancel()
            }
            alarmPendingIntent = null
        } catch (_: Exception) {}
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "$packageName:timer_wakelock"
            ).apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
            Log.d(TAG, "WakeLock acquired")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to acquire WakeLock", e)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let {
                if (it.isHeld) it.release()
                Log.d(TAG, "WakeLock released")
            }
            wakeLock = null
        } catch (_: Exception) {}
    }

    private fun playCompletionSound() {
        try {
            mediaPlayer?.apply {
                reset()
                val uriString = preferencesManager.cachedTimerSoundUri
                val uri: Uri = if (!uriString.isNullOrEmpty()) Uri.parse(uriString)
                    else RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                setDataSource(this@TimerCountdownService, uri)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setOnPreparedListener { player ->
                    try {
                        player.start()
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to start prepared sound", e)
                    }
                }
                setOnErrorListener { _, _, _ ->
                    playFallbackSound()
                    true
                }
                prepareAsync()
            }
            Log.d(TAG, "Completion sound preparing")
        } catch (e: Exception) {
            Log.e(TAG, "Custom sound failed, falling back to default", e)
            playFallbackSound()
        }
    }

    private fun playFallbackSound() {
        try {
            mediaPlayer?.apply {
                reset()
                setDataSource(
                    this@TimerCountdownService,
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                )
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setOnPreparedListener { it.start() }
                prepareAsync()
            }
        } catch (e2: Exception) {
            Log.e(TAG, "Default sound also failed", e2)
        }
    }

    private fun vibrate() {
        try {
            val vibrator = getSystemService(VIBRATOR_SERVICE) as? android.os.Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 200, 500), -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(longArrayOf(0, 500, 200, 500), -1)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Vibration failed", e)
        }
    }

    @SuppressLint("NotificationPermission")
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val runningChannel = NotificationChannel(
                CHANNEL_ID,
                "倒计时",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "倒计时提醒"
                setShowBadge(false)
            }
            val alertChannel = NotificationChannel(
                ALERT_CHANNEL_ID,
                "倒计时结束",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "倒计时或闹钟结束提醒"
                setShowBadge(true)
                enableVibration(true)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(runningChannel)
            manager.createNotificationChannel(alertChannel)
        }
    }

    private fun startForegroundSafely(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start foreground with type, falling back", e)
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createRunningNotification(): Notification {
        return buildTimerNotification(
            contentText = "剩余 ${formatTime(remainingSeconds)}",
            ongoing = true,
            actions = listOf(
                NotificationAction(android.R.drawable.ic_media_pause, "暂停", ACTION_PAUSE),
                NotificationAction(android.R.drawable.ic_menu_close_clear_cancel, "取消", ACTION_STOP)
            )
        )
    }

    private fun updateRunningNotification(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!NotificationThrottle.shouldUpdateTimer(now, lastTimerNotificationAt, force)) {
            return
        }
        lastTimerNotificationAt = now
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, createRunningNotification())
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update running notification", e)
        }
    }

    private fun updatePausedNotification(pausedRemaining: Int) {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(
                NOTIFICATION_ID,
                buildTimerNotification(
                    contentText = "已暂停 - 剩余 ${formatTime(pausedRemaining)}",
                    ongoing = true,
                    actions = listOf(
                        NotificationAction(android.R.drawable.ic_media_play, "继续", ACTION_RESUME),
                        NotificationAction(android.R.drawable.ic_delete, "取消", ACTION_STOP)
                    )
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update paused notification", e)
        }
    }

    private fun showCompletionNotification() {
        try {
            val durationText = formatDuration(totalSeconds)
            val isAlarm = alarmRecordId != null
            val alarmLabel = tag?.removePrefix("闹钟：")
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(
                NOTIFICATION_ID,
                buildTimerNotification(
                    title = if (isAlarm) {
                        "${alarmLabel ?: "智能闹钟"}时间到了"
                    } else {
                        "${tag?.let { "$it — " } ?: ""}倒计时结束!"
                    },
                    contentText = if (isAlarm) "闹钟提醒" else "时长 $durationText",
                    ongoing = false,
                    alert = true
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show completion notification", e)
        }
    }

    private data class NotificationAction(
        val icon: Int,
        val title: String,
        val action: String
    )

    @SuppressLint("NotificationPermission")
    private fun buildTimerNotification(
        title: String = defaultNotificationTitle(),
        contentText: String,
        ongoing: Boolean,
        actions: List<NotificationAction> = emptyList(),
        alert: Boolean = false
    ): Notification {
        val contentIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this, NOTIFICATION_ID, contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, if (alert) ALERT_CHANNEL_ID else CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(contentPendingIntent)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(!alert)
            .setPriority(if (alert) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)

        if (!ongoing) {
            builder.setAutoCancel(true)
        }

        actions.forEachIndexed { index, action ->
            val actionIntent = Intent(this, TimerCountdownService::class.java).apply {
                this.action = action.action
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val actionPendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    this, NOTIFICATION_ID + 10 + index, actionIntent, flags
                )
            } else {
                PendingIntent.getService(
                    this, NOTIFICATION_ID + 10 + index, actionIntent, flags
                )
            }
            builder.addAction(action.icon, action.title, actionPendingIntent)
        }

        return builder.build()
    }

    private fun persistState(running: Boolean, paused: Boolean = false) {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("running", running)
            .putBoolean("paused", paused)
            .putInt("total", totalSeconds)
            .putInt("remaining", remainingSeconds)
            .putLong("end", endTimeMs)
            .putString("tag", tag)
            .putLong("alarmId", alarmRecordId ?: -1L)
            .putLong("startedAt", startedAtMillis)
            .apply()
    }

    private fun restorePersistedState() {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("running", false) && !prefs.getBoolean("paused", false)) return
        totalSeconds = prefs.getInt("total", 0)
        remainingSeconds = prefs.getInt("remaining", 0)
        endTimeMs = prefs.getLong("end", 0L)
        tag = prefs.getString("tag", null)
        alarmRecordId = prefs.getLong("alarmId", -1L).takeIf { it > 0L }
        startedAtMillis = prefs.getLong("startedAt", 0L)
        if (prefs.getBoolean("paused", false)) {
            _serviceState.value = TimerServiceState.PAUSED(totalSeconds, remainingSeconds, tag, alarmRecordId)
        } else if (endTimeMs > 0L) {
            _serviceState.value = TimerServiceState.RUNNING(totalSeconds, remainingSeconds, endTimeMs, tag, alarmRecordId)
        }
    }

    private fun clearPersistedState() {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun formatTime(totalSecs: Int): String {
        val hours = totalSecs / 3600
        val mins = (totalSecs % 3600) / 60
        val secs = totalSecs % 60
        return if (hours > 0) "%d:%02d:%02d".format(hours, mins, secs) else "%02d:%02d".format(mins, secs)
    }

    private fun formatDuration(totalSecs: Int): String {
        val hours = totalSecs / 3600
        val mins = (totalSecs % 3600) / 60
        val secs = totalSecs % 60
        return when {
            hours > 0 -> "${hours}小时${mins}分${secs}秒"
            mins > 0 -> "${mins}分${secs}秒"
            else -> "${secs}秒"
        }
    }

    private suspend fun saveSessionWithHeartRate(
        durationSeconds: Int,
        sessionTag: String?,
        startTimeMillis: Long,
        endTimeMillis: Long
    ) {
        val samples = try {
            heartRateRepository.getHeartRatesBetweenSync(startTimeMillis, endTimeMillis)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load heart-rate samples for timer session", e)
            emptyList()
        }
        val stats = TimerHeartRateStats.fromSamples(samples)
        timerSessionRepository.saveSession(
            durationSeconds = durationSeconds,
            tag = sessionTag,
            startTimeMillis = startTimeMillis,
            endTimeMillis = endTimeMillis,
            avgHeartRate = stats.avgHeartRate,
            maxHeartRate = stats.maxHeartRate,
            minHeartRate = stats.minHeartRate
        )
    }

    private fun defaultNotificationTitle(): String {
        val label = tag?.removePrefix("闹钟：")
        return if (alarmRecordId != null) {
            "闹钟${label?.let { " — $it" } ?: ""}"
        } else {
            "倒计时${tag?.let { " — $it" } ?: ""}"
        }
    }
}
