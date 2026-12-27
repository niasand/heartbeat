-- One-time D1 migration for user isolation.
-- Existing UNIQUE(timestamp) / UNIQUE(created_at) constraints must be replaced
-- so two devices cannot overwrite each other.

CREATE TABLE IF NOT EXISTS heart_rates_v2 (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id TEXT NOT NULL DEFAULT '',
  timestamp INTEGER NOT NULL,
  heart_rate INTEGER NOT NULL,
  UNIQUE(user_id, timestamp)
);

CREATE TABLE IF NOT EXISTS timer_sessions_v2 (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id TEXT NOT NULL DEFAULT '',
  timestamp INTEGER NOT NULL,
  duration_seconds INTEGER NOT NULL,
  tag TEXT,
  UNIQUE(user_id, timestamp)
);

CREATE TABLE IF NOT EXISTS alarm_records_v2 (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL,
  target_time_millis INTEGER NOT NULL,
  duration_seconds INTEGER NOT NULL,
  label TEXT NOT NULL,
  status TEXT NOT NULL,
  completed_at INTEGER,
  updated_at INTEGER,
  UNIQUE(user_id, created_at)
);
