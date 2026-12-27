package com.heartratemonitor.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.heartratemonitor.data.entity.AlertEventEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AlertEventDao {
    @Insert
    suspend fun insert(event: AlertEventEntity): Long

    @Query("SELECT * FROM alert_events ORDER BY timestamp DESC LIMIT :limit")
    fun getRecent(limit: Int = 30): Flow<List<AlertEventEntity>>

    @Query("SELECT * FROM alert_events ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentSync(limit: Int = 30): List<AlertEventEntity>

    @Query("DELETE FROM alert_events WHERE timestamp < :beforeTime")
    suspend fun deleteBefore(beforeTime: Long)

    @Query("DELETE FROM alert_events")
    suspend fun deleteAll()
}
