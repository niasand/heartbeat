package com.heartratemonitor.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

/**
 * Manifest-registered receiver so exact alarms still fire after process death.
 */
class TimerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TimerCountdownService.ACTION_ALARM_FIRE) return
        Log.d(TAG, "Alarm fired, starting timer service")
        val serviceIntent = Intent(context, TimerCountdownService::class.java).apply {
            action = TimerCountdownService.ACTION_ALARM_FIRE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(serviceIntent)
        } else {
            context.startService(serviceIntent)
        }
    }

    companion object {
        private const val TAG = "TimerAlarmReceiver"
    }
}
