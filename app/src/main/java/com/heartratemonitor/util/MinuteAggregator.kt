package com.heartratemonitor.util

import com.heartratemonitor.data.entity.HeartRateEntity

data class MinuteHeartRateBucket(
    val minuteStartMillis: Long,
    val min: Int,
    val avg: Int,
    val max: Int,
    val count: Int
)

object MinuteAggregator {
    fun aggregate(records: List<HeartRateEntity>): List<MinuteHeartRateBucket> {
        if (records.isEmpty()) return emptyList()
        return records
            .groupBy { it.timestamp / 60_000L * 60_000L }
            .map { (minute, items) ->
                val values = items.map { it.heartRate }
                MinuteHeartRateBucket(
                    minuteStartMillis = minute,
                    min = values.min(),
                    avg = values.average().toInt(),
                    max = values.max(),
                    count = values.size
                )
            }
            .sortedByDescending { it.minuteStartMillis }
    }
}
