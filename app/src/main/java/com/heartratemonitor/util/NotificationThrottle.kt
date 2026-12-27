package com.heartratemonitor.util

object NotificationThrottle {
    const val MIN_INTERVAL_MS = 5_000L
    const val BPM_DELTA = 5
    const val TIMER_INTERVAL_MS = 10_000L

    fun shouldUpdateHeartRate(
        now: Long,
        lastUpdateAt: Long,
        lastBpm: Int,
        newBpm: Int,
        force: Boolean = false,
        minIntervalMs: Long = MIN_INTERVAL_MS,
        bpmDelta: Int = BPM_DELTA
    ): Boolean {
        if (force) return true
        if (lastUpdateAt <= 0L) return true
        if (kotlin.math.abs(newBpm - lastBpm) >= bpmDelta) return true
        return now - lastUpdateAt >= minIntervalMs
    }

    fun shouldUpdateTimer(
        now: Long,
        lastUpdateAt: Long,
        force: Boolean = false,
        minIntervalMs: Long = TIMER_INTERVAL_MS
    ): Boolean {
        if (force) return true
        if (lastUpdateAt <= 0L) return true
        return now - lastUpdateAt >= minIntervalMs
    }
}
