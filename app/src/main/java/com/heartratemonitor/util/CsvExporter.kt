package com.heartratemonitor.util

import com.heartratemonitor.data.entity.HeartRateEntity
import com.heartratemonitor.data.entity.TimerSessionEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CsvExporter {
    private val dateTimeFormat
        get() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)

    fun heartRatesCsv(records: List<HeartRateEntity>): String {
        val sdf = dateTimeFormat
        return buildString {
            appendLine("timestamp,datetime,heart_rate")
            records.sortedBy { it.timestamp }.forEach { record ->
                append(record.timestamp)
                append(',')
                append(escape(sdf.format(Date(record.timestamp))))
                append(',')
                append(record.heartRate)
                appendLine()
            }
        }
    }

    fun timerSessionsCsv(sessions: List<TimerSessionEntity>): String {
        val sdf = dateTimeFormat
        return buildString {
            appendLine(
                "timestamp,datetime,duration_seconds,tag,start_time_millis,end_time_millis," +
                    "avg_heart_rate,max_heart_rate,min_heart_rate"
            )
            sessions.sortedBy { it.timestamp }.forEach { session ->
                append(session.timestamp)
                append(',')
                append(escape(sdf.format(Date(session.timestamp))))
                append(',')
                append(session.durationSeconds)
                append(',')
                append(escape(session.tag.orEmpty()))
                append(',')
                append(session.startTimeMillis ?: "")
                append(',')
                append(session.endTimeMillis ?: "")
                append(',')
                append(session.avgHeartRate ?: "")
                append(',')
                append(session.maxHeartRate ?: "")
                append(',')
                append(session.minHeartRate ?: "")
                appendLine()
            }
        }
    }

    fun escape(value: String): String {
        val needsQuotes = value.contains(',') || value.contains('"') || value.contains('\n')
        if (!needsQuotes) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }
}
