package com.heartratemonitor.data.sync

import android.util.Log
import com.heartratemonitor.data.dao.AlarmRecordDao
import com.heartratemonitor.data.dao.HeartRateDao
import com.heartratemonitor.data.dao.TimerSessionDao
import com.heartratemonitor.data.entity.AlarmRecordEntity
import com.heartratemonitor.data.entity.HeartRateEntity
import com.heartratemonitor.data.entity.TimerSessionEntity
import com.heartratemonitor.data.pref.PreferencesManager
import com.heartratemonitor.util.SyncRetry
import com.heartratemonitor.util.SyncWatermark
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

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
        var lastSyncTime = preferencesManager.lastSyncTimeFlow.first()

        val heartRates = heartRateDao.getAfter(lastSyncTime)
        val timerSessions = timerSessionDao.getAfter(lastSyncTime)
        val alarmRecords = alarmRecordDao.getChangedSince(lastSyncTime)

        if (heartRates.isEmpty() && timerSessions.isEmpty() && alarmRecords.isEmpty()) {
            createLocalBackup(force = false)
            return SyncResult(success = true)
        }

        var syncedHR = 0
        var syncedTS = 0
        var syncedAlarm = 0
        var failure: String? = null

        val heartRateChunks = heartRates.chunked(SyncApiClient.BATCH_SIZE)
        val timerChunks = timerSessions.chunked(SyncApiClient.BATCH_SIZE)
        val alarmChunks = alarmRecords.chunked(SyncApiClient.BATCH_SIZE)
        val rounds = maxOf(heartRateChunks.size, timerChunks.size, alarmChunks.size)

        for (index in 0 until rounds) {
            val hrChunk = heartRateChunks.getOrElse(index) { emptyList() }
            val tsChunk = timerChunks.getOrElse(index) { emptyList() }
            val alarmChunk = alarmChunks.getOrElse(index) { emptyList() }
            if (hrChunk.isEmpty() && tsChunk.isEmpty() && alarmChunk.isEmpty()) continue

            val request = SyncRequest(
                heartRates = hrChunk.map { HeartRateRecord(it.timestamp, it.heartRate) },
                timerSessions = tsChunk.map { TimerSessionRecord(it.timestamp, it.durationSeconds, it.tag) },
                alarmRecords = alarmChunk.map {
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

            val response = syncChunkWithRetry(request)
            if (!response.success) {
                failure = response.message ?: "Sync failed"
                break
            }

            syncedHR += response.syncedHeartRates
            syncedTS += response.syncedTimerSessions
            syncedAlarm += response.syncedAlarmRecords

            val uploaded = buildList {
                addAll(hrChunk.map { it.timestamp })
                addAll(tsChunk.map { it.timestamp })
                addAll(alarmChunk.map { it.createdAt })
                addAll(alarmChunk.mapNotNull { it.completedAt })
            }
            lastSyncTime = SyncWatermark.nextWatermark(lastSyncTime, uploaded)
            preferencesManager.saveLastSyncTime(lastSyncTime)
        }

        createLocalBackup(force = failure == null)

        return SyncResult(
            success = failure == null,
            syncedHeartRates = syncedHR,
            syncedTimerSessions = syncedTS,
            syncedAlarmRecords = syncedAlarm,
            error = failure
        )
    }

    private suspend fun syncChunkWithRetry(request: SyncRequest): SyncResponse {
        var last = SyncResponse(success = false, message = "Sync failed")
        repeat(SyncRetry.MAX_ATTEMPTS) { attemptIndex ->
            last = syncApiClient.syncData(request)
            if (last.success) return last
            if (!SyncRetry.isRetryable(last.message) || attemptIndex == SyncRetry.MAX_ATTEMPTS - 1) {
                return last
            }
            delay(SyncRetry.backoffMs(attemptIndex + 1))
        }
        return last
    }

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
            createLocalBackup(force = true)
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
            return RestoreResult(success = false, error = response.message ?: "Fetch failed")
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
        val hrInserted = if (backupHeartRates.isEmpty()) {
            emptyList()
        } else {
            heartRateDao.insertAll(backupHeartRates.distinctBy { it.timestamp })
        }
        val tsInserted = if (backupTimerSessions.isEmpty()) {
            emptyList()
        } else {
            timerSessionDao.insertAll(backupTimerSessions.distinctBy { it.timestamp })
        }
        val alarmInserted = if (backupAlarmRecords.isEmpty()) {
            emptyList()
        } else {
            alarmRecordDao.insertAll(backupAlarmRecords.distinctBy { it.createdAt })
        }

        return RestoreResult(
            success = true,
            restoredHeartRates = hrInserted.count { it != -1L },
            restoredTimerSessions = tsInserted.count { it != -1L },
            restoredAlarmRecords = alarmInserted.count { it != -1L }
        )
    }

    fun hasLocalBackup(): Boolean = localBackupManager.hasLocalBackup()

    fun getLocalBackupTime(): String? = localBackupManager.getBackupTimeString()

    private suspend fun createLocalBackup(force: Boolean) {
        try {
            localBackupManager.createBackupPaged(
                heartRateDao = heartRateDao,
                timerSessionDao = timerSessionDao,
                alarmRecordDao = alarmRecordDao,
                force = force
            )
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
