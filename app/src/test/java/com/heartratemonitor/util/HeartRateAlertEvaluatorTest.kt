package com.heartratemonitor.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartRateAlertEvaluatorTest {

    private val maxHeartRate = 190
    private val now = 100_000L

    @Test
    fun lowHeartRateNeverTriggersAlertOrWarning() {
        listOf(40, 50, 59).forEach { bpm ->
            assertFalse(HeartRateAlertEvaluator.isHighHeartRate(bpm, maxHeartRate))
            assertFalse(
                HeartRateAlertEvaluator.shouldTriggerHighAlert(
                    heartRate = bpm,
                    maxHeartRate = maxHeartRate,
                    highAlertEnabled = true,
                    nowMillis = now,
                    lastAlertTimeMillis = 0L
                )
            )
        }
    }

    @Test
    fun heartRateEqualToMaxDoesNotTriggerAlert() {
        assertFalse(HeartRateAlertEvaluator.isHighHeartRate(maxHeartRate, maxHeartRate))
        assertFalse(
            HeartRateAlertEvaluator.shouldTriggerHighAlert(
                heartRate = maxHeartRate,
                maxHeartRate = maxHeartRate,
                highAlertEnabled = true,
                nowMillis = now,
                lastAlertTimeMillis = 0L
            )
        )
    }

    @Test
    fun heartRateAboveMaxTriggersAlertWhenEnabledAndCooldownElapsed() {
        assertTrue(HeartRateAlertEvaluator.isHighHeartRate(maxHeartRate + 1, maxHeartRate))
        assertTrue(
            HeartRateAlertEvaluator.shouldTriggerHighAlert(
                heartRate = maxHeartRate + 1,
                maxHeartRate = maxHeartRate,
                highAlertEnabled = true,
                nowMillis = now,
                lastAlertTimeMillis = 0L
            )
        )
    }

    @Test
    fun highAlertRespectsEnableToggleAndCooldown() {
        assertFalse(
            HeartRateAlertEvaluator.shouldTriggerHighAlert(
                heartRate = maxHeartRate + 1,
                maxHeartRate = maxHeartRate,
                highAlertEnabled = false,
                nowMillis = now,
                lastAlertTimeMillis = 0L
            )
        )
        assertFalse(
            HeartRateAlertEvaluator.shouldTriggerHighAlert(
                heartRate = maxHeartRate + 1,
                maxHeartRate = maxHeartRate,
                highAlertEnabled = true,
                nowMillis = now,
                lastAlertTimeMillis = now - 10_000L,
                cooldownMs = 30_000L
            )
        )
        assertTrue(
            HeartRateAlertEvaluator.shouldTriggerHighAlert(
                heartRate = maxHeartRate + 1,
                maxHeartRate = maxHeartRate,
                highAlertEnabled = true,
                nowMillis = now,
                lastAlertTimeMillis = now - 30_000L,
                cooldownMs = 30_000L
            )
        )
    }
}
