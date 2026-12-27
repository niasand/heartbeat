package com.heartratemonitor.util

import com.heartratemonitor.data.entity.HeartRateEntity

/**
 * In-memory batching for 1Hz heart-rate samples.
 */
class HeartRateWriteBuffer(
    private val maxBatchSize: Int = 10,
    private val maxHoldMs: Long = 6_000L,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val pending = mutableListOf<HeartRateEntity>()
    private var firstBufferedAt = 0L

    @Synchronized
    fun add(heartRate: Int, timestamp: Long = clock()): Boolean {
        if (pending.isEmpty()) {
            firstBufferedAt = timestamp
        }
        pending.add(HeartRateEntity(timestamp = timestamp, heartRate = heartRate))
        return shouldFlushLocked(timestamp)
    }

    @Synchronized
    fun shouldFlush(now: Long = clock()): Boolean = shouldFlushLocked(now)

    @Synchronized
    fun drain(): List<HeartRateEntity> {
        if (pending.isEmpty()) return emptyList()
        val batch = pending.toList()
        pending.clear()
        firstBufferedAt = 0L
        return batch
    }

    @Synchronized
    fun size(): Int = pending.size

    private fun shouldFlushLocked(now: Long): Boolean {
        if (pending.isEmpty()) return false
        if (pending.size >= maxBatchSize) return true
        return now - firstBufferedAt >= maxHoldMs
    }
}
