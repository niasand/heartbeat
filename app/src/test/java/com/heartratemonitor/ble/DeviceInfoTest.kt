package com.heartratemonitor.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceInfoTest {

    @Test
    fun wahooNameMatchesRegardlessOfCase() {
        assertTrue(DeviceInfo("Wahoo TICKR", "00:11").isCorosDevice())
        assertTrue(DeviceInfo("WAHOO TICKR", "00:11").isCorosDevice())
        assertTrue(DeviceInfo("wahoo tickr", "00:11").isCorosDevice())
    }

    @Test
    fun unknownDeviceDoesNotMatch() {
        assertFalse(DeviceInfo("未知设备", "00:11").isCorosDevice())
        assertFalse(DeviceInfo("Random Speaker", "00:11").isCorosDevice())
    }
}
