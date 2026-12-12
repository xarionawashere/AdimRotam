package com.xarionawashere.adimrotam.wear

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import java.time.Instant
import java.time.ZoneId
import java.time.LocalDate

/** Watch-owned SQLite store; step samples remain available while the phone is off or disconnected. */
internal class WearLocalStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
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
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE daily_steps (
                day_key TEXT PRIMARY KEY NOT NULL,
                steps INTEGER NOT NULL DEFAULT 0 CHECK(steps >= 0)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE settings (
                key TEXT PRIMARY KEY NOT NULL,
                value TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        putSetting(db, KEY_DAILY_GOAL, DEFAULT_DAILY_GOAL.toString(), System.currentTimeMillis())
        putSetting(db, KEY_HEALTH_STATUS, STATUS_NEEDS_PERMISSION, System.currentTimeMillis())
        db.execSQL("CREATE INDEX index_step_samples_range ON step_samples(start_time, end_time)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion != newVersion) {
            throw IllegalStateException(
                "Missing Wear local-store migration from " + oldVersion + " to " + newVersion
            )
        }
    }

    /** Insert each stable interval at most once; only a new sample increments the cached daily sum. */
    fun addStepSample(sample: StepSampleWindow): Boolean {
        if (!sample.isValid() || sample.stepCount == 0) return false
        val dayKey = Instant.ofEpochMilli(sample.startTimeMillis)
            .atZone(ZoneId.systemDefault()).toLocalDate().toString()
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
        val db = writableDatabase
        db.beginTransaction()
        try {
            val inserted = db.insertWithOnConflict(
                "step_samples", null, values, SQLiteDatabase.CONFLICT_IGNORE
            )
            if (inserted == -1L) return false

            val current = db.rawQuery(
                "SELECT steps FROM daily_steps WHERE day_key = ? LIMIT 1",
                arrayOf(dayKey)
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else null }
            if (current == null) {
                db.insertOrThrow(
                    "daily_steps", null,
                    ContentValues().apply {
                        put("day_key", dayKey)
                        put("steps", sample.stepCount)
                    }
                )
            } else {
                db.update(
                    "daily_steps",
                    ContentValues().apply { put("steps", current + sample.stepCount) },
                    "day_key = ?", arrayOf(dayKey)
                )
            }
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    fun getTodaySteps(): Int =
        getStepsForDay(LocalDate.now(ZoneId.systemDefault()).toString())

    fun getStepsForDay(dayKey: String): Int =
        readableDatabase.rawQuery(
            "SELECT steps FROM daily_steps WHERE day_key = ? LIMIT 1",
            arrayOf(dayKey)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0).coerceAtLeast(0) else 0 }

    fun getDailyGoal(): Int =
        getSetting(KEY_DAILY_GOAL)?.toIntOrNull()?.coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL)
            ?: DEFAULT_DAILY_GOAL

    fun setDailyGoal(goal: Int) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            putSetting(
                db, KEY_DAILY_GOAL,
                goal.coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL).toString(),
                System.currentTimeMillis()
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun setHealthStatus(status: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            putSetting(db, KEY_HEALTH_STATUS, status.take(80), System.currentTimeMillis())
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getHealthStatus(): String = getSetting(KEY_HEALTH_STATUS) ?: STATUS_NEEDS_PERMISSION

    private fun getSetting(key: String): String? =
        readableDatabase.rawQuery(
            "SELECT value FROM settings WHERE key = ? LIMIT 1",
            arrayOf(key)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    private fun putSetting(db: SQLiteDatabase, key: String, value: String, updatedAt: Long) {
        db.insertWithOnConflict(
            "settings",
            null,
            ContentValues().apply {
                put("key", key)
                put("value", value)
                put("updated_at", updatedAt)
            },
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    companion object {
        private const val DATABASE_NAME = "adimrotam_wear.db"
        private const val DATABASE_VERSION = 1
        private const val KEY_DAILY_GOAL = "daily_goal"
        private const val KEY_HEALTH_STATUS = "health_status"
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
