const MAX_BODY_BYTES = 1_000_000;
const MAX_BATCH = 500;

const corsHeaders = {
  "Content-Type": "application/json",
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, DELETE, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type, Authorization, X-User-Id",
};

function jsonResponse(body, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: corsHeaders });
}

function timingSafeEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string") return false;
  const encoder = new TextEncoder();
  const left = encoder.encode(a);
  const right = encoder.encode(b);
  if (left.length !== right.length) return false;
  let diff = 0;
  for (let i = 0; i < left.length; i++) {
    diff |= left[i] ^ right[i];
  }
  return diff === 0;
}

function authenticate(request, env) {
  const expected = env.SYNC_API_TOKEN;
  if (!expected) {
    return { error: jsonResponse({ success: false, message: "Server auth is not configured" }, 503) };
  }
  const header = request.headers.get("Authorization") || "";
  const prefix = "Bearer ";
  if (!header.startsWith(prefix) || !timingSafeEqual(header.slice(prefix.length), expected)) {
    return { error: jsonResponse({ success: false, message: "Unauthorized" }, 401) };
  }
  const userId = (request.headers.get("X-User-Id") || "").trim();
  if (!userId || userId.length > 128 || !/^[A-Za-z0-9._:-]+$/.test(userId)) {
    return { error: jsonResponse({ success: false, message: "Missing or invalid user id" }, 400) };
  }
  return { userId };
}

async function readJsonBody(request) {
  const lengthHeader = request.headers.get("Content-Length");
  if (lengthHeader && Number(lengthHeader) > MAX_BODY_BYTES) {
    return { error: jsonResponse({ success: false, message: "Payload too large" }, 413) };
  }
  const text = await request.text();
  if (text.length > MAX_BODY_BYTES) {
    return { error: jsonResponse({ success: false, message: "Payload too large" }, 413) };
  }
  if (!text) return { body: {} };
  try {
    return { body: JSON.parse(text) };
  } catch {
    return { error: jsonResponse({ success: false, message: "Invalid JSON" }, 400) };
  }
}

function assertBatchSize(list, name) {
  if (!Array.isArray(list)) {
    throw new Error("invalid_batch");
  }
  if (list.length > MAX_BATCH) {
    const error = new Error("batch_too_large");
    error.status = 413;
    error.publicMessage = `${name} exceeds ${MAX_BATCH} records`;
    throw error;
  }
}

async function ensureSchema(db) {
  await db.batch([
    db.prepare(`CREATE TABLE IF NOT EXISTS heart_rates (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      user_id TEXT NOT NULL DEFAULT '',
      timestamp INTEGER NOT NULL,
      heart_rate INTEGER NOT NULL,
      UNIQUE(user_id, timestamp)
    )`),
    db.prepare(`CREATE TABLE IF NOT EXISTS timer_sessions (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      user_id TEXT NOT NULL DEFAULT '',
      timestamp INTEGER NOT NULL,
      duration_seconds INTEGER NOT NULL,
      tag TEXT,
      UNIQUE(user_id, timestamp)
    )`),
    db.prepare(`CREATE TABLE IF NOT EXISTS alarm_records (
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
    )`),
  ]);

  const alters = [
    "ALTER TABLE heart_rates ADD COLUMN user_id TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE timer_sessions ADD COLUMN user_id TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE alarm_records ADD COLUMN user_id TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE alarm_records ADD COLUMN updated_at INTEGER",
    "CREATE UNIQUE INDEX IF NOT EXISTS idx_heart_rates_user_ts ON heart_rates(user_id, timestamp)",
    "CREATE UNIQUE INDEX IF NOT EXISTS idx_timer_sessions_user_ts ON timer_sessions(user_id, timestamp)",
    "CREATE UNIQUE INDEX IF NOT EXISTS idx_alarm_records_user_created ON alarm_records(user_id, created_at)",
  ];
  for (const sql of alters) {
    try {
      await db.prepare(sql).run();
    } catch {
      // Column or index already exists on upgraded databases.
    }
  }

  await rebuildLegacyUniqueTables(db);
}

async function tableSql(db, name) {
  const row = await db.prepare(
    "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ?"
  ).bind(name).first();
  return row?.sql || "";
}

