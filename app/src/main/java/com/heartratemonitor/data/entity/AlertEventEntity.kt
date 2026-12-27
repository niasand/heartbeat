package com.heartratemonitor.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "alert_events",
    indices = [Index(value = ["timestamp"])]
)
data class AlertEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "timestamp")
    val timestamp: Long,

    @ColumnInfo(name = "type")
    val type: String,

    @ColumnInfo(name = "heart_rate")
    val heartRate: Int? = null,

    @ColumnInfo(name = "message")
    val message: String
)

object AlertEventType {
    const val HIGH_HR = "high_hr"
    const val LOW_HR = "low_hr"
    const val DISCONNECT = "disconnect"
    const val NO_DATA = "no_data"
}
