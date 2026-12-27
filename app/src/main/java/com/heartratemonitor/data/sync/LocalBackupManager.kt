package com.heartratemonitor.data.sync

import android.content.Context
import android.util.JsonReader
import android.util.JsonWriter
import android.util.Log
import com.google.gson.Gson
import com.heartratemonitor.data.dao.AlarmRecordDao
import com.heartratemonitor.data.dao.HeartRateDao
import com.heartratemonitor.data.dao.TimerSessionDao
import com.heartratemonitor.data.entity.AlarmRecordEntity
import com.heartratemonitor.data.entity.HeartRateEntity
import com.heartratemonitor.data.entity.TimerSessionEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 本地备份管理器
 * 将心率数据和计时记录按分页流式写入 JSON，避免整表进内存。
 */
@Singleton
class LocalBackupManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val gson = Gson()
    @Volatile private var lastBackupAt = 0L

    private val backupDir: File
        get() = File(context.filesDir, "backup").also { it.mkdirs() }

    private val heartRateBackupFile: File
        get() = File(backupDir, "heart_rates.json")

    private val timerSessionBackupFile: File
        get() = File(backupDir, "timer_sessions.json")

    private val alarmRecordBackupFile: File
        get() = File(backupDir, "alarm_records.json")

    private val backupMetaFile: File
        get() = File(backupDir, "meta.json")

    data class BackupMeta(val timestamp: Long = 0)

    data class LocalBackupData(
        val heartRates: List<HeartRateEntity>,
        val timerSessions: List<TimerSessionEntity>,
        val alarms: List<AlarmRecordEntity>,
        val backupTime: Long
    )

    suspend fun createBackupPaged(
        heartRateDao: HeartRateDao,
        timerSessionDao: TimerSessionDao,
        alarmRecordDao: AlarmRecordDao,
        force: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!force && lastBackupAt > 0L && now - lastBackupAt < BACKUP_MIN_INTERVAL_MS && hasLocalBackup()) {
            return@withContext true
        }
        try {
            writeHeartRates(heartRateDao)
            writeTimerSessions(timerSessionDao)
            writeAlarms(alarmRecordDao)
            writeMeta(now)
            lastBackupAt = now
            Log.d(TAG, "Local paged backup created")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Local backup failed", e)
            false
        }
    }

    fun hasLocalBackup(): Boolean {
        return heartRateBackupFile.exists() && timerSessionBackupFile.exists()
    }

    fun getBackupTimeString(): String? {
        val time = getBackupTimestamp() ?: return null
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA)
        return sdf.format(java.util.Date(time))
    }

    private fun getBackupTimestamp(): Long? {
        return try {
            if (backupMetaFile.exists()) {
                gson.fromJson(backupMetaFile.readText(), BackupMeta::class.java).timestamp
            } else null
        } catch (_: Exception) {
            null
        }
    }

    suspend fun readLocalBackup(): LocalBackupData? = withContext(Dispatchers.IO) {
        try {
            if (!hasLocalBackup()) return@withContext null
            val heartRates = readHeartRates()
            val timerSessions = readTimerSessions()
            val alarms = if (alarmRecordBackupFile.exists()) readAlarms() else emptyList()
            LocalBackupData(heartRates, timerSessions, alarms, getBackupTimestamp() ?: 0L)
        } catch (e: Exception) {
            Log.e(TAG, "Read local backup failed", e)
            null
        }
    }

    private suspend fun writeHeartRates(dao: HeartRateDao) {
        writeJsonArray(heartRateBackupFile) { writer ->
            var after = 0L
            while (true) {
                val page = dao.getPageAfter(after, PAGE_SIZE)
                if (page.isEmpty()) break
                page.forEach { entity ->
                    writer.beginObject()
                    writer.name("id").value(entity.id)
                    writer.name("timestamp").value(entity.timestamp)
                    writer.name("heartRate").value(entity.heartRate)
                    writer.endObject()
                }
                after = page.last().timestamp
                if (page.size < PAGE_SIZE) break
            }
        }
    }

    private suspend fun writeTimerSessions(dao: TimerSessionDao) {
        writeJsonArray(timerSessionBackupFile) { writer ->
            var after = 0L
            while (true) {
                val page = dao.getPageAfter(after, PAGE_SIZE)
                if (page.isEmpty()) break
                page.forEach { entity ->
                    writer.beginObject()
                    writer.name("id").value(entity.id)
                    writer.name("timestamp").value(entity.timestamp)
                    writer.name("durationSeconds").value(entity.durationSeconds)
                    if (entity.tag != null) writer.name("tag").value(entity.tag) else writer.name("tag").nullValue()
                    if (entity.startTimeMillis != null) writer.name("startTimeMillis").value(entity.startTimeMillis) else writer.name("startTimeMillis").nullValue()
                    if (entity.endTimeMillis != null) writer.name("endTimeMillis").value(entity.endTimeMillis) else writer.name("endTimeMillis").nullValue()
                    if (entity.avgHeartRate != null) writer.name("avgHeartRate").value(entity.avgHeartRate) else writer.name("avgHeartRate").nullValue()
                    if (entity.maxHeartRate != null) writer.name("maxHeartRate").value(entity.maxHeartRate) else writer.name("maxHeartRate").nullValue()
                    if (entity.minHeartRate != null) writer.name("minHeartRate").value(entity.minHeartRate) else writer.name("minHeartRate").nullValue()
                    writer.endObject()
                }
                after = page.last().timestamp
                if (page.size < PAGE_SIZE) break
            }
        }
    }

    private suspend fun writeAlarms(dao: AlarmRecordDao) {
        writeJsonArray(alarmRecordBackupFile) { writer ->
            var after = 0L
            while (true) {
                val page = dao.getPageAfter(after, PAGE_SIZE)
                if (page.isEmpty()) break
                page.forEach { entity ->
                    writer.beginObject()
                    writer.name("id").value(entity.id)
                    writer.name("createdAt").value(entity.createdAt)
                    writer.name("targetTimeMillis").value(entity.targetTimeMillis)
                    writer.name("durationSeconds").value(entity.durationSeconds)
                    writer.name("label").value(entity.label)
                    writer.name("status").value(entity.status)
                    if (entity.completedAt != null) writer.name("completedAt").value(entity.completedAt) else writer.name("completedAt").nullValue()
                    writer.endObject()
                }
                after = page.last().createdAt
                if (page.size < PAGE_SIZE) break
            }
        }
    }

    private fun writeMeta(timestamp: Long) {
        writeAtomically(backupMetaFile) { writer ->
            writer.beginObject()
            writer.name("timestamp").value(timestamp)
            writer.endObject()
        }
    }

    private suspend fun writeJsonArray(target: File, block: suspend (JsonWriter) -> Unit) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        FileWriter(temp).use { fileWriter ->
            JsonWriter(fileWriter).use { writer ->
                writer.beginArray()
                block(writer)
                writer.endArray()
            }
        }
        replaceAtomically(temp, target)
    }

    private fun writeAtomically(target: File, block: (JsonWriter) -> Unit) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        FileWriter(temp).use { fileWriter ->
            JsonWriter(fileWriter).use { writer ->
                block(writer)
            }
        }
        replaceAtomically(temp, target)
    }

    private fun replaceAtomically(temp: File, target: File) {
        if (target.exists() && !target.delete()) {
            throw IllegalStateException("Failed to replace ${target.name}")
        }
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    private fun readHeartRates(): List<HeartRateEntity> {
        val result = mutableListOf<HeartRateEntity>()
        JsonReader(FileReader(heartRateBackupFile)).use { reader ->
            reader.beginArray()
            while (reader.hasNext()) {
                var id = 0L
                var timestamp = 0L
                var heartRate = 0
                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "id" -> id = reader.nextLong()
                        "timestamp" -> timestamp = reader.nextLong()
                        "heartRate", "heart_rate" -> heartRate = reader.nextInt()
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                result.add(HeartRateEntity(id = id, timestamp = timestamp, heartRate = heartRate))
            }
            reader.endArray()
        }
        return result
    }

    private fun readTimerSessions(): List<TimerSessionEntity> {
        val result = mutableListOf<TimerSessionEntity>()
        JsonReader(FileReader(timerSessionBackupFile)).use { reader ->
            reader.beginArray()
            while (reader.hasNext()) {
                var id = 0L
                var timestamp = 0L
                var duration = 0
                var tag: String? = null
                var startTime: Long? = null
                var endTime: Long? = null
                var avgHr: Int? = null
                var maxHr: Int? = null
                var minHr: Int? = null
                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "id" -> id = reader.nextLong()
                        "timestamp" -> timestamp = reader.nextLong()
                        "durationSeconds", "duration_seconds" -> duration = reader.nextInt()
                        "tag" -> tag = if (reader.peek() == android.util.JsonToken.NULL) {
                            reader.nextNull(); null
                        } else reader.nextString()
                        "startTimeMillis", "start_time_millis" -> startTime = if (reader.peek() == android.util.JsonToken.NULL) {
                            reader.nextNull(); null
                        } else reader.nextLong()
                        "endTimeMillis", "end_time_millis" -> endTime = if (reader.peek() == android.util.JsonToken.NULL) {
                            reader.nextNull(); null
                        } else reader.nextLong()
                        "avgHeartRate", "avg_heart_rate" -> avgHr = if (reader.peek() == android.util.JsonToken.NULL) {
                            reader.nextNull(); null
                        } else reader.nextInt()
                        "maxHeartRate", "max_heart_rate" -> maxHr = if (reader.peek() == android.util.JsonToken.NULL) {
                            reader.nextNull(); null
                        } else reader.nextInt()
                        "minHeartRate", "min_heart_rate" -> minHr = if (reader.peek() == android.util.JsonToken.NULL) {
                            reader.nextNull(); null
                        } else reader.nextInt()
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                result.add(
                    TimerSessionEntity(
                        id = id,
                        timestamp = timestamp,
                        durationSeconds = duration,
                        tag = tag,
                        startTimeMillis = startTime,
                        endTimeMillis = endTime,
                        avgHeartRate = avgHr,
                        maxHeartRate = maxHr,
                        minHeartRate = minHr
                    )
                )
            }
            reader.endArray()
        }
        return result
    }

    private fun readAlarms(): List<AlarmRecordEntity> {
        val result = mutableListOf<AlarmRecordEntity>()
        JsonReader(FileReader(alarmRecordBackupFile)).use { reader ->
            reader.beginArray()
            while (reader.hasNext()) {
                var id = 0L
                var createdAt = 0L
                var target = 0L
                var duration = 0
                var label = ""
                var status = "scheduled"
                var completedAt: Long? = null
                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "id" -> id = reader.nextLong()
                        "createdAt", "created_at" -> createdAt = reader.nextLong()
                        "targetTimeMillis", "target_time_millis" -> target = reader.nextLong()
                        "durationSeconds", "duration_seconds" -> duration = reader.nextInt()
                        "label" -> label = reader.nextString()
                        "status" -> status = reader.nextString()
                        "completedAt", "completed_at" -> completedAt = if (reader.peek() == android.util.JsonToken.NULL) {
                            reader.nextNull(); null
                        } else reader.nextLong()
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                result.add(
                    AlarmRecordEntity(
                        id = id,
                        createdAt = createdAt,
                        targetTimeMillis = target,
                        durationSeconds = duration,
                        label = label,
                        status = status,
                        completedAt = completedAt
                    )
                )
            }
            reader.endArray()
        }
        return result
    }

    companion object {
        private const val TAG = "LocalBackupManager"
        private const val PAGE_SIZE = 500
        const val BACKUP_MIN_INTERVAL_MS = 10 * 60 * 1000L
    }
}