function hasLegacyUnique(sql, column) {
  const compact = sql.replace(/\s+/g, "").toLowerCase();
  return compact.includes(`unique(${column})`) && !compact.includes(`unique(user_id,${column})`);
}

async function rebuildLegacyUniqueTables(db) {
  const heartSql = await tableSql(db, "heart_rates");
  if (hasLegacyUnique(heartSql, "timestamp")) {
    await db.batch([
      db.prepare(`CREATE TABLE heart_rates_v2 (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        user_id TEXT NOT NULL DEFAULT '',
        timestamp INTEGER NOT NULL,
        heart_rate INTEGER NOT NULL,
        UNIQUE(user_id, timestamp)
      )`),
      db.prepare(`INSERT OR IGNORE INTO heart_rates_v2 (id, user_id, timestamp, heart_rate)
        SELECT id, COALESCE(user_id, ''), timestamp, heart_rate FROM heart_rates`),
      db.prepare("DROP TABLE heart_rates"),
      db.prepare("ALTER TABLE heart_rates_v2 RENAME TO heart_rates"),
    ]);
  }

  const timerSql = await tableSql(db, "timer_sessions");
  if (hasLegacyUnique(timerSql, "timestamp")) {
    await db.batch([
      db.prepare(`CREATE TABLE timer_sessions_v2 (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        user_id TEXT NOT NULL DEFAULT '',
        timestamp INTEGER NOT NULL,
        duration_seconds INTEGER NOT NULL,
        tag TEXT,
        UNIQUE(user_id, timestamp)
      )`),
      db.prepare(`INSERT OR IGNORE INTO timer_sessions_v2 (id, user_id, timestamp, duration_seconds, tag)
        SELECT id, COALESCE(user_id, ''), timestamp, duration_seconds, tag FROM timer_sessions`),
      db.prepare("DROP TABLE timer_sessions"),
      db.prepare("ALTER TABLE timer_sessions_v2 RENAME TO timer_sessions"),
    ]);
  }

  const alarmSql = await tableSql(db, "alarm_records");
  if (hasLegacyUnique(alarmSql, "created_at")) {
    await db.batch([
      db.prepare(`CREATE TABLE alarm_records_v2 (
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
      )`),
      db.prepare(`INSERT OR IGNORE INTO alarm_records_v2
        (id, user_id, created_at, target_time_millis, duration_seconds, label, status, completed_at, updated_at)
        SELECT id, COALESCE(user_id, ''), created_at, target_time_millis, duration_seconds, label, status, completed_at, updated_at
        FROM alarm_records`),
      db.prepare("DROP TABLE alarm_records"),
      db.prepare("ALTER TABLE alarm_records_v2 RENAME TO alarm_records"),
    ]);
  }
}

