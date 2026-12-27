package com.heartratemonitor.data.pref

data class PairedDevice(
    val name: String,
    val address: String,
    val lastConnectedAt: Long,
    val batteryPercent: Int? = null
)

object PairedDeviceStore {
    private const val RECORD_SEPARATOR = "\u001e"
    private const val FIELD_SEPARATOR = "\u001f"
    const val MAX_DEVICES = 8

    fun serialize(devices: List<PairedDevice>): String {
        return devices.joinToString(RECORD_SEPARATOR) { device ->
            listOf(
                device.name.replace(FIELD_SEPARATOR, " ").replace(RECORD_SEPARATOR, " "),
                device.address,
                device.lastConnectedAt.toString(),
                device.batteryPercent?.toString().orEmpty()
            ).joinToString(FIELD_SEPARATOR)
        }
    }

    fun deserialize(raw: String?): List<PairedDevice> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(RECORD_SEPARATOR).mapNotNull { record ->
            val parts = record.split(FIELD_SEPARATOR)
            if (parts.size < 3) return@mapNotNull null
            val address = parts[1].trim()
            if (address.isEmpty()) return@mapNotNull null
            PairedDevice(
                name = parts[0].ifBlank { "心率设备" },
                address = address,
                lastConnectedAt = parts[2].toLongOrNull() ?: 0L,
                batteryPercent = parts.getOrNull(3)?.toIntOrNull()
            )
        }.sortedByDescending { it.lastConnectedAt }
    }

    fun remember(
        existing: List<PairedDevice>,
        name: String,
        address: String,
        connectedAt: Long,
        batteryPercent: Int? = null
    ): List<PairedDevice> {
        val previous = existing.firstOrNull { it.address.equals(address, ignoreCase = true) }
        val updated = PairedDevice(
            name = name.ifBlank { previous?.name ?: "心率设备" },
            address = address,
            lastConnectedAt = connectedAt,
            batteryPercent = batteryPercent ?: previous?.batteryPercent
        )
        return (listOf(updated) + existing.filterNot { it.address.equals(address, ignoreCase = true) })
            .take(MAX_DEVICES)
    }
}
