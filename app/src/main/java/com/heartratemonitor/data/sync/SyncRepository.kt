package com.heartratemonitor.data.sync

import android.util.Log
import com.heartratemonitor.data.dao.AlarmRecordDao
import com.heartratemonitor.data.dao.HeartRateDao
import com.heartratemonitor.data.dao.TimerSessionDao
import com.heartratemonitor.data.entity.AlarmRecordEntity
import com.heartratemonitor.data.entity.HeartRateEntity
import com.heartratemonitor.data.entity.TimerSessionEntity
import com.heartratemonitor.data.pref.PreferencesManager
import com.heartratemonitor.util.SyncWatermark
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repository for syncing local Room data to Cloudflare D1
 * 同时支持本地 JSON 文件备份
 */
@Singleton
class SyncRepository @Inject constructor(
    private val heartRateDao: HeartRateDao,
    private val timerSessionDao: TimerSessionDao,
    private val alarmRecordDao: AlarmRecordDao,
    private val syncApiClient: SyncApiClient,
    private val preferencesManager: PreferencesManager,
    private val localBackupManager: LocalBackupManager
) {

    suspend fun syncToCloud(): SyncResult {
        val lastSyncTime = preferencesManager.lastSyncTimeFlow.first()

        val heartRates = heartRateDao.getAfter(lastSyncTime)
        val timerSessions = timerSessionDao.getAfter(lastSyncTime)
        val alarmRecords = alarmRecordDao.getChangedSince(lastSyncTime)

        if (heartRates.isEmpty() && timerSessions.isEmpty() && alarmRecords.isEmpty()) {
            createLocalBackup()
            return SyncResult(
                success = true,
                syncedHeartRates = 0,
                syncedTimerSessions = 0,
                syncedAlarmRecords = 0
            )
        }

        val request = SyncRequest(
            heartRates = heartRates.map {
                HeartRateRecord(timestamp = it.timestamp, heartRate = it.heartRate)
            },
            timerSessions = timerSessions.map {
                TimerSessionRecord(timestamp = it.timestamp, durationSeconds = it.durationSeconds, tag = it.tag)
            },
            alarmRecords = alarmRecords.map {
                AlarmRecordRecord(
                    createdAt = it.createdAt,
                    targetTimeMillis = it.targetTimeMillis,
                    durationSeconds = it.durationSeconds,
                    label = it.label,
                    status = it.status,
                    completedAt = it.completedAt
                )
            }
        )

        val response = syncApiClient.syncData(request)
        createLocalBackup()

        if (response.success) {
            val uploadedTimestamps = buildList {
                addAll(heartRates.map { it.timestamp })
                addAll(timerSessions.map { it.timestamp })
                addAll(alarmRecords.map { it.createdAt })
                addAll(alarmRecords.mapNotNull { it.completedAt })
            }
            preferencesManager.saveLastSyncTime(
                SyncWatermark.nextWatermark(lastSyncTime, uploadedTimestamps)
            )
        }

        return SyncResult(
            success = response.success,
            syncedHeartRates = response.syncedHeartRates,
            syncedTimerSessions = response.syncedTimerSessions,
            syncedAlarmRecords = response.syncedAlarmRecords,
            error = response.message
        )
    }

    /**
     * 恢复数据：合并本地备份与云端数据，避免旧本地备份盖住云端新记录。
     */
    suspend fun restoreFromBackup(): RestoreResult {
        val localData = if (localBackupManager.hasLocalBackup()) {
            localBackupManager.readLocalBackup()
        } else {
            null
        }
        val cloudResult = restoreFromCloud()

        if (localData == null && !cloudResult.success) {
            return cloudResult
        }

        val merged = mergeAndInsert(
            backupHeartRates = (localData?.heartRates ?: emptyList()) + cloudHeartRates,
            backupTimerSessions = (localData?.timerSessions ?: emptyList()) + cloudTimerSessions,
            backupAlarmRecords = (localData?.alarms ?: emptyList()) + cloudAlarmRecords
        )

        if (cloudResult.success || localData != null) {
            createLocalBackup()
            return merged.copy(
                success = true,
                error = if (cloudResult.success) null else cloudResult.error
            )
        }
        return merged
    }

    private var cloudHeartRates: List<HeartRateEntity> = emptyList()
    private var cloudTimerSessions: List<TimerSessionEntity> = emptyList()
    private var cloudAlarmRecords: List<AlarmRecordEntity> = emptyList()

    private suspend fun restoreFromCloud(): RestoreResult {
        cloudHeartRates = emptyList()
        cloudTimerSessions = emptyList()
        cloudAlarmRecords = emptyList()

        val response = syncApiClient.fetchData()
        if (!response.success) {
            return RestoreResult(
                success = false,
                error = response.message ?: "Fetch failed"
            )
        }

        cloudHeartRates = response.heartRates.map {
            HeartRateEntity(timestamp = it.timestamp, heartRate = it.heart_rate)
        }
        cloudTimerSessions = response.timerSessions.map {
            TimerSessionEntity(timestamp = it.timestamp, durationSeconds = it.duration_seconds, tag = it.tag)
        }
        cloudAlarmRecords = response.alarmRecords.map {
            AlarmRecordEntity(
                createdAt = it.created_at,
                targetTimeMillis = it.target_time_millis,
                durationSeconds = it.duration_seconds,
                label = it.label,
                status = it.status,
                completedAt = it.completed_at
            )
        }

        return RestoreResult(
            success = true,
            restoredHeartRates = cloudHeartRates.size,
            restoredTimerSessions = cloudTimerSessions.size,
            restoredAlarmRecords = cloudAlarmRecords.size
        )
    }

    private suspend fun mergeAndInsert(
        backupHeartRates: List<HeartRateEntity>,
        backupTimerSessions: List<TimerSessionEntity>,
        backupAlarmRecords: List<AlarmRecordEntity>
    ): RestoreResult {
        val existingHrTimestamps = heartRateDao.getAllTimestamps().toSet()
        val existingTsTimestamps = timerSessionDao.getAllTimestamps().toSet()
        val existingAlarmCreatedAts = alarmRecordDao.getAllTimestamps().toSet()

        val newHeartRates = backupHeartRates
            .distinctBy { it.timestamp }
            .filter { it.timestamp !in existingHrTimestamps }
        val newTimerSessions = backupTimerSessions
            .distinctBy { it.timestamp }
            .filter { it.timestamp !in existingTsTimestamps }
        val newAlarmRecords = backupAlarmRecords
            .distinctBy { it.createdAt }
            .filter { it.createdAt !in existingAlarmCreatedAts }

        if (newHeartRates.isNotEmpty()) {
            heartRateDao.insertAll(newHeartRates)
        }
        if (newTimerSessions.isNotEmpty()) {
            timerSessionDao.insertAll(newTimerSessions)
        }
        if (newAlarmRecords.isNotEmpty()) {
            alarmRecordDao.insertAll(newAlarmRecords)
        }

        return RestoreResult(
            success = true,
            restoredHeartRates = newHeartRates.size,
            restoredTimerSessions = newTimerSessions.size,
            restoredAlarmRecords = newAlarmRecords.size
        )
    }

    fun hasLocalBackup(): Boolean = localBackupManager.hasLocalBackup()

    fun getLocalBackupTime(): String? = localBackupManager.getBackupTimeString()

    private suspend fun createLocalBackup() {
        try {
            val allHeartRates = heartRateDao.getAllSync()
            val allTimerSessions = timerSessionDao.getAllSync()
            val allAlarmRecords = alarmRecordDao.getAllSync()
            localBackupManager.createBackup(allHeartRates, allTimerSessions, allAlarmRecords)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create local backup", e)
        }
    }

    suspend fun deleteFromCloud(
        timestamps: List<Long> = emptyList(),
        alarmCreatedAts: List<Long> = emptyList()
    ): DeleteResponse {
        if (timestamps.isEmpty() && alarmCreatedAts.isEmpty()) {
            return DeleteResponse(success = true, deletedCount = 0)
        }
        return syncApiClient.deleteData(DeleteRequest(timestamps, alarmCreatedAts))
    }

    companion object {
        private const val TAG = "SyncRepository"
    }
}
