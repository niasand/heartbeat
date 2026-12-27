package com.heartratemonitor.util

import kotlin.math.sqrt

/**
 * Rolling RMSSD (root mean square of successive RR differences) in milliseconds.
 */
object HrvCalculator {
    const val DEFAULT_WINDOW = 30

    fun rmssdMs(rrIntervalsMs: List<Int>): Double? {
        if (rrIntervalsMs.size < 2) return null
        var sumSquares = 0.0
        var pairs = 0
        for (i in 1 until rrIntervalsMs.size) {
            val prev = rrIntervalsMs[i - 1]
            val curr = rrIntervalsMs[i]
            if (prev <= 0 || curr <= 0) continue
            val diff = (curr - prev).toDouble()
            sumSquares += diff * diff
            pairs++
        }
        if (pairs == 0) return null
        return sqrt(sumSquares / pairs)
    }

    fun appendWindow(
        existing: List<Int>,
        incoming: List<Int>,
        windowSize: Int = DEFAULT_WINDOW
    ): List<Int> {
        if (incoming.isEmpty()) return existing.takeLast(windowSize)
        return (existing + incoming.filter { it in 250..2000 }).takeLast(windowSize)
    }
}
