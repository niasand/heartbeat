package com.heartratemonitor.util

import com.heartratemonitor.data.entity.HeartRateEntity

data class SessionHeartRateStats(
    val avgHeartRate: Int?,
    val maxHeartRate: Int?,
    val minHeartRate: Int?,
    val sampleCount: Int
)

object TimerHeartRateStats {
    const val MIN_MEANINGFUL_SECONDS = 10

    fun fromSamples(samples: List<HeartRateEntity>): SessionHeartRateStats {
        if (samples.isEmpty()) {
            return SessionHeartRateStats(null, null, null, 0)
        }
        val values = samples.map { it.heartRate }
        return SessionHeartRateStats(
            avgHeartRate = values.average().toInt(),
            maxHeartRate = values.max(),
            minHeartRate = values.min(),
            sampleCount = values.size
        )
    }

    fun isMeaningfulDuration(elapsedSeconds: Int): Boolean =
        elapsedSeconds >= MIN_MEANINGFUL_SECONDS
}
