package com.xarionawashere.adimrotam

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * All activity data lives on this device. This database deliberately has no network or cloud
 * component. Changes to the schema must be accompanied by an explicit onUpgrade migration.
 */
internal class LocalFitnessStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE daily_steps (
                day_key TEXT PRIMARY KEY NOT NULL,
                steps INTEGER NOT NULL DEFAULT 0 CHECK(steps >= 0),
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE workouts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                started_at INTEGER NOT NULL,
                ended_at INTEGER,
                duration_seconds INTEGER NOT NULL DEFAULT 0 CHECK(duration_seconds >= 0),
                active_since INTEGER,
                distance_meters REAL NOT NULL DEFAULT 0 CHECK(distance_meters >= 0),
                steps INTEGER NOT NULL DEFAULT 0 CHECK(steps >= 0),
                calories INTEGER NOT NULL DEFAULT 0 CHECK(calories >= 0),
                status TEXT NOT NULL DEFAULT 'IN_PROGRESS',
                is_paused INTEGER NOT NULL DEFAULT 0,
                note TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE track_points (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                workout_id INTEGER NOT NULL,
                timestamp INTEGER NOT NULL,
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                accuracy_meters REAL NOT NULL,
                altitude_meters REAL,
                speed_meters_per_second REAL,
                distance_from_previous_meters REAL NOT NULL DEFAULT 0,
                FOREIGN KEY(workout_id) REFERENCES workouts(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX index_workouts_started_at ON workouts(started_at DESC)")
        db.execSQL("CREATE INDEX index_track_points_workout_time ON track_points(workout_id, timestamp)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Keep user data intact. Add versioned migrations here before increasing DATABASE_VERSION.
        if (oldVersion != newVersion) {
            throw IllegalStateException(
                "Missing local database migration from version ${oldVersion} to ${newVersion}"
            )
        }
    }

    fun currentDayKey(): String = LocalDate.now().toString()

    fun dayKeyDaysAgo(daysAgo: Long): String = LocalDate.now().minusDays(daysAgo).toString()

    fun dayLabel(dayKey: String): String = runCatching {
        LocalDate.parse(dayKey).format(DateTimeFormatter.ofPattern("EE", Locale.forLanguageTag("tr-TR")))
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.forLanguageTag("tr-TR")) else it.toString() }
    }.getOrDefault("—")

    fun getStepsForDay(dayKey: String = currentDayKey()): Int {
        readableDatabase.rawQuery(
            "SELECT steps FROM daily_steps WHERE day_key = ? LIMIT 1",
            arrayOf(dayKey)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0).coerceAtLeast(0) else 0
        }
    }

    fun addSteps(dayKey: String, delta: Int) {
        if (delta <= 0) return
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val rowExists = db.rawQuery(
                "SELECT 1 FROM daily_steps WHERE day_key = ? LIMIT 1",
                arrayOf(dayKey)
            ).use { cursor -> cursor.moveToFirst() }

            if (rowExists) {
                db.execSQL(
                    "UPDATE daily_steps SET steps = steps + ?, updated_at = ? WHERE day_key = ?",
                    arrayOf<Any>(delta, now, dayKey)
                )
            } else {
                val values = ContentValues().apply {
                    put("day_key", dayKey)
                    put("steps", delta)
                    put("updated_at", now)
                }
                db.insertOrThrow("daily_steps", null, values)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getLastSevenDays(): List<DailySteps> = (6L downTo 0L).map { daysAgo ->
        val key = dayKeyDaysAgo(daysAgo)
        DailySteps(dayKey = key, steps = getStepsForDay(key))
    }

    fun getDailyGoal(): Int = preferences.getInt(KEY_DAILY_GOAL, DEFAULT_DAILY_GOAL)
        .coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL)

    fun setDailyGoal(goal: Int) {
        preferences.edit()
            .putInt(KEY_DAILY_GOAL, goal.coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL))
            .apply()
    }

    fun isTrackingEnabled(): Boolean = preferences.getBoolean(KEY_TRACKING_ENABLED, false)

    fun setTrackingEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_TRACKING_ENABLED, enabled).apply()
    }

    fun getLastRawStepCounter(): Long? =
        if (preferences.contains(KEY_LAST_RAW_STEPS)) {
            preferences.getLong(KEY_LAST_RAW_STEPS, 0L)
        } else {
            null
        }

    fun getLastStepCounterDay(): String? = preferences.getString(KEY_LAST_RAW_DAY, null)

    fun saveRawStepCounter(rawCounter: Long, dayKey: String) {
        preferences.edit()
            .putLong(KEY_LAST_RAW_STEPS, rawCounter.coerceAtLeast(0L))
            .putString(KEY_LAST_RAW_DAY, dayKey)
            .apply()
    }

    /** Clear the hardware baseline so paused tracking cannot be counted retroactively. */
    fun clearRawStepCounterBaseline() {
        preferences.edit()
            .remove(KEY_LAST_RAW_STEPS)
            .remove(KEY_LAST_RAW_DAY)
            .apply()
    }

    fun beginWorkout(nowMillis: Long = System.currentTimeMillis()): Long {
        val values = ContentValues().apply {
            put("started_at", nowMillis)
            put("active_since", nowMillis)
            put("duration_seconds", 0L)
            put("distance_meters", 0.0)
            put("steps", 0)
            put("calories", 0)
            put("status", WorkoutSummary.STATUS_IN_PROGRESS)
            put("is_paused", 0)
        }
        return writableDatabase.insertOrThrow("workouts", null, values)
    }

    fun getActiveWorkout(): WorkoutSummary? {
        readableDatabase.query(
            "workouts",
            null,
            "status = ?",
            arrayOf(WorkoutSummary.STATUS_IN_PROGRESS),
            null,
            null,
            "started_at DESC",
            "1"
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toWorkoutSummary() else null
        }
    }

    fun getRecentWorkouts(limit: Int = 50): List<WorkoutSummary> {
        val safeLimit = limit.coerceIn(1, 200)
        val result = mutableListOf<WorkoutSummary>()
        readableDatabase.query(
            "workouts",
            null,
            "status = ?",
            arrayOf(WorkoutSummary.STATUS_COMPLETED),
            null,
            null,
            "started_at DESC",
            safeLimit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) result += cursor.toWorkoutSummary()
        }
        return result
    }

    fun getWorkout(id: Long): WorkoutSummary? {
        readableDatabase.query(
            "workouts", null, "id = ?", arrayOf(id.toString()), null, null, null, "1"
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toWorkoutSummary() else null
        }
    }

    fun addWorkoutSteps(workoutId: Long, delta: Int) {
        if (delta <= 0) return
        writableDatabase.execSQL(
            "UPDATE workouts SET steps = steps + ? WHERE id = ? AND status = ? AND is_paused = 0",
            arrayOf<Any>(delta, workoutId, WorkoutSummary.STATUS_IN_PROGRESS)
        )
    }

    fun addTrackPoint(
        workoutId: Long,
        point: WorkoutTrackPoint
    ) {
        if (!point.latitude.isFinite() || !point.longitude.isFinite()) return
        if (point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0) return
        writableDatabase.beginTransaction()
        try {
            val pointValues = ContentValues().apply {
                put("workout_id", workoutId)
                put("timestamp", point.timestampMillis)
                put("latitude", point.latitude)
                put("longitude", point.longitude)
                put("accuracy_meters", point.accuracyMeters.coerceAtLeast(0f))
                point.altitudeMeters?.let { put("altitude_meters", it) }
                point.speedMetersPerSecond?.let { put("speed_meters_per_second", it.coerceAtLeast(0f)) }
                put("distance_from_previous_meters", point.distanceFromPreviousMeters.coerceAtLeast(0.0))
            }
            writableDatabase.insertOrThrow("track_points", null, pointValues)
            writableDatabase.execSQL(
                "UPDATE workouts SET distance_meters = distance_meters + ? WHERE id = ? AND status = ?",
                arrayOf<Any>(
                    point.distanceFromPreviousMeters.coerceAtLeast(0.0),
                    workoutId,
                    WorkoutSummary.STATUS_IN_PROGRESS
                )
            )
            writableDatabase.setTransactionSuccessful()
        } finally {
            writableDatabase.endTransaction()
        }
    }

    fun pauseWorkout(workoutId: Long, nowMillis: Long = System.currentTimeMillis()) {
        val workout = getWorkout(workoutId) ?: return
        if (!workout.isInProgress || workout.isPaused) return
        val activeSince = workout.activeSinceMillis ?: nowMillis
        val elapsedSeconds = ((nowMillis - activeSince).coerceAtLeast(0L) / 1_000L)
        val values = ContentValues().apply {
            put("duration_seconds", workout.durationSeconds + elapsedSeconds)
            putNull("active_since")
            put("is_paused", 1)
        }
        writableDatabase.update(
            "workouts", values, "id = ? AND status = ?",
            arrayOf(workoutId.toString(), WorkoutSummary.STATUS_IN_PROGRESS)
        )
    }

    fun resumeWorkout(workoutId: Long, nowMillis: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("active_since", nowMillis)
            put("is_paused", 0)
        }
        writableDatabase.update(
            "workouts", values,
            "id = ? AND status = ? AND is_paused = 1",
            arrayOf(workoutId.toString(), WorkoutSummary.STATUS_IN_PROGRESS)
        )
    }

    fun getWorkoutElapsedSeconds(workoutId: Long, nowMillis: Long = System.currentTimeMillis()): Long {
        val workout = getWorkout(workoutId) ?: return 0L
        val activeSince = workout.activeSinceMillis
        return workout.durationSeconds + if (!workout.isPaused && activeSince != null) {
            (nowMillis - activeSince).coerceAtLeast(0L) / 1_000L
        } else {
            0L
        }
    }

    fun finishWorkout(workoutId: Long, nowMillis: Long = System.currentTimeMillis()): WorkoutSummary? {
        val workout = getWorkout(workoutId) ?: return null
        if (!workout.isInProgress) return workout

        val duration = getWorkoutElapsedSeconds(workoutId, nowMillis)
        val values = ContentValues().apply {
            put("ended_at", nowMillis)
            put("duration_seconds", duration)
            putNull("active_since")
            put("status", WorkoutSummary.STATUS_COMPLETED)
            put("is_paused", 1)
            put("calories", estimateWalkingCalories(workout.steps))
        }
        writableDatabase.update(
            "workouts", values, "id = ? AND status = ?",
            arrayOf(workoutId.toString(), WorkoutSummary.STATUS_IN_PROGRESS)
        )
        return getWorkout(workoutId)
    }

    fun getTrackPoints(workoutId: Long): List<WorkoutTrackPoint> {
        val result = mutableListOf<WorkoutTrackPoint>()
        readableDatabase.query(
            "track_points",
            arrayOf(
                "timestamp", "latitude", "longitude", "accuracy_meters", "altitude_meters",
                "speed_meters_per_second", "distance_from_previous_meters"
            ),
            "workout_id = ?",
            arrayOf(workoutId.toString()),
            null,
            null,
            "timestamp ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += WorkoutTrackPoint(
                    timestampMillis = cursor.getLong(0),
                    latitude = cursor.getDouble(1),
                    longitude = cursor.getDouble(2),
                    accuracyMeters = cursor.getFloat(3),
                    altitudeMeters = if (cursor.isNull(4)) null else cursor.getDouble(4),
                    speedMetersPerSecond = if (cursor.isNull(5)) null else cursor.getFloat(5),
                    distanceFromPreviousMeters = cursor.getDouble(6)
                )
            }
        }
        return result
    }

    private fun android.database.Cursor.toWorkoutSummary(): WorkoutSummary = WorkoutSummary(
        id = getLong(getColumnIndexOrThrow("id")),
        startedAtMillis = getLong(getColumnIndexOrThrow("started_at")),
        endedAtMillis = if (isNull(getColumnIndexOrThrow("ended_at"))) null
        else getLong(getColumnIndexOrThrow("ended_at")),
        durationSeconds = getLong(getColumnIndexOrThrow("duration_seconds")).coerceAtLeast(0L),
        distanceMeters = getDouble(getColumnIndexOrThrow("distance_meters")).coerceAtLeast(0.0),
        steps = getInt(getColumnIndexOrThrow("steps")).coerceAtLeast(0),
        calories = getInt(getColumnIndexOrThrow("calories")).coerceAtLeast(0),
        status = getString(getColumnIndexOrThrow("status")),
        isPaused = getInt(getColumnIndexOrThrow("is_paused")) != 0,
        activeSinceMillis = if (isNull(getColumnIndexOrThrow("active_since"))) null
        else getLong(getColumnIndexOrThrow("active_since")),
        note = getString(getColumnIndexOrThrow("note"))
    )

    companion object {
        private const val DATABASE_NAME = "adimrotam_local.db"
        private const val DATABASE_VERSION = 1
        private const val PREFERENCES_NAME = "adimrotam_preferences"
        private const val KEY_DAILY_GOAL = "daily_step_goal"
        private const val KEY_TRACKING_ENABLED = "tracking_enabled"
        private const val KEY_LAST_RAW_STEPS = "last_raw_step_counter"
        private const val KEY_LAST_RAW_DAY = "last_raw_step_day"
        const val DEFAULT_DAILY_GOAL = 8_000
        const val MIN_DAILY_GOAL = 1_000
        const val MAX_DAILY_GOAL = 60_000
    }
}
