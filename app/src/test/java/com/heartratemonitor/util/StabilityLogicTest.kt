package com.heartratemonitor.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StabilityLogicTest {

    @Test
    fun syncWatermarkUsesMaxUploadedTimestamp() {
        val next = SyncWatermark.nextWatermark(
            previous = 1000L,
            uploadedTimestamps = listOf(1200L, 1800L, 1500L)
        )
        assertEquals(1800L, next)
    }

    @Test
    fun syncWatermarkDoesNotMoveBackwardOrUseEmptyUpload() {
        assertEquals(2000L, SyncWatermark.nextWatermark(2000L, emptyList()))
        assertEquals(2000L, SyncWatermark.nextWatermark(2000L, listOf(1500L)))
    }

    @Test
    fun timerCompletionGuardIsAtomic() {
        val guard = TimerCompletionGuard()
        assertTrue(guard.tryComplete())
        assertFalse(guard.tryComplete())
        guard.reset()
        assertTrue(guard.tryComplete())
    }

    @Test
    fun thresholdValidatorRequiresOrderedRange() {
        assertTrue(ThresholdValidator.isValidRange(60, 180))
        assertFalse(ThresholdValidator.isValidRange(180, 60))
        assertFalse(ThresholdValidator.isValidRange(10, 180))
        assertFalse(ThresholdValidator.isValidRange(60, 300))
    }

    @Test
    fun heartRateValidatorAcceptsPhysiologicalWindow() {
        assertTrue(HeartRateValidator.isValid(30))
        assertTrue(HeartRateValidator.isValid(300))
        assertFalse(HeartRateValidator.isValid(0))
        assertFalse(HeartRateValidator.isValid(301))
    }
}
