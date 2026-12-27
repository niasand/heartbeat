package com.heartratemonitor.ble

/**
 * 心率数据模型
 */
data class HeartRateData(
    val value: Int,
    val timestamp: Long = System.currentTimeMillis(),
    val sensorContactSupported: Boolean = false,
    val sensorContactDetected: Boolean = false,
    val rrIntervalsMs: List<Int> = emptyList(),
    val energyExpended: Int? = null
) {
    companion object {
        // BLE Heart Rate Service UUID
        val HEART_RATE_SERVICE_UUID = java.util.UUID.fromString("0000180D-0000-1000-8000-00805F9B34FB")
        // Heart Rate Measurement Characteristic UUID
        val HEART_RATE_MEASUREMENT_UUID = java.util.UUID.fromString("00002A37-0000-1000-8000-00805F9B34FB")
        val BATTERY_SERVICE_UUID = java.util.UUID.fromString("0000180F-0000-1000-8000-00805F9B34FB")
        val BATTERY_LEVEL_UUID = java.util.UUID.fromString("00002A19-0000-1000-8000-00805F9B34FB")

        /**
         * 从BLE数据解析心率值
         * 遵循Bluetooth Heart Rate Profile标准
         */
        fun parseFromBLEData(data: ByteArray): Int = parseMeasurement(data).value

        /**
         * Parse a Heart Rate Measurement (0x2A37) payload per Bluetooth SIG spec.
         */
        fun parseMeasurement(data: ByteArray, timestamp: Long = System.currentTimeMillis()): HeartRateData {
            if (data.size < 2) {
                throw IllegalArgumentException("Invalid heart rate data size: ${data.size}")
            }

            val flags = data[0].toInt() and 0xFF
            val is16Bit = (flags and 0x01) != 0
            val contactDetectedBit = (flags and 0x02) != 0
            val contactSupported = (flags and 0x04) != 0
            val energyPresent = (flags and 0x08) != 0
            val rrPresent = (flags and 0x10) != 0

            var index = 1
            val heartRate = if (is16Bit) {
                if (data.size < 3) {
                    throw IllegalArgumentException("Invalid 16-bit heart rate payload")
                }
                val value = (data[2].toInt() and 0xFF shl 8) or (data[1].toInt() and 0xFF)
                index = 3
                value
            } else {
                val value = data[1].toInt() and 0xFF
                index = 2
                value
            }

            var energyExpended: Int? = null
            if (energyPresent) {
                if (data.size < index + 2) {
                    throw IllegalArgumentException("Energy expended field truncated")
                }
                energyExpended = (data[index + 1].toInt() and 0xFF shl 8) or (data[index].toInt() and 0xFF)
                index += 2
            }

            val rrIntervalsMs = mutableListOf<Int>()
            if (rrPresent) {
                while (index + 1 < data.size) {
                    val raw = (data[index + 1].toInt() and 0xFF shl 8) or (data[index].toInt() and 0xFF)
                    // RR-Interval unit is 1/1024 second
                    rrIntervalsMs.add((raw * 1000) / 1024)
                    index += 2
                }
            }

            return HeartRateData(
                value = heartRate,
                timestamp = timestamp,
                sensorContactSupported = contactSupported,
                sensorContactDetected = contactSupported && contactDetectedBit,
                rrIntervalsMs = rrIntervalsMs,
                energyExpended = energyExpended
            )
        }
    }
}
