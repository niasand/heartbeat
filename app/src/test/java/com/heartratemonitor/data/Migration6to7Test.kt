package com.heartratemonitor.data

import com.heartratemonitor.data.database.HeartRateDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.DriverManager

class Migration6to7Test {

    @Test
    fun migrationAddsNullableTimerHrColumnsAndAlertTable() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    CREATE TABLE timer_sessions (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        timestamp INTEGER NOT NULL,
                        duration_seconds INTEGER NOT NULL,
                        tag TEXT
                    )
                    """.trimIndent()
                )
                statement.execute(
                    "INSERT INTO timer_sessions (timestamp, duration_seconds, tag) VALUES (1000, 40, '平板支撑')"
                )
                HeartRateDatabase.MIGRATION_6_7_SQL.forEach { sql ->
                    statement.execute(sql)
                }

                statement.executeQuery("PRAGMA table_info(timer_sessions)").use { rs ->
                    val columns = mutableSetOf<String>()
                    while (rs.next()) columns.add(rs.getString("name"))
                    assertTrue(columns.containsAll(listOf(
                        "start_time_millis",
                        "end_time_millis",
                        "avg_heart_rate",
                        "max_heart_rate",
                        "min_heart_rate"
                    )))
                }

                statement.executeQuery(
                    "SELECT timestamp, duration_seconds, tag, start_time_millis, avg_heart_rate FROM timer_sessions"
                ).use { rs ->
                    assertTrue(rs.next())
                    assertEquals(1000L, rs.getLong("timestamp"))
                    assertEquals(40, rs.getInt("duration_seconds"))
                    assertEquals("平板支撑", rs.getString("tag"))
                    rs.getLong("start_time_millis")
                    assertTrue(rs.wasNull())
                    rs.getInt("avg_heart_rate")
                    assertTrue(rs.wasNull())
                }

                statement.executeQuery(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name='alert_events'"
                ).use { rs ->
                    assertTrue(rs.next())
                }
            }
        }
    }

    @Test
    fun migrationSqlIsNonDestructive() {
        HeartRateDatabase.MIGRATION_6_7_SQL.forEach { sql ->
            val upper = sql.uppercase()
            assertTrue(!upper.contains("DROP TABLE"))
            assertTrue(!upper.contains("DESTRUCTIVE"))
        }
        assertTrue(HeartRateDatabase.MIGRATION_6_7_SQL.any { it.contains("ALTER TABLE timer_sessions ADD COLUMN") })
    }
}
