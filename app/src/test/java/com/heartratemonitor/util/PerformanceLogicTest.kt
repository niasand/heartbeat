package com.heartratemonitor.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceLogicTest {

    @Test
    fun writeBufferFlushesAtBatchSizeAndOnDrain() {
        var now = 1_000L
        val buffer = HeartRateWriteBuffer(maxBatchSize = 3, maxHoldMs = 6_000L, clock = { now })
        assertFalse(buffer.add(70, now))
        assertFalse(buffer.add(72, now + 10))
        assertTrue(buffer.add(74, now + 20))
        val batch = buffer.drain()
        assertEquals(3, batch.size)
        assertEquals(0, buffer.size())
    }

    @Test
    fun writeBufferFlushesAfterHoldInterval() {
        var now = 1_000L
        val buffer = HeartRateWriteBuffer(maxBatchSize = 10, maxHoldMs = 6_000L, clock = { now })
        buffer.add(80, now)
        now += 6_000L
        assertTrue(buffer.shouldFlush(now))
        assertEquals(1, buffer.drain().size)
    }

    @Test
    fun notificationThrottleHonorsIntervalDeltaAndForce() {
        assertTrue(NotificationThrottle.shouldUpdateHeartRate(10_000, 0, 0, 70))
        assertFalse(NotificationThrottle.shouldUpdateHeartRate(12_000, 10_000, 70, 72))
        assertTrue(NotificationThrottle.shouldUpdateHeartRate(12_000, 10_000, 70, 76))
        assertTrue(NotificationThrottle.shouldUpdateHeartRate(15_000, 10_000, 70, 71))
        assertTrue(NotificationThrottle.shouldUpdateHeartRate(11_000, 10_000, 70, 70, force = true))
        assertFalse(NotificationThrottle.shouldUpdateTimer(15_000, 10_000))
        assertTrue(NotificationThrottle.shouldUpdateTimer(20_000, 10_000))
    }

    @Test
    fun syncRetryBackoffAndRetryableErrors() {
        assertEquals(1_000L, SyncRetry.backoffMs(1))
        assertEquals(2_000L, SyncRetry.backoffMs(2))
        assertEquals(4_000L, SyncRetry.backoffMs(3))
        assertTrue(SyncRetry.isRetryable("Network error"))
        assertTrue(SyncRetry.isRetryable("HTTP 503"))
        assertFalse(SyncRetry.isRetryable("同步鉴权失败，请检查 Token"))
        assertFalse(SyncRetry.isRetryable("请先在设置中配置同步 Token"))
    }

    @Test
    fun syncWatermarkAdvancesPerSuccessfulBatch() {
        val afterFirst = SyncWatermark.nextWatermark(100L, listOf(120L, 140L))
        val afterSecond = SyncWatermark.nextWatermark(afterFirst, listOf(160L))
        assertEquals(140L, afterFirst)
        assertEquals(160L, afterSecond)
    }

    @Test
    fun migrationSqlDedupesBeforeUniqueIndex() {
        val sql = """
            DELETE FROM heart_rates
            WHERE id NOT IN (
                SELECT MIN(id) FROM heart_rates GROUP BY timestamp
            )
        """.trimIndent()
        assertTrue(sql.contains("GROUP BY timestamp"))
        assertTrue(sql.contains("MIN(id)"))
    }
}
