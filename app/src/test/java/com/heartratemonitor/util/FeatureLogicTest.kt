package com.heartratemonitor.util

import com.heartratemonitor.data.entity.HeartRateEntity
import com.heartratemonitor.data.entity.TimerSessionEntity
import com.heartratemonitor.data.pref.PairedDeviceStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureLogicTest {

    @Test
    fun zonesFollowPercentOfMaxHr() {
        assertEquals(0, HeartRateZones.zoneFor(90, 190))
        assertEquals(1, HeartRateZones.zoneFor(100, 190))
        assertEquals(2, HeartRateZones.zoneFor(120, 190))
        assertEquals(3, HeartRateZones.zoneFor(140, 190))
        assertEquals(4, HeartRateZones.zoneFor(160, 190))
        assertEquals(5, HeartRateZones.zoneFor(180, 190))
    }

    @Test
    fun zoneBreakdownReportsPercentAndDuration() {
        val samples = listOf(100, 100, 140, 180)
        val breakdown = HeartRateZones.breakdown(samples, 190)
        assertEquals(2, breakdown[0].sampleCount)
        assertEquals(50.0, breakdown[0].percent, 0.01)
        assertEquals(1, breakdown[2].sampleCount)
        assertEquals(1, breakdown[4].sampleCount)
    }

    @Test
    fun rmssdUsesSuccessiveDifferences() {
        val rmssd = HrvCalculator.rmssdMs(listOf(800, 810, 790))
        assertTrue(rmssd != null && rmssd > 0.0)
        assertEquals(null, HrvCalculator.rmssdMs(listOf(800)))
    }

    @Test
    fun minuteAggregatorComputesMinAvgMax() {
        val records = listOf(
            HeartRateEntity(timestamp = 60_000L, heartRate = 70),
            HeartRateEntity(timestamp = 61_000L, heartRate = 90),
            HeartRateEntity(timestamp = 120_000L, heartRate = 80)
        )
        val buckets = MinuteAggregator.aggregate(records)
        assertEquals(2, buckets.size)
        val firstMinute = buckets.first { it.minuteStartMillis == 60_000L }
        assertEquals(70, firstMinute.min)
        assertEquals(80, firstMinute.avg)
        assertEquals(90, firstMinute.max)
    }

    @Test
    fun csvExportIncludesHeaderAndEscapesTags() {
        val csv = CsvExporter.timerSessionsCsv(
            listOf(
                TimerSessionEntity(
                    timestamp = 1L,
                    durationSeconds = 40,
                    tag = "平板,支撑",
                    avgHeartRate = 120
                )
            )
        )
        assertTrue(csv.startsWith("timestamp,datetime,duration_seconds,tag"))
        assertTrue(csv.contains("\"平板,支撑\""))
        assertTrue(csv.contains("120"))
    }

    @Test
    fun timerStatsAggregateMinAvgMax() {
        val stats = TimerHeartRateStats.fromSamples(
            listOf(
                HeartRateEntity(timestamp = 1L, heartRate = 100),
                HeartRateEntity(timestamp = 2L, heartRate = 140),
                HeartRateEntity(timestamp = 3L, heartRate = 120)
            )
        )
        assertEquals(120, stats.avgHeartRate)
        assertEquals(140, stats.maxHeartRate)
        assertEquals(100, stats.minHeartRate)
        assertTrue(TimerHeartRateStats.isMeaningfulDuration(10))
    }

    @Test
    fun miniChartKeepsMinimumSpan() {
        val (min, max) = WaveformMath.clampedMiniChartRange(listOf(70, 71, 70))
        assertTrue(max - min >= 40f)
    }

    @Test
    fun waveformBreaksOnDisconnectGaps() {
        val layout = WaveformMath.layout(
            listOf(
                WaveformPoint(0L, 70),
                WaveformPoint(1000L, 72),
                WaveformPoint(10_000L, 80)
            )
        )
        assertTrue(layout[2].breakBefore)
        assertEquals(0f, layout.first().xFraction)
        assertEquals(1f, layout.last().xFraction)
    }

    @Test
    fun pairedDeviceStoreKeepsRecentFirst() {
        val first = PairedDeviceStore.remember(emptyList(), "Polar", "AA", 1L)
        val second = PairedDeviceStore.remember(first, "Wahoo", "BB", 2L)
        val again = PairedDeviceStore.remember(second, "Polar H10", "AA", 3L, 88)
        assertEquals("AA", again.first().address)
        assertEquals(88, again.first().batteryPercent)
        val roundTrip = PairedDeviceStore.deserialize(PairedDeviceStore.serialize(again))
        assertEquals(2, roundTrip.size)
        assertEquals("Polar H10", roundTrip.first().name)
    }
}
