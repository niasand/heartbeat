package com.heartratemonitor.util

object SyncRetry {
    const val MAX_ATTEMPTS = 3

    fun backoffMs(attempt: Int): Long {
        val safeAttempt = attempt.coerceAtLeast(1)
        return (1_000L * (1 shl (safeAttempt - 1))).coerceAtMost(8_000L)
    }

    fun isRetryable(message: String?): Boolean {
        if (message.isNullOrBlank()) return true
        val normalized = message.lowercase()
        if (normalized.contains("401") || normalized.contains("403") || normalized.contains("鉴权")) {
            return false
        }
        if (normalized.contains("请先在设置中配置")) return false
        return normalized.contains("network") ||
            normalized.contains("http 5") ||
            normalized.contains("timeout") ||
            normalized.contains("failed")
    }
}
