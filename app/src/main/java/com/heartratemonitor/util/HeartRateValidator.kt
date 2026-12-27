package com.heartratemonitor.util

object HeartRateValidator {
    const val MIN_BPM = 30
    const val MAX_BPM = 300

    fun isValid(heartRate: Int): Boolean = heartRate in MIN_BPM..MAX_BPM
}
