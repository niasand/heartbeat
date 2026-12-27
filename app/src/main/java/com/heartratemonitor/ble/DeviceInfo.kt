package com.heartratemonitor.ble

/**
 * BLE设备信息
 */
data class DeviceInfo(
    val name: String,
    val address: String
) {
    fun isCorosDevice(): Boolean {
        val upperName = name.uppercase()

        if (upperName == "未知设备" || upperName.isBlank()) {
            return false
        }

        val supportedKeywords = listOf(
            "COROS",
            "POLAR",
            "EPIC",
            "HEART",
            "HRM",
            "心率带",
            "HR-",
            "HR ",
            "PULSE",
            "CHEST",
            "STRAP",
            "MONITOR",
            "BAND",
            "SENSOR",
            "WAHOO",
            "GARMIN",
            "SUUNTO"
        )

        return supportedKeywords.any { upperName.contains(it) }
    }
}
