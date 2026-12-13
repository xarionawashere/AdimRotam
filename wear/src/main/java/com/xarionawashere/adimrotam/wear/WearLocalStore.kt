package com.xarionawashere.adimrotam.wear

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.shared.sync.StepSampleMerger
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
        putSetting(db, KEY_HEALTH_STATUS, STATUS_NEEDS_PERMISSION, System.currentTimeMillis(), DeviceSource.WATCH)
        db.execSQL("CREATE INDEX index_step_samples_range ON step_samples(start_time, end_time)")
        db.execSQL("CREATE INDEX index_step_samples_source_time ON step_samples(source, start_time)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE settings ADD COLUMN updated_by TEXT NOT NULL DEFAULT 'watch'")
            db.execSQL(
                "UPDATE settings SET updated_at = 0 WHERE key = '$KEY_DAILY_GOAL' " +
                    "AND CAST(value AS INTEGER) = $DEFAULT_DAILY_GOAL"
            )
        }
        if (newVersion > DATABASE_VERSION) {
            throw IllegalStateException("Missing Wear local-store migration from $oldVersion to $newVersion")
        }
    }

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

    /** Watch-originated samples only; used for a walk session so phone samples do not inflate it. */
    fun getTodayWatchRawSteps(): Int {
        val zone = ZoneId.systemDefault()
        val startOfToday = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        return getStepSamples(DeviceSource.WATCH, startOfToday)
            .sumOf { it.stepCount.toLong() }
            .coerceIn(0L, Int.MAX_VALUE.toLong())
            .toInt()
    }

    fun getStepsForDay(dayKey: String): Int =
        readableDatabase.rawQuery("SELECT steps FROM daily_steps WHERE day_key = ? LIMIT 1",
            arrayOf(dayKey)).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0).coerceAtLeast(0) else 0 }

    fun getDailyGoal(): Int =
        getSetting(KEY_DAILY_GOAL)?.toIntOrNull()?.coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL) ?: DEFAULT_DAILY_GOAL

    fun getSharedSettings(): SharedSettings {
        readableDatabase.query("settings", arrayOf("value", "updated_at", "updated_by"),
            "key = ?", arrayOf(KEY_DAILY_GOAL), null, null, null, "1").use { cursor ->
            if (!cursor.moveToFirst()) return SharedSettings(DEFAULT_DAILY_GOAL, 0L, DeviceSource.WATCH)
            return SharedSettings(
                dailyGoal = cursor.getString(0).toIntOrNull()?.coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL)
                    ?: DEFAULT_DAILY_GOAL,
                updatedAtMillis = cursor.getLong(1),
                updatedBy = DeviceSource.fromWireValue(cursor.getString(2)) ?: DeviceSource.WATCH
            )
        }
    }

    fun setDailyGoal(goal: Int) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            putSetting(db, KEY_DAILY_GOAL, goal.coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL).toString(),
                System.currentTimeMillis(), DeviceSource.WATCH)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Applies remote settings without creating a new local revision or sync loop. */
    fun applySharedSettings(settings: SharedSettings): Boolean {
        if (!settings.isValid()) return false
        val local = getSharedSettings()
        val incomingWins = settings.updatedAtMillis > local.updatedAtMillis ||
            (settings.updatedAtMillis == local.updatedAtMillis &&
                settings.updatedBy.wireValue > local.updatedBy.wireValue)
        if (!incomingWins) return false
        val db = writableDatabase
        db.beginTransaction()
        try {
            putSetting(db, KEY_DAILY_GOAL,
                settings.dailyGoal.coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL).toString(),
                settings.updatedAtMillis, settings.updatedBy)
            db.setTransactionSuccessful()
            return true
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
        private const val DATABASE_VERSION = 2
        private const val KEY_DAILY_GOAL = "daily_goal"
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
