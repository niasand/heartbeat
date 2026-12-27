package com.heartratemonitor.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartRateDataParseTest {

    @Test
    fun parsesUint8HeartRate() {
        val data = byteArrayOf(0x00, 72)
        val parsed = HeartRateData.parseMeasurement(data, timestamp = 1L)
        assertEquals(72, parsed.value)
        assertFalse(parsed.sensorContactSupported)
        assertTrue(parsed.rrIntervalsMs.isEmpty())
    }

    @Test
    fun parsesUint16HeartRate() {
        val data = byteArrayOf(0x01, 0x2C, 0x01) // 300
        assertEquals(300, HeartRateData.parseFromBLEData(data))
    }

    @Test
    fun parsesSensorContactAndRrIntervals() {
        // flags: UINT8 + contact detected + contact supported + RR present
        // HR = 80
        // RR raw 1024 = 1000ms, raw 512 = 500ms
        val data = byteArrayOf(
            0x16,
            80,
            0x00, 0x04,
            0x00, 0x02
        )
        val parsed = HeartRateData.parseMeasurement(data, timestamp = 2L)
        assertEquals(80, parsed.value)
        assertTrue(parsed.sensorContactSupported)
        assertTrue(parsed.sensorContactDetected)
        assertEquals(listOf(1000, 500), parsed.rrIntervalsMs)
    }

    @Test
    fun contactSupportedButNotDetected() {
        val data = byteArrayOf(0x04, 66)
        val parsed = HeartRateData.parseMeasurement(data)
        assertTrue(parsed.sensorContactSupported)
        assertFalse(parsed.sensorContactDetected)
    }
}
