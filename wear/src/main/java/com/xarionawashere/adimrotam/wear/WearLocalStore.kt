package com.xarionawashere.adimrotam.wear

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import com.xarionawashere.adimrotam.shared.sync.StepSampleMerger
import com.xarionawashere.adimrotam.shared.sync.StepSummaryPolicy
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Watch-owned SQLite store; samples survive phone disconnection and are replayed when connected. */
internal class WearLocalStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE step_samples (
                id TEXT PRIMARY KEY NOT NULL,
                day_key TEXT NOT NULL,
                source TEXT NOT NULL,
                start_time INTEGER NOT NULL,
                end_time INTEGER NOT NULL,
                step_count INTEGER NOT NULL CHECK(step_count >= 0),
                watch_on_body INTEGER,
                updated_at INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE daily_steps (
                day_key TEXT PRIMARY KEY NOT NULL,
                steps INTEGER NOT NULL DEFAULT 0 CHECK(steps >= 0)
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE settings (
                key TEXT PRIMARY KEY NOT NULL,
                value TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                updated_by TEXT NOT NULL DEFAULT 'watch'
            )
        """.trimIndent())
        putSetting(db, KEY_DAILY_GOAL, DEFAULT_DAILY_GOAL.toString(), 0L, DeviceSource.WATCH)
        putSetting(db, KEY_AUTO_WALK_ENABLED, "false", 0L, DeviceSource.WATCH)
        putSetting(db, KEY_VOICE_COACH_ENABLED, "false", 0L, DeviceSource.WATCH)
        putSetting(db, KEY_PROFILE_AGE, "0", 0L, DeviceSource.WATCH)
        putSetting(db, KEY_HEALTH_STATUS, STATUS_NEEDS_PERMISSION, System.currentTimeMillis(), DeviceSource.WATCH)
        db.execSQL("CREATE INDEX index_step_samples_range ON step_samples(start_time, end_time)")
        db.execSQL("CREATE INDEX index_step_samples_source_time ON step_samples(source, start_time)")
        createWorkoutHistoryTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE settings ADD COLUMN updated_by TEXT NOT NULL DEFAULT 'watch'")
            db.execSQL(
                "UPDATE settings SET updated_at = 0 WHERE key = '$KEY_DAILY_GOAL' " +
                    "AND CAST(value AS INTEGER) = $DEFAULT_DAILY_GOAL"
            )
        }
        if (oldVersion < 3) createWorkoutHistoryTable(db)
        if (oldVersion < 5) {
            createWorkoutHistoryTable(db)
            val hasLegacyHistory = db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='watch_workout_outbox' LIMIT 1",
                null
            ).use { it.moveToFirst() }
            if (hasLegacyHistory) {
                db.execSQL(
                    "INSERT OR IGNORE INTO watch_workout_history " +
                        "(id, source, started_at, ended_at, duration_seconds, distance_meters, steps, calories, status, updated_at) " +
                        "SELECT id, source, started_at, ended_at, duration_seconds, distance_meters, steps, calories, status, updated_at " +
                        "FROM watch_workout_outbox"
                )
            }
            db.execSQL("DROP TABLE IF EXISTS watch_workout_outbox")
            db.execSQL("DROP TABLE IF EXISTS sync_outbox")
        }
        if (newVersion > DATABASE_VERSION) {
            throw IllegalStateException("Missing Wear local-store migration from $oldVersion to $newVersion")
        }
    }

    private fun createWorkoutHistoryTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS watch_workout_history (
                id TEXT PRIMARY KEY NOT NULL,
                source TEXT NOT NULL,
                started_at INTEGER NOT NULL,
                ended_at INTEGER,
                duration_seconds INTEGER NOT NULL CHECK(duration_seconds >= 0),
                distance_meters REAL NOT NULL CHECK(distance_meters >= 0),
                steps INTEGER NOT NULL CHECK(steps >= 0),
                calories INTEGER NOT NULL CHECK(calories >= 0),
                status TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
        """.trimIndent())
    }

    /** Retain completed watch summaries locally so a later reconnect can replay them. */
    fun addWorkoutRecord(record: SharedWorkoutRecord): Boolean {
        if (!record.isValid() || record.source != DeviceSource.WATCH ||
            record.status != "COMPLETED" || record.endedAtMillis == null
        ) return false
        val values = ContentValues().apply {
            put("id", record.id)
            put("source", record.source.wireValue)
            put("started_at", record.startedAtMillis)
            put("ended_at", record.endedAtMillis)
            put("duration_seconds", record.durationSeconds)
            put("distance_meters", record.distanceMeters)
            put("steps", record.steps)
            put("calories", record.calories)
            put("status", record.status)
            put("updated_at", record.updatedAtMillis)
        }
        return writableDatabase.insertWithOnConflict(
            "watch_workout_history", null, values, SQLiteDatabase.CONFLICT_IGNORE
        ) != -1L
    }

    fun getWorkoutRecords(): List<SharedWorkoutRecord> {
        val result = mutableListOf<SharedWorkoutRecord>()
        readableDatabase.query(
            "watch_workout_history", null, null, null, null, null, "started_at ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += SharedWorkoutRecord(
                    id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
                    source = DeviceSource.fromWireValue(cursor.getString(cursor.getColumnIndexOrThrow("source")))
                        ?: continue,
                    startedAtMillis = cursor.getLong(cursor.getColumnIndexOrThrow("started_at")),
                    endedAtMillis = if (cursor.isNull(cursor.getColumnIndexOrThrow("ended_at"))) null
                        else cursor.getLong(cursor.getColumnIndexOrThrow("ended_at")),
                    durationSeconds = cursor.getLong(cursor.getColumnIndexOrThrow("duration_seconds")),
                    distanceMeters = cursor.getDouble(cursor.getColumnIndexOrThrow("distance_meters")),
                    steps = cursor.getInt(cursor.getColumnIndexOrThrow("steps")),
                    calories = cursor.getInt(cursor.getColumnIndexOrThrow("calories")),
                    status = cursor.getString(cursor.getColumnIndexOrThrow("status")),
                    updatedAtMillis = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"))
                )
            }
        }
        return result
    }

    fun hasStepSample(id: String): Boolean =
        readableDatabase.query(
            "step_samples", arrayOf("id"), "id = ?", arrayOf(id),
            null, null, null, "1"
        ).use { it.moveToFirst() }

    /** Inserts once and applies only the incremental difference of the merged phone/watch intervals. */
    fun addStepSample(sample: StepSampleWindow): Boolean {
        if (!sample.isValid() || sample.stepCount <= 0 ||
            sample.endTimeMillis - sample.startTimeMillis > MAX_STEP_SAMPLE_DURATION_MILLIS
        ) return false
        val dayKey = Instant.ofEpochMilli(sample.startTimeMillis)
            .atZone(ZoneId.systemDefault()).toLocalDate().toString()
        val days = affectedDayKeys(sample)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val before = days.associateWith { mergedStepsForDay(db, it) }
            val values = ContentValues().apply {
                put("id", sample.id)
                put("day_key", dayKey)
                put("source", sample.deviceSource.wireValue)
                put("start_time", sample.startTimeMillis)
                put("end_time", sample.endTimeMillis)
                put("step_count", sample.stepCount)
                if (sample.watchOnBody == null) putNull("watch_on_body")
                else put("watch_on_body", if (sample.watchOnBody == true) 1 else 0)
                put("updated_at", sample.updatedAtMillis)
            }
            if (db.insertWithOnConflict("step_samples", null, values, SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
                return false
            }
            days.forEach { day ->
                adjustDailySteps(db, day, mergedStepsForDay(db, day) - (before[day] ?: 0))
            }
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    fun getTodaySteps(): Int = getStepsForDay(LocalDate.now(ZoneId.systemDefault()).toString())

    /** Watch-only total for the day, with overlapping Health Services intervals resolved once. */
    fun getTodayWatchRawSteps(): Int {
        val zone = ZoneId.systemDefault()
        val startOfToday = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        val endOfRange = maxOf(System.currentTimeMillis(), startOfToday + 1L)
        return StepSampleMerger.totalForRange(
            getStepSamples(DeviceSource.WATCH, startOfToday),
            startOfToday,
            endOfRange
        )
    }

    /** Latest-value summary merge: keep the larger device total so reconnects cannot double-count. */
    fun getStepsForDay(dayKey: String): Int =
        StepSummaryPolicy.mergedCount(getLocalWatchStepsForDay(dayKey), getSetting(REMOTE_PHONE_STEPS_PREFIX + dayKey)?.toIntOrNull())

    fun applyPhoneStepSummary(dayKey: String, steps: Int, revision: Long): Boolean {
        if (runCatching { LocalDate.parse(dayKey) }.isFailure || steps < 0 || revision <= 0L) return false
        val key = REMOTE_PHONE_STEPS_PREFIX + dayKey
        val oldRevision = getSettingUpdatedAt(key)
        if (!StepSummaryPolicy.shouldApply(revision, oldRevision, steps)) return false
        val db = writableDatabase
        db.beginTransaction()
        try {
            putSetting(db, key, steps.toString(), revision, DeviceSource.PHONE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return true
    }

    /** The watch's own count excludes any phone summary received over Data Layer. */
    fun getLocalWatchStepsForDay(dayKey: String): Int {
        val storedTotal = readableDatabase.rawQuery(
            "SELECT steps FROM daily_steps WHERE day_key = ? LIMIT 1", arrayOf(dayKey)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0).coerceAtLeast(0) else 0 }
        val date = runCatching { LocalDate.parse(dayKey) }.getOrNull() ?: return storedTotal
        val zone = ZoneId.systemDefault()
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val all = samplesForDay(readableDatabase, start, end, null)
        val watch = samplesForDay(readableDatabase, start, end, DeviceSource.WATCH)
        val legacyBaseline = (storedTotal - StepSampleMerger.totalForRange(all, start, end)).coerceAtLeast(0)
        return (legacyBaseline + StepSampleMerger.totalForRange(watch, start, end))
            .coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    private fun samplesForDay(
        db: SQLiteDatabase,
        start: Long,
        end: Long,
        source: DeviceSource?
    ): List<StepSampleWindow> {
        val result = mutableListOf<StepSampleWindow>()
        val selection = if (source == null) "end_time > ? AND start_time < ?"
            else "source = ? AND end_time > ? AND start_time < ?"
        val args = if (source == null) arrayOf(start.toString(), end.toString())
            else arrayOf(source.wireValue, start.toString(), end.toString())
        db.query("step_samples", null, selection, args, null, null, "start_time ASC").use { cursor ->
            while (cursor.moveToNext()) result += cursor.toStepSample()
        }
        return result
    }

    private fun getSettingUpdatedAt(key: String): Long =
        readableDatabase.rawQuery("SELECT updated_at FROM settings WHERE key = ? LIMIT 1", arrayOf(key))
            .use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }

    fun getDailyGoal(): Int =
        getSetting(KEY_DAILY_GOAL)?.toIntOrNull()?.coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL) ?: DEFAULT_DAILY_GOAL

    fun getSharedSettings(): SharedSettings {
        val goal = getSetting(KEY_DAILY_GOAL)?.toIntOrNull()
            ?.coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL) ?: DEFAULT_DAILY_GOAL
        val revision = readableDatabase.query(
            "settings", arrayOf("updated_at", "updated_by"),
            "key = ?", arrayOf(KEY_DAILY_GOAL), null, null, null, "1"
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) to
                (DeviceSource.fromWireValue(cursor.getString(1)) ?: DeviceSource.WATCH)
            else 0L to DeviceSource.WATCH
        }
        return SharedSettings(
            dailyGoal = goal,
            updatedAtMillis = revision.first,
            updatedBy = revision.second,
            autoWalkEnabled = getSetting(KEY_AUTO_WALK_ENABLED)?.toBooleanStrictOrNull() ?: false,
            voiceCoachEnabled = getSetting(KEY_VOICE_COACH_ENABLED)?.toBooleanStrictOrNull() ?: false,
            profileAge = getSetting(KEY_PROFILE_AGE)?.toIntOrNull()?.coerceIn(0, 110) ?: 0
        )
    }

    fun setDailyGoal(goal: Int) = updateSharedSettings { current ->
        current.copy(dailyGoal = goal.coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL))
    }

    fun setAutoWalkEnabled(enabled: Boolean) = updateSharedSettings { current ->
        current.copy(autoWalkEnabled = enabled)
    }

    fun setVoiceCoachEnabled(enabled: Boolean) = updateSharedSettings { current ->
        current.copy(voiceCoachEnabled = enabled)
    }

    fun setProfileAge(age: Int) = updateSharedSettings { current ->
        current.copy(profileAge = age.coerceIn(0, 100))
    }

    private fun updateSharedSettings(transform: (SharedSettings) -> SharedSettings) {
        val current = getSharedSettings()
        val desired = transform(current)
        if (desired.dailyGoal == current.dailyGoal &&
            desired.autoWalkEnabled == current.autoWalkEnabled &&
            desired.voiceCoachEnabled == current.voiceCoachEnabled &&
            desired.profileAge == current.profileAge
        ) return
        saveSharedSettings(
            desired.copy(
                updatedAtMillis = maxOf(System.currentTimeMillis(), current.updatedAtMillis + 1L),
                updatedBy = DeviceSource.WATCH
            )
        )
    }

    /** Applies remote settings as one revision, without creating a sync loop. */
    fun applySharedSettings(settings: SharedSettings): Boolean {
        if (!settings.isValid()) return false
        val local = getSharedSettings()
        if (!settings.isNewerThan(local)) return false
        saveSharedSettings(settings)
        return true
    }

    private fun saveSharedSettings(settings: SharedSettings) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            putSetting(db, KEY_DAILY_GOAL,
                settings.dailyGoal.coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL).toString(),
                settings.updatedAtMillis, settings.updatedBy)
            putSetting(db, KEY_AUTO_WALK_ENABLED, settings.autoWalkEnabled.toString(),
                settings.updatedAtMillis, settings.updatedBy)
            putSetting(db, KEY_VOICE_COACH_ENABLED, settings.voiceCoachEnabled.toString(),
                settings.updatedAtMillis, settings.updatedBy)
            putSetting(db, KEY_PROFILE_AGE, settings.profileAge.coerceIn(0, 110).toString(),
                settings.updatedAtMillis, settings.updatedBy)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun getStepSamples(source: DeviceSource, sinceMillis: Long): List<StepSampleWindow> {
        val result = mutableListOf<StepSampleWindow>()
        readableDatabase.query("step_samples", null, "source = ? AND end_time >= ?",
            arrayOf(source.wireValue, sinceMillis.toString()), null, null, "start_time ASC").use { cursor ->
            while (cursor.moveToNext()) result += cursor.toStepSample()
        }
        return result
    }

    fun setHealthStatus(status: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            putSetting(db, KEY_HEALTH_STATUS, status.take(80), System.currentTimeMillis(), DeviceSource.WATCH)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun getHealthStatus(): String = getSetting(KEY_HEALTH_STATUS) ?: STATUS_NEEDS_PERMISSION

    private fun getSetting(key: String): String? =
        readableDatabase.rawQuery("SELECT value FROM settings WHERE key = ? LIMIT 1",
            arrayOf(key)).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    private fun putSetting(db: SQLiteDatabase, key: String, value: String, updatedAt: Long, source: DeviceSource) {
        db.insertWithOnConflict("settings", null, ContentValues().apply {
            put("key", key)
            put("value", value)
            put("updated_at", updatedAt)
            put("updated_by", source.wireValue)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun mergedStepsForDay(db: SQLiteDatabase, dayKey: String): Int {
        val date = LocalDate.parse(dayKey)
        val zone = ZoneId.systemDefault()
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val samples = mutableListOf<StepSampleWindow>()
        db.query("step_samples", null, "end_time > ? AND start_time < ?",
            arrayOf(start.toString(), end.toString()), null, null, "start_time ASC").use { cursor ->
            while (cursor.moveToNext()) samples += cursor.toStepSample()
        }
        return StepSampleMerger.totalForRange(samples, start, end)
    }

    private fun affectedDayKeys(sample: StepSampleWindow): List<String> {
        val zone = ZoneId.systemDefault()
        var date = Instant.ofEpochMilli(sample.startTimeMillis).atZone(zone).toLocalDate()
        val last = Instant.ofEpochMilli((sample.endTimeMillis - 1L).coerceAtLeast(sample.startTimeMillis))
            .atZone(zone).toLocalDate()
        val days = mutableListOf<String>()
        while (!date.isAfter(last)) {
            days += date.toString()
            date = date.plusDays(1)
        }
        return days
    }

    private fun adjustDailySteps(db: SQLiteDatabase, dayKey: String, delta: Int) {
        if (delta == 0) return
        val current = db.rawQuery("SELECT steps FROM daily_steps WHERE day_key = ? LIMIT 1",
            arrayOf(dayKey)).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else null }
        val next = ((current ?: 0).toLong() + delta.toLong()).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        if (current == null) {
            db.insertOrThrow("daily_steps", null, ContentValues().apply { put("day_key", dayKey); put("steps", next) })
        } else {
            db.update("daily_steps", ContentValues().apply { put("steps", next) }, "day_key = ?", arrayOf(dayKey))
        }
    }

    private fun android.database.Cursor.toStepSample(): StepSampleWindow {
        val onBody = getColumnIndexOrThrow("watch_on_body")
        return StepSampleWindow(
            id = getString(getColumnIndexOrThrow("id")),
            deviceSource = DeviceSource.fromWireValue(getString(getColumnIndexOrThrow("source")))
                ?: error("Unknown step sample source"),
            startTimeMillis = getLong(getColumnIndexOrThrow("start_time")),
            endTimeMillis = getLong(getColumnIndexOrThrow("end_time")),
            stepCount = getInt(getColumnIndexOrThrow("step_count")),
            watchOnBody = if (isNull(onBody)) null else getInt(onBody) != 0,
            updatedAtMillis = getLong(getColumnIndexOrThrow("updated_at"))
        )
    }

    companion object {
        private const val DATABASE_NAME = "adimrotam_wear.db"
        private const val DATABASE_VERSION = 5
        private const val REMOTE_PHONE_STEPS_PREFIX = "remote_phone_steps:"
        private const val KEY_DAILY_GOAL = "daily_goal"
        private const val KEY_AUTO_WALK_ENABLED = "auto_walk_enabled"
        private const val KEY_VOICE_COACH_ENABLED = "voice_coach_enabled"
        private const val KEY_PROFILE_AGE = "profile_age"
        private const val KEY_HEALTH_STATUS = "health_status"
        private const val MAX_STEP_SAMPLE_DURATION_MILLIS = 24L * 60L * 60L * 1000L
        const val DEFAULT_DAILY_GOAL = 8_000
        const val MIN_DAILY_GOAL = 1_000
        const val MAX_DAILY_GOAL = 100_000
        const val STATUS_NEEDS_PERMISSION = "permission_required"
        const val STATUS_UNSUPPORTED = "unsupported"
        const val STATUS_ERROR = "health_services_error"
        const val STATUS_REGISTERED = "passive_monitoring_registered"
        const val ACTION_STEPS_UPDATED = "com.xarionawashere.adimrotam.wear.STEPS_UPDATED"
    }
}
