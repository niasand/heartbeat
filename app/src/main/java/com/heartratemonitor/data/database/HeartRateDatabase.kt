package com.heartratemonitor.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.heartratemonitor.data.dao.AlarmRecordDao
import com.heartratemonitor.data.dao.AlertEventDao
import com.heartratemonitor.data.dao.HeartRateDao
import com.heartratemonitor.data.dao.TimerSessionDao
import com.heartratemonitor.data.entity.AlarmRecordEntity
import com.heartratemonitor.data.entity.AlertEventEntity
import com.heartratemonitor.data.entity.HeartRateEntity
import com.heartratemonitor.data.entity.TimerSessionEntity

/**
 * 心率数据库
 */
@Database(
    entities = [
        HeartRateEntity::class,
        TimerSessionEntity::class,
        AlarmRecordEntity::class,
        AlertEventEntity::class
    ],
    version = 7,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class HeartRateDatabase : RoomDatabase() {

    abstract fun heartRateDao(): HeartRateDao
    abstract fun timerSessionDao(): TimerSessionDao
    abstract fun alarmRecordDao(): AlarmRecordDao
    abstract fun alertEventDao(): AlertEventDao

    companion object {
        @Volatile
        private var INSTANCE: HeartRateDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `timer_sessions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        `duration_seconds` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE timer_sessions ADD COLUMN tag TEXT DEFAULT NULL")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `alarm_records` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        `target_time_millis` INTEGER NOT NULL,
                        `duration_seconds` INTEGER NOT NULL,
                        `label` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `completed_at` INTEGER
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_heart_rates_timestamp` ON `heart_rates` (`timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_timer_sessions_timestamp` ON `timer_sessions` (`timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_alarm_records_created_at` ON `alarm_records` (`created_at`)")
            }
        }

        val MIGRATION_6_7_SQL = listOf(
            "ALTER TABLE timer_sessions ADD COLUMN start_time_millis INTEGER DEFAULT NULL",
            "ALTER TABLE timer_sessions ADD COLUMN end_time_millis INTEGER DEFAULT NULL",
            "ALTER TABLE timer_sessions ADD COLUMN avg_heart_rate INTEGER DEFAULT NULL",
            "ALTER TABLE timer_sessions ADD COLUMN max_heart_rate INTEGER DEFAULT NULL",
            "ALTER TABLE timer_sessions ADD COLUMN min_heart_rate INTEGER DEFAULT NULL",
            """
            CREATE TABLE IF NOT EXISTS `alert_events` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `timestamp` INTEGER NOT NULL,
                `type` TEXT NOT NULL,
                `heart_rate` INTEGER,
                `message` TEXT NOT NULL
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS `index_alert_events_timestamp` ON `alert_events` (`timestamp`)"
        )

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_6_7_SQL.forEach { sql -> db.execSQL(sql) }
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    DELETE FROM heart_rates
                    WHERE id NOT IN (
                        SELECT MIN(id) FROM heart_rates GROUP BY timestamp
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    DELETE FROM timer_sessions
                    WHERE id NOT IN (
                        SELECT MIN(id) FROM timer_sessions GROUP BY timestamp
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    DELETE FROM alarm_records
                    WHERE id NOT IN (
                        SELECT MIN(id) FROM alarm_records GROUP BY created_at
                    )
                    """.trimIndent()
                )
                db.execSQL("DROP INDEX IF EXISTS `index_heart_rates_timestamp`")
                db.execSQL("DROP INDEX IF EXISTS `index_timer_sessions_timestamp`")
                db.execSQL("DROP INDEX IF EXISTS `index_alarm_records_created_at`")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_heart_rates_timestamp` ON `heart_rates` (`timestamp`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_timer_sessions_timestamp` ON `timer_sessions` (`timestamp`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_alarm_records_created_at` ON `alarm_records` (`created_at`)")
            }
        }

        fun getDatabase(context: Context): HeartRateDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    HeartRateDatabase::class.java,
                    "heart_rate_database"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7
                    )
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
