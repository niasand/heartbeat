package com.heartratemonitor.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "timer_sessions",
    indices = [Index(value = ["timestamp"], unique = true)]
)
data class TimerSessionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "timestamp")
    val timestamp: Long,

    @ColumnInfo(name = "duration_seconds")
    val durationSeconds: Int,

    @ColumnInfo(name = "tag")
    val tag: String? = null,

    @ColumnInfo(name = "start_time_millis")
    val startTimeMillis: Long? = null,

    @ColumnInfo(name = "end_time_millis")
    val endTimeMillis: Long? = null,

    @ColumnInfo(name = "avg_heart_rate")
    val avgHeartRate: Int? = null,

    @ColumnInfo(name = "max_heart_rate")
    val maxHeartRate: Int? = null,

    @ColumnInfo(name = "min_heart_rate")
    val minHeartRate: Int? = null
)