export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders });
    }

    const auth = authenticate(request, env);
    if (auth.error) return auth.error;
    const userId = auth.userId;

    try {
      await ensureSchema(env.DB);
    } catch {
      return jsonResponse({ success: false, message: "Schema initialization failed" }, 500);
    }

    if (request.method === "GET") {
      try {
        const [hrResult, tsResult, alarmResult] = await Promise.all([
          env.DB.prepare(
            "SELECT timestamp, heart_rate FROM heart_rates WHERE user_id = ? OR user_id = '' ORDER BY timestamp ASC"
          ).bind(userId).all(),
          env.DB.prepare(
            "SELECT timestamp, duration_seconds, tag FROM timer_sessions WHERE user_id = ? OR user_id = '' ORDER BY timestamp ASC"
          ).bind(userId).all(),
          env.DB.prepare(
            "SELECT created_at, target_time_millis, duration_seconds, label, status, completed_at FROM alarm_records WHERE user_id = ? OR user_id = '' ORDER BY created_at ASC"
          ).bind(userId).all(),
        ]);

        return jsonResponse({
          success: true,
          heartRates: hrResult.results,
          timerSessions: tsResult.results,
          alarmRecords: alarmResult.results,
        });
      } catch {
        return jsonResponse({ success: false, message: "Failed to fetch data" }, 500);
      }
    }

    if (request.method === "POST") {
      try {
        const parsed = await readJsonBody(request);
        if (parsed.error) return parsed.error;
        const { heartRates = [], timerSessions = [], alarmRecords = [] } = parsed.body;
        assertBatchSize(heartRates, "heartRates");
        assertBatchSize(timerSessions, "timerSessions");
        assertBatchSize(alarmRecords, "alarmRecords");

        let syncedHR = 0;
        let syncedTS = 0;
        let syncedAlarm = 0;

        if (heartRates.length > 0) {
          const stmt = env.DB.prepare(
            `INSERT INTO heart_rates (user_id, timestamp, heart_rate) VALUES (?, ?, ?)
             ON CONFLICT(user_id, timestamp) DO UPDATE SET heart_rate = excluded.heart_rate`
          );
          await env.DB.batch(heartRates.map((r) => stmt.bind(userId, r.timestamp, r.heartRate)));
          syncedHR = heartRates.length;
        }

        if (timerSessions.length > 0) {
          const stmt = env.DB.prepare(
            `INSERT INTO timer_sessions (user_id, timestamp, duration_seconds, tag) VALUES (?, ?, ?, ?)
             ON CONFLICT(user_id, timestamp) DO UPDATE SET duration_seconds = excluded.duration_seconds, tag = COALESCE(excluded.tag, timer_sessions.tag)`
          );
          await env.DB.batch(
            timerSessions.map((r) => stmt.bind(userId, r.timestamp, r.durationSeconds, r.tag || null))
          );
          syncedTS = timerSessions.length;
        }

        if (alarmRecords.length > 0) {
          const stmt = env.DB.prepare(
            `INSERT INTO alarm_records (user_id, created_at, target_time_millis, duration_seconds, label, status, completed_at, updated_at)
             VALUES (?, ?, ?, ?, ?, ?, ?, ?)
             ON CONFLICT(user_id, created_at) DO UPDATE SET
               target_time_millis = excluded.target_time_millis,
               duration_seconds = excluded.duration_seconds,
               label = excluded.label,
               status = excluded.status,
               completed_at = excluded.completed_at,
               updated_at = excluded.updated_at`
          );
          await env.DB.batch(
            alarmRecords.map((r) =>
              stmt.bind(
                userId,
                r.createdAt,
                r.targetTimeMillis,
                r.durationSeconds,
                r.label,
                r.status,
                r.completedAt ?? null,
                r.updatedAt ?? r.completedAt ?? r.createdAt
              )
            )
          );
          syncedAlarm = alarmRecords.length;
        }

        return jsonResponse({
          success: true,
          syncedHeartRates: syncedHR,
          syncedTimerSessions: syncedTS,
          syncedAlarmRecords: syncedAlarm,
        });
      } catch (e) {
        if (e && e.status === 413) {
          return jsonResponse({ success: false, message: e.publicMessage || "Payload too large" }, 413);
        }
        if (e && e.message === "invalid_batch") {
          return jsonResponse({ success: false, message: "Invalid batch payload" }, 400);
        }
        return jsonResponse({ success: false, message: "Failed to sync data" }, 500);
      }
    }

    if (request.method === "DELETE") {
      try {
        const parsed = await readJsonBody(request);
        if (parsed.error) return parsed.error;
        const { timestamps = [], alarmCreatedAts = [] } = parsed.body;
        assertBatchSize(timestamps, "timestamps");
        assertBatchSize(alarmCreatedAts, "alarmCreatedAts");

        let deletedCount = 0;

        if (timestamps.length > 0) {
          const stmt = env.DB.prepare(
            "DELETE FROM timer_sessions WHERE timestamp = ? AND (user_id = ? OR user_id = '')"
          );
          await env.DB.batch(timestamps.map((ts) => stmt.bind(ts, userId)));
          deletedCount += timestamps.length;
        }

        if (alarmCreatedAts.length > 0) {
          const stmt = env.DB.prepare(
            "DELETE FROM alarm_records WHERE created_at = ? AND (user_id = ? OR user_id = '')"
          );
          await env.DB.batch(alarmCreatedAts.map((ca) => stmt.bind(ca, userId)));
          deletedCount += alarmCreatedAts.length;
        }

        return jsonResponse({ success: true, deletedCount });
      } catch (e) {
        if (e && e.status === 413) {
          return jsonResponse({ success: false, message: e.publicMessage || "Payload too large" }, 413);
        }
        return jsonResponse({ success: false, message: "Failed to delete data" }, 500);
      }
    }

    return jsonResponse({ success: false, message: "Method not allowed" }, 405);
  },
};
