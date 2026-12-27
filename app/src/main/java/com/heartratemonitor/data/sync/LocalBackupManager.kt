package com.heartratemonitor.data.sync

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.heartratemonitor.data.entity.AlarmRecordEntity
import com.heartratemonitor.data.entity.HeartRateEntity
import com.heartratemonitor.data.entity.TimerSessionEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 本地备份管理器
 * 将心率数据和计时记录序列化为 JSON 文件存储在 App 私有目录
 */
@Singleton
class LocalBackupManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val gson = Gson()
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

    /**
     * 本地恢复结果（包含实体数据，直接用于数据库插入）
     */
    data class LocalBackupData(
        val heartRates: List<HeartRateEntity>,
        val timerSessions: List<TimerSessionEntity>,
        val alarms: List<AlarmRecordEntity>,
        val backupTime: Long
    )

    /**
     * 创建本地备份
     */
    suspend fun createBackup(
        heartRates: List<HeartRateEntity>,
        timerSessions: List<TimerSessionEntity>,
        alarms: List<AlarmRecordEntity>
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            writeAtomically(heartRateBackupFile, gson.toJson(heartRates))
            writeAtomically(timerSessionBackupFile, gson.toJson(timerSessions))
            writeAtomically(alarmRecordBackupFile, gson.toJson(alarms))
            writeAtomically(backupMetaFile, gson.toJson(BackupMeta(System.currentTimeMillis())))
            Log.d(TAG, "Local backup created: ${heartRates.size} HR, ${timerSessions.size} sessions, ${alarms.size} alarms")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Local backup failed", e)
            false
        }
    }

    /**
     * 检查本地备份是否存在
     * alarm_records.json 可能不存在（旧版本备份），不强制要求，保持向后兼容
     */
    fun hasLocalBackup(): Boolean {
        return heartRateBackupFile.exists() && timerSessionBackupFile.exists()
    }

    /**
     * 获取本地备份时间（格式化字符串）
     */
    fun getBackupTimeString(): String? {
        val time = getBackupTimestamp() ?: return null
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA)
        return sdf.format(java.util.Date(time))
    }

    /**
     * 获取本地备份时间戳
     */
    private fun getBackupTimestamp(): Long? {
        return try {
            if (backupMetaFile.exists()) {
                gson.fromJson(backupMetaFile.readText(), BackupMeta::class.java).timestamp
            } else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 从本地备份读取数据
     */
    suspend fun readLocalBackup(): LocalBackupData? = withContext(Dispatchers.IO) {
        try {
            if (!hasLocalBackup()) return@withContext null

            val hrType = object : TypeToken<List<HeartRateEntity>>() {}.type
            val tsType = object : TypeToken<List<TimerSessionEntity>>() {}.type
            val alarmType = object : TypeToken<List<AlarmRecordEntity>>() {}.type

            val heartRates: List<HeartRateEntity> = gson.fromJson(heartRateBackupFile.readText(), hrType) ?: emptyList()
            val timerSessions: List<TimerSessionEntity> = gson.fromJson(timerSessionBackupFile.readText(), tsType) ?: emptyList()
            // alarm 文件可能不存在（旧版本备份），按空列表处理
            val alarms: List<AlarmRecordEntity> = if (alarmRecordBackupFile.exists()) {
                gson.fromJson(alarmRecordBackupFile.readText(), alarmType) ?: emptyList()
            } else {
                emptyList()
            }
            val backupTime = getBackupTimestamp() ?: 0L

            LocalBackupData(heartRates, timerSessions, alarms, backupTime)
        } catch (e: Exception) {
            Log.e(TAG, "Read local backup failed", e)
            null
        }
    }

    private fun writeAtomically(target: File, content: String) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(content)
        if (target.exists() && !target.delete()) {
            throw IllegalStateException("Failed to replace ${target.name}")
        }
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    companion object {
        private const val TAG = "LocalBackupManager"
    }
}
