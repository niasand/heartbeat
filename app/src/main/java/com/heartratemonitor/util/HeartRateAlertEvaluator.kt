package com.heartratemonitor.util

/**
 * Heart-rate alert rules.
 *
 * Low heart rate never triggers an alert. A high-HR alert fires only when
 * [heartRate] is strictly greater than the configured max heart rate.
 */
object HeartRateAlertEvaluator {
    const val DEFAULT_COOLDOWN_MS = 30_000L

    fun isHighHeartRate(heartRate: Int, maxHeartRate: Int): Boolean {
        return heartRate > maxHeartRate
    }

    fun shouldTriggerHighAlert(
        heartRate: Int,
        maxHeartRate: Int,
        highAlertEnabled: Boolean,
        nowMillis: Long,
        lastAlertTimeMillis: Long,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS
    ): Boolean {
        if (!highAlertEnabled) return false
        if (!HeartRateValidator.isValid(heartRate)) return false
        if (!isHighHeartRate(heartRate, maxHeartRate)) return false
        if (nowMillis - lastAlertTimeMillis < cooldownMs) return false
        return true
    }
}
