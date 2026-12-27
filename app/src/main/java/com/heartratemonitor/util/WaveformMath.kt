package com.heartratemonitor.util

data class WaveformPoint(
    val timestamp: Long,
    val heartRate: Int
)

data class WaveformLayoutPoint(
    val point: WaveformPoint,
    val xFraction: Float,
    val breakBefore: Boolean
)

object WaveformMath {
    const val DEFAULT_GAP_MS = 5_000L

    fun layout(
        points: List<WaveformPoint>,
        gapMs: Long = DEFAULT_GAP_MS
    ): List<WaveformLayoutPoint> {
        if (points.isEmpty()) return emptyList()
        val ordered = points.sortedBy { it.timestamp }
        val start = ordered.first().timestamp
        val end = ordered.last().timestamp
        val span = (end - start).coerceAtLeast(1L).toFloat()
        return ordered.mapIndexed { index, point ->
            val breakBefore = index > 0 && (point.timestamp - ordered[index - 1].timestamp) > gapMs
            val fraction = if (ordered.size == 1) 0.5f else (point.timestamp - start) / span
            WaveformLayoutPoint(point, fraction.coerceIn(0f, 1f), breakBefore)
        }
    }

    fun clampedMiniChartRange(samples: List<Int>, minSpan: Int = 40): Pair<Float, Float> {
        if (samples.isEmpty()) return 60f to 100f
        val minVal = samples.min().toFloat()
        val maxVal = samples.max().toFloat()
        val span = (maxVal - minVal).coerceAtLeast(minSpan.toFloat())
        val mid = (minVal + maxVal) / 2f
        val half = span / 2f
        return (mid - half) to (mid + half)
    }
}
