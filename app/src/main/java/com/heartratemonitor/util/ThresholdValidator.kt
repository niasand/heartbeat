package com.heartratemonitor.util

object ThresholdValidator {
    const val MIN_BPM = 30
    const val MAX_BPM = 240

    fun isValidRange(low: Int, high: Int): Boolean {
        return low in MIN_BPM..MAX_BPM && high in MIN_BPM..MAX_BPM && low < high
    }

    fun sanitizePair(low: Int, high: Int, fallbackLow: Int, fallbackHigh: Int): Pair<Int, Int> {
        return if (isValidRange(low, high)) low to high else fallbackLow to fallbackHigh
    }
}
