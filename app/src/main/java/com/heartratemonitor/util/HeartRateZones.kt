package com.heartratemonitor.util

/**
 * Heart-rate training zones based on a configurable max HR.
 *
 * Zone 1: 50–60%  Zone 2: 60–70%  Zone 3: 70–80%  Zone 4: 80–90%  Zone 5: 90%+
 */
object HeartRateZones {
    const val DEFAULT_MAX_HR = 190
    const val MIN_MAX_HR = 100
    const val MAX_MAX_HR = 230

    data class ZoneInfo(
        val zone: Int,
        val label: String,
        val minBpm: Int,
        val maxBpm: Int
    )

    data class ZoneBreakdown(
        val zone: Int,
        val label: String,
        val sampleCount: Int,
        val durationSeconds: Int,
        val percent: Double
    )

    fun clampMaxHr(maxHr: Int): Int = maxHr.coerceIn(MIN_MAX_HR, MAX_MAX_HR)

    fun maxHrFromAge(age: Int): Int = clampMaxHr(220 - age.coerceIn(10, 100))

    fun zoneFor(heartRate: Int, maxHr: Int): Int {
        val max = clampMaxHr(maxHr).toDouble()
        val pct = heartRate / max
        return when {
            pct < 0.50 -> 0
            pct < 0.60 -> 1
            pct < 0.70 -> 2
            pct < 0.80 -> 3
            pct < 0.90 -> 4
            else -> 5
        }
    }

    fun zoneLabel(zone: Int): String = when (zone) {
        1 -> "热身"
        2 -> "燃脂"
        3 -> "有氧"
        4 -> "无氧"
        5 -> "极限"
        else -> "恢复"
    }

    fun zoneProgress(heartRate: Int, maxHr: Int): Float {
        val max = clampMaxHr(maxHr).toFloat()
        return (heartRate / max).coerceIn(0f, 1f)
    }

    fun zones(maxHr: Int): List<ZoneInfo> {
        val max = clampMaxHr(maxHr)
        fun bpm(pct: Double) = (max * pct).toInt()
        return listOf(
            ZoneInfo(1, zoneLabel(1), bpm(0.50), bpm(0.60) - 1),
            ZoneInfo(2, zoneLabel(2), bpm(0.60), bpm(0.70) - 1),
            ZoneInfo(3, zoneLabel(3), bpm(0.70), bpm(0.80) - 1),
            ZoneInfo(4, zoneLabel(4), bpm(0.80), bpm(0.90) - 1),
            ZoneInfo(5, zoneLabel(5), bpm(0.90), max)
        )
    }

    fun breakdown(
        samples: List<Int>,
        maxHr: Int,
        sampleIntervalSeconds: Int = 1
    ): List<ZoneBreakdown> {
        if (samples.isEmpty()) {
            return (1..5).map { zone ->
                ZoneBreakdown(zone, zoneLabel(zone), 0, 0, 0.0)
            }
        }
        val counts = IntArray(6)
        samples.forEach { hr ->
            val zone = zoneFor(hr, maxHr)
            if (zone in 1..5) counts[zone]++
        }
        val total = samples.size.coerceAtLeast(1)
        return (1..5).map { zone ->
            val count = counts[zone]
            ZoneBreakdown(
                zone = zone,
                label = zoneLabel(zone),
                sampleCount = count,
                durationSeconds = count * sampleIntervalSeconds,
                percent = count * 100.0 / total
            )
        }
    }
}
