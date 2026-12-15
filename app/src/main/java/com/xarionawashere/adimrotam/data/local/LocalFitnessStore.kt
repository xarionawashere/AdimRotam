package com.xarionawashere.adimrotam.data.local

import com.xarionawashere.adimrotam.data.repository.FitnessRepository
import com.xarionawashere.adimrotam.domain.model.*
import com.xarionawashere.adimrotam.domain.route.*
import com.xarionawashere.adimrotam.domain.calculation.*
import com.xarionawashere.adimrotam.PhoneDataLayerSync
import com.xarionawashere.adimrotam.StepWidgetProvider
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import com.xarionawashere.adimrotam.shared.sync.StepSampleMerger
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import android.database.Cursor
import android.util.Base64

/**
 * All activity data lives on this device. This database deliberately has no network or cloud
 * component. Changes to the schema must be accompanied by an explicit onUpgrade migration.
 */
internal class LocalFitnessStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION), FitnessRepository {

    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(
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
                note TEXT,
                wear_workout_id TEXT,
                wear_updated_at INTEGER NOT NULL DEFAULT 0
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
        db.execSQL("CREATE UNIQUE INDEX index_workouts_wear_workout_id ON workouts(wear_workout_id)")
        db.execSQL("CREATE INDEX index_track_points_workout_time ON track_points(workout_id, timestamp)")
        createFeatureTables(db)
        createStepSamplesTable(db)
        // A fresh database has no legacy daily-step totals to protect. Leave the sync cutoff
        // unset so samples already collected by the watch today can be imported on first launch.
    }

    private fun createFeatureTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS favorite_routes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                distance_meters REAL NOT NULL DEFAULT 0 CHECK(distance_meters >= 0),
                source_workout_id INTEGER,
                FOREIGN KEY(source_workout_id) REFERENCES workouts(id) ON DELETE SET NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS favorite_route_points (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                route_id INTEGER NOT NULL,
                ordinal INTEGER NOT NULL,
                timestamp INTEGER NOT NULL,
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                accuracy_meters REAL NOT NULL DEFAULT 0,
                altitude_meters REAL,
                speed_meters_per_second REAL,
                distance_from_previous_meters REAL NOT NULL DEFAULT 0,
                FOREIGN KEY(route_id) REFERENCES favorite_routes(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS workout_samples (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                workout_id INTEGER NOT NULL,
                timestamp INTEGER NOT NULL,
                heart_rate_bpm INTEGER NOT NULL CHECK(heart_rate_bpm BETWEEN 30 AND 240),
                FOREIGN KEY(workout_id) REFERENCES workouts(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_favorite_points_route_order ON favorite_route_points(route_id, ordinal)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_workout_samples_time ON workout_samples(workout_id, timestamp)")
    }

    private fun createStepSamplesTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS step_samples (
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
        db.execSQL("CREATE INDEX IF NOT EXISTS index_step_samples_source_time ON step_samples(source, start_time)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_step_samples_range ON step_samples(start_time, end_time)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 remains intact; version 2 adds routes/heart rate; version 3 adds step intervals.
        if (oldVersion < 2) createFeatureTables(db)
        if (oldVersion < 3) {
            createStepSamplesTable(db)
            if (!preferences.contains(KEY_STEP_SYNC_CUTOFF_MILLIS)) {
                preferences.edit().putLong(KEY_STEP_SYNC_CUTOFF_MILLIS, System.currentTimeMillis()).apply()
            }
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE workouts ADD COLUMN wear_workout_id TEXT")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_workouts_wear_workout_id ON workouts(wear_workout_id)")
        }
        if (oldVersion < 5) db.execSQL("ALTER TABLE workouts ADD COLUMN wear_updated_at INTEGER NOT NULL DEFAULT 0")
        if (newVersion > 5) {
            throw IllegalStateException("Missing local database migration from version $oldVersion to $newVersion")
        }
    }

    // ---- Daily steps and goal preferences ----
    fun currentDayKey(): String = LocalDate.now().toString()

    fun dayKeyDaysAgo(daysAgo: Long): String = LocalDate.now().minusDays(daysAgo).toString()

    fun dayLabel(dayKey: String): String = runCatching {
        LocalDate.parse(dayKey).format(DateTimeFormatter.ofPattern("EE", Locale.forLanguageTag("tr-TR")))
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.forLanguageTag("tr-TR")) else it.toString() }
    }.getOrDefault("—")

    override fun getStepsForDay(dayKey: String): Int {
        val local = getStoredStepsForDay(dayKey)
        val peerWatch = preferences.getInt(KEY_REMOTE_WATCH_STEPS_PREFIX + dayKey, -1)
            .takeIf { it >= 0 } ?: return local
        // Daily totals are latest-value snapshots, not deltas: max prevents replay/overlap double-counting.
        return maxOf(local, peerWatch)
    }

    /** Local phone-owned daily total, used when publishing the phone's own step snapshot. */
    fun getLocalStepsForDay(dayKey: String): Int {
        val storedTotal = getStoredStepsForDay(dayKey)
        val zone = ZoneId.systemDefault()
        val date = runCatching { LocalDate.parse(dayKey) }.getOrNull() ?: return storedTotal
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val allSamples = samplesForDay(readableDatabase, start, end)
        val allMerged = StepSampleMerger.totalForRange(allSamples, start, end)
        val phoneSamples = allSamples.filter { it.deviceSource == DeviceSource.PHONE }
        val phoneMerged = StepSampleMerger.totalForRange(phoneSamples, start, end)
        val legacyBaseline = (storedTotal - allMerged).coerceAtLeast(0)
        return (legacyBaseline + phoneMerged).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    }

    /** Apply one day-scoped remote watch summary if it has a newer revision. */
    fun applyRemoteWatchStepSummary(dayKey: String, steps: Int, revision: Long): Boolean {
        if (runCatching { LocalDate.parse(dayKey) }.isFailure || steps < 0 || revision <= 0L) return false
        val revisionKey = KEY_REMOTE_WATCH_REVISION_PREFIX + dayKey
        val previousRevision = preferences.getLong(revisionKey, 0L)
        if (revision < previousRevision) return false
        if (revision == previousRevision &&
            preferences.getInt(KEY_REMOTE_WATCH_STEPS_PREFIX + dayKey, -1) == steps
        ) return false
        preferences.edit()
            .putInt(KEY_REMOTE_WATCH_STEPS_PREFIX + dayKey, steps)
            .putLong(revisionKey, revision)
            .apply()
        StepWidgetProvider.refreshAll(appContext)
        return true
    }

    private fun getStoredStepsForDay(dayKey: String): Int =
        readableDatabase.rawQuery(
            "SELECT steps FROM daily_steps WHERE day_key = ? LIMIT 1",
            arrayOf(dayKey)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0).coerceAtLeast(0) else 0 }

    private fun samplesForDay(db: SQLiteDatabase, start: Long, end: Long): List<StepSampleWindow> {
        val samples = mutableListOf<StepSampleWindow>()
        db.query(
            "step_samples", null, "end_time > ? AND start_time < ?",
            arrayOf(start.toString(), end.toString()), null, null, "start_time ASC"
        ).use { cursor -> while (cursor.moveToNext()) samples += cursor.toStepSample() }
        return samples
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

    override fun getLastSevenDays(): List<DailySteps> = (6L downTo 0L).map { daysAgo ->
        val key = dayKeyDaysAgo(daysAgo)
        DailySteps(dayKey = key, steps = getStepsForDay(key))
    }

    override fun getDailyGoal(): Int = preferences.getInt(KEY_DAILY_GOAL, DEFAULT_DAILY_GOAL)
        .coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL)

    override fun setDailyGoal(goal: Int) {
        val normalized = goal.coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL)
        if (normalized == getDailyGoal()) return
        preferences.edit().putInt(KEY_DAILY_GOAL, normalized).apply()
        publishChangedSharedSettings()
        // A changed target affects the widget even when no new step event arrives.
        StepWidgetProvider.refreshAll(appContext)
    }

    /** Returns all cross-device preferences under one last-writer-wins revision. */
    fun getDailyGoalSettings(): SharedSettings {
        val currentGoal = getDailyGoal()
        val storedUpdatedAt = preferences.getLong(KEY_DAILY_GOAL_UPDATED_AT, -1L)
        val source = DeviceSource.fromWireValue(preferences.getString(KEY_DAILY_GOAL_UPDATED_BY, null))
            ?: DeviceSource.PHONE
        if (storedUpdatedAt < 0L) {
            // Legacy preferences have no trustworthy revision. Do not make them win over an
            // actual edit received from the paired watch.
            preferences.edit().putLong(KEY_DAILY_GOAL_UPDATED_AT, 0L)
                .putString(KEY_DAILY_GOAL_UPDATED_BY, source.wireValue).apply()
            return SharedSettings(
                dailyGoal = currentGoal,
                updatedAtMillis = 0L,
                updatedBy = source,
                autoWalkEnabled = isAutoWalkEnabled(),
                voiceCoachEnabled = isVoiceCoachEnabled(),
                profileAge = getProfileAge()
            )
        }
        return SharedSettings(
            dailyGoal = currentGoal,
            updatedAtMillis = storedUpdatedAt,
            updatedBy = source,
            autoWalkEnabled = isAutoWalkEnabled(),
            voiceCoachEnabled = isVoiceCoachEnabled(),
            profileAge = getProfileAge()
        )
    }

    override fun getSharedSettings(): SharedSettings = getDailyGoalSettings()

    private fun publishChangedSharedSettings() {
        val lastRevision = preferences.getLong(KEY_DAILY_GOAL_UPDATED_AT, 0L)
        val revision = maxOf(System.currentTimeMillis(), lastRevision + 1L)
        preferences.edit()
            .putLong(KEY_DAILY_GOAL_UPDATED_AT, revision)
            .putString(KEY_DAILY_GOAL_UPDATED_BY, DeviceSource.PHONE.wireValue)
            .apply()
        PhoneDataLayerSync.publishSettings(appContext, getDailyGoalSettings())
    }

    /** Applies all shared preferences from one revision without echoing it. */
    fun applySyncedDailyGoal(settings: SharedSettings): Boolean {
        if (!settings.isValid()) return false
        val local = getDailyGoalSettings()
        if (!settings.isNewerThan(local)) return false
        val editor = preferences.edit()
            .putInt(KEY_DAILY_GOAL, settings.dailyGoal.coerceIn(MIN_DAILY_GOAL, MAX_DAILY_GOAL))
            .putLong(KEY_DAILY_GOAL_UPDATED_AT, settings.updatedAtMillis)
            .putString(KEY_DAILY_GOAL_UPDATED_BY, settings.updatedBy.wireValue)
            .putBoolean(KEY_AUTO_WALK, settings.autoWalkEnabled)
            .putBoolean(KEY_VOICE_COACH, settings.voiceCoachEnabled)
            .putInt(KEY_PROFILE_AGE, settings.profileAge.coerceIn(0, 110))
        if (!settings.autoWalkEnabled) {
            editor.remove(KEY_AUTO_WINDOW_START).remove(KEY_AUTO_WINDOW_STEPS)
        }
        editor.apply()
        StepWidgetProvider.refreshAll(appContext)
        return true
    }

    fun hasStepSample(id: String): Boolean =
        readableDatabase.query("step_samples", arrayOf("id"), "id = ?", arrayOf(id),
            null, null, null, "1").use { it.moveToFirst() }

    /** Inserts an interval once and adjusts totals only by its marginal merged contribution. */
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
        } finally { db.endTransaction() }
    }

    /** Avoids adding pre-migration watch intervals already represented by the phone's legacy totals. */
    fun normalizeIncomingStepSample(sample: StepSampleWindow): StepSampleWindow? {
        if (!sample.isValid() || sample.stepCount <= 0) return null
        val cutoff = preferences.getLong(KEY_STEP_SYNC_CUTOFF_MILLIS, 0L)
        if (cutoff <= 0L || sample.deviceSource == DeviceSource.PHONE || sample.startTimeMillis >= cutoff) return sample

        // On an upgraded install, an old phone daily_steps total may already include this
        // day's activity. Backfill same-day watch data only when the current total is fully
        // explained by interval samples and therefore has no legacy phone-only baseline.
        val zone = ZoneId.systemDefault()
        val sampleDayKey = Instant.ofEpochMilli(sample.startTimeMillis).atZone(zone).toLocalDate().toString()
        val legacyBaselineSteps = (
            getStepsForDay(sampleDayKey) - mergedStepsForDay(readableDatabase, sampleDayKey)
        ).coerceAtLeast(0)
        if (StepSampleImportPolicy.shouldBackfillSameDaySampleBeforeCutoff(
                sample.startTimeMillis, cutoff, legacyBaselineSteps, zone
            )
        ) return sample

        if (sample.endTimeMillis <= cutoff) return null
        val duration = sample.endTimeMillis - sample.startTimeMillis
        if (duration <= 0L) return null
        val clipped = (sample.stepCount.toDouble() * (sample.endTimeMillis - cutoff).toDouble() /
            duration.toDouble()).roundToInt()
        if (clipped <= 0) return null
        return StepSampleWindow.fromInterval(sample.deviceSource, cutoff, sample.endTimeMillis, clipped,
            sample.watchOnBody, sample.updatedAtMillis)
    }

    fun getStepSamples(source: DeviceSource, sinceMillis: Long): List<StepSampleWindow> {
        val result = mutableListOf<StepSampleWindow>()
        readableDatabase.query("step_samples", null, "source = ? AND end_time >= ?",
            arrayOf(source.wireValue, sinceMillis.toString()), null, null, "start_time ASC").use { cursor ->
            while (cursor.moveToNext()) result += cursor.toStepSample()
        }
        return result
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
            db.insertOrThrow("daily_steps", null, ContentValues().apply {
                put("day_key", dayKey); put("steps", next); put("updated_at", System.currentTimeMillis())
            })
        } else {
            db.update("daily_steps", ContentValues().apply {
                put("steps", next); put("updated_at", System.currentTimeMillis())
            }, "day_key = ?", arrayOf(dayKey))
        }
    }

    private fun Cursor.toStepSample(): StepSampleWindow {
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

    override fun isTrackingEnabled(): Boolean = preferences.getBoolean(KEY_TRACKING_ENABLED, false)

    override fun setTrackingEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_TRACKING_ENABLED, enabled).apply()
    }

    fun getLastRawStepCounter(): Long? =
        if (preferences.contains(KEY_LAST_RAW_STEPS)) {
            preferences.getLong(KEY_LAST_RAW_STEPS, 0L)
        } else {
            null
        }

    fun getLastStepCounterDay(): String? = preferences.getString(KEY_LAST_RAW_DAY, null)

    fun getLastRawStepCounterTimestampMillis(): Long? =
        if (preferences.contains(KEY_LAST_RAW_STEP_TIMESTAMP)) {
            preferences.getLong(KEY_LAST_RAW_STEP_TIMESTAMP, 0L).takeIf { it > 0L }
        } else {
            null
        }

    fun saveRawStepCounter(
        rawCounter: Long,
        dayKey: String,
        sampleTimeMillis: Long = System.currentTimeMillis()
    ) {
        preferences.edit()
            .putLong(KEY_LAST_RAW_STEPS, rawCounter.coerceAtLeast(0L))
            .putString(KEY_LAST_RAW_DAY, dayKey)
            .putLong(KEY_LAST_RAW_STEP_TIMESTAMP, sampleTimeMillis.coerceAtLeast(0L))
            .apply()
    }

    /** Clear the hardware baseline so paused tracking cannot be counted retroactively. */
    fun clearRawStepCounterBaseline() {
        preferences.edit()
            .remove(KEY_LAST_RAW_STEPS)
            .remove(KEY_LAST_RAW_DAY)
            .remove(KEY_LAST_RAW_STEP_TIMESTAMP)
            .apply()
    }

    // ---- Workout lifecycle and GPS track points ----
    /** Upserts phone-visible watch workout state by its shared UUID, rejecting stale snapshots. */
    fun addSyncedWorkout(record: SharedWorkoutRecord): Boolean {
        if (!record.isValid() || record.source != DeviceSource.WATCH) return false
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = db.query(
                "workouts", arrayOf("id", "wear_updated_at"), "wear_workout_id = ?", arrayOf(record.id),
                null, null, null, "1"
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) to cursor.getLong(1) else null }
            if (existing != null && record.updatedAtMillis <= existing.second) return false
            val values = ContentValues().apply {
                put("started_at", record.startedAtMillis)
                put("ended_at", record.endedAtMillis)
                put("duration_seconds", record.durationSeconds)
                if (record.status == WorkoutSummary.STATUS_IN_PROGRESS && !record.paused) {
                    // The synced duration already includes all completed active segments. Start
                    // this device's local ticker at the received revision instead of counting
                    // the entire workout duration a second time.
                    put("active_since", System.currentTimeMillis())
                } else {
                    putNull("active_since")
                }
                put("distance_meters", record.distanceMeters)
                put("steps", record.steps)
                put("calories", record.calories)
                put("status", record.status)
                put("is_paused", if (record.status != WorkoutSummary.STATUS_IN_PROGRESS || record.paused) 1 else 0)
                put("note", if (record.distanceMeters > 0.0) "Wear OS yürüyüşü · rota noktaları saatte saklanmadı"
                    else "Wear OS yürüyüşü · mesafe adım verisinden tahmin edildi")
                put("wear_workout_id", record.id)
                put("wear_updated_at", record.updatedAtMillis)
            }
            if (existing != null) {
                db.update("workouts", values, "id = ?", arrayOf(existing.first.toString()))
            } else {
                val inserted = db.insertWithOnConflict(
                    "workouts", null, values, SQLiteDatabase.CONFLICT_IGNORE
                ) != -1L
                if (!inserted) return false
            }
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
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

    override fun getActiveWorkout(): WorkoutSummary? {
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

    override fun getRecentWorkouts(limit: Int): List<WorkoutSummary> {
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

    override fun getWorkout(id: Long): WorkoutSummary? {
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
        val db = writableDatabase
        db.beginTransaction()
        try {
            // This second check is deliberate: a GPS callback can race with pause/finish.
            // Never persist a point outside the workout's current active segment.
            val activeSince = db.rawQuery(
                "SELECT active_since FROM workouts WHERE id = ? AND status = ? AND is_paused = 0",
                arrayOf(workoutId.toString(), WorkoutSummary.STATUS_IN_PROGRESS)
            ).use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
            } ?: return
            if (point.timestampMillis < activeSince) return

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

    override fun getWorkoutElapsedSeconds(workoutId: Long, nowMillis: Long): Long {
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

    override fun getTrackPoints(workoutId: Long): List<WorkoutTrackPoint> {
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


    override fun getAllDailySteps(): List<DailySteps> {
        val result = mutableListOf<DailySteps>()
        readableDatabase.query("daily_steps", arrayOf("day_key", "steps"), null, null, null, null, "day_key ASC")
            .use { cursor ->
                while (cursor.moveToNext()) {
                    result += DailySteps(cursor.getString(0), cursor.getInt(1).coerceAtLeast(0))
                }
            }
        return result
    }

    // ---- Saved routes and heart-rate samples ----
    override fun saveFavoriteRoute(name: String, sourceWorkoutId: Long?, points: List<WorkoutTrackPoint>): Long {
        require(points.size >= 2) { "Favori rota için en az iki GPS noktası gerekli." }
        val cleanName = name.trim().take(80).ifBlank { "Favori rota" }
        val distance = points.sumOf { it.distanceFromPreviousMeters.takeIf { d -> d.isFinite() }?.coerceAtLeast(0.0) ?: 0.0 }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("name", cleanName)
                put("created_at", System.currentTimeMillis())
                put("distance_meters", distance)
                if (sourceWorkoutId == null) putNull("source_workout_id") else put("source_workout_id", sourceWorkoutId)
            }
            val routeId = db.insertOrThrow("favorite_routes", null, values)
            points.forEachIndexed { index, point ->
                val row = ContentValues().apply {
                    put("route_id", routeId)
                    put("ordinal", index)
                    put("timestamp", point.timestampMillis)
                    put("latitude", point.latitude)
                    put("longitude", point.longitude)
                    put("accuracy_meters", point.accuracyMeters.coerceAtLeast(0f))
                    point.altitudeMeters?.let { put("altitude_meters", it) }
                    point.speedMetersPerSecond?.let { put("speed_meters_per_second", it.coerceAtLeast(0f)) }
                    put("distance_from_previous_meters", point.distanceFromPreviousMeters.coerceAtLeast(0.0))
                }
                db.insertOrThrow("favorite_route_points", null, row)
            }
            db.setTransactionSuccessful()
            return routeId
        } finally {
            db.endTransaction()
        }
    }

    override fun getFavoriteRoutes(): List<FavoriteRoute> {
        val summaries = mutableListOf<FavoriteRoute>()
        readableDatabase.query(
            "favorite_routes", arrayOf("id", "name", "created_at", "distance_meters", "source_workout_id"),
            null, null, null, null, "created_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                summaries += FavoriteRoute(
                    id = id,
                    name = cursor.getString(1),
                    createdAtMillis = cursor.getLong(2),
                    distanceMeters = cursor.getDouble(3).coerceAtLeast(0.0),
                    sourceWorkoutId = if (cursor.isNull(4)) null else cursor.getLong(4),
                    points = getFavoriteRoutePoints(id)
                )
            }
        }
        return summaries
    }

    override fun getFavoriteRoute(routeId: Long): FavoriteRoute? =
        getFavoriteRoutes().firstOrNull { it.id == routeId }

    private fun getFavoriteRoutePoints(routeId: Long): List<WorkoutTrackPoint> {
        val result = mutableListOf<WorkoutTrackPoint>()
        readableDatabase.query(
            "favorite_route_points",
            arrayOf("timestamp", "latitude", "longitude", "accuracy_meters", "altitude_meters",
                "speed_meters_per_second", "distance_from_previous_meters"),
            "route_id = ?", arrayOf(routeId.toString()), null, null, "ordinal ASC"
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

    override fun deleteFavoriteRoute(routeId: Long) {
        writableDatabase.delete("favorite_routes", "id = ?", arrayOf(routeId.toString()))
    }

    override fun addHeartRateSample(workoutId: Long, timestampMillis: Long, bpm: Int) {
        if (bpm !in 30..240) return
        val workout = getWorkout(workoutId) ?: return
        if (!workout.isInProgress || workout.isPaused) return
        val values = ContentValues().apply {
            put("workout_id", workoutId)
            put("timestamp", timestampMillis)
            put("heart_rate_bpm", bpm)
        }
        writableDatabase.insert("workout_samples", null, values)
    }

    override fun getHeartRateSamples(workoutId: Long): List<HeartRateSample> {
        val result = mutableListOf<HeartRateSample>()
        readableDatabase.query(
            "workout_samples", arrayOf("timestamp", "heart_rate_bpm"), "workout_id = ?",
            arrayOf(workoutId.toString()), null, null, "timestamp ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) result += HeartRateSample(cursor.getLong(0), cursor.getInt(1))
        }
        return result
    }

    // ---- Automatic walk and voice-coach preferences ----
    override fun isAutoWalkEnabled(): Boolean = preferences.getBoolean(KEY_AUTO_WALK, false)
    override fun setAutoWalkEnabled(enabled: Boolean) {
        if (isAutoWalkEnabled() == enabled) return
        preferences.edit()
            .putBoolean(KEY_AUTO_WALK, enabled)
            .remove(KEY_AUTO_WINDOW_START)
            .remove(KEY_AUTO_WINDOW_STEPS)
            .apply()
        publishChangedSharedSettings()
    }

    override fun isVoiceCoachEnabled(): Boolean = preferences.getBoolean(KEY_VOICE_COACH, false)
    override fun setVoiceCoachEnabled(enabled: Boolean) {
        if (isVoiceCoachEnabled() == enabled) return
        preferences.edit().putBoolean(KEY_VOICE_COACH, enabled).apply()
        publishChangedSharedSettings()
    }

    override fun getProfileAge(): Int = preferences.getInt(KEY_PROFILE_AGE, 0).coerceIn(0, 110)
    override fun setProfileAge(age: Int) {
        val normalized = age.coerceIn(0, 110)
        if (getProfileAge() == normalized) return
        preferences.edit().putInt(KEY_PROFILE_AGE, normalized).apply()
        publishChangedSharedSettings()
    }

    /** Returns true once a conservative step-cadence threshold suggests a new walk. */
    fun shouldAutoStartWalk(nowMillis: Long, stepDelta: Int): Boolean {
        if (!isAutoWalkEnabled() || stepDelta <= 0) return false
        val lastAutoStart = preferences.getLong(KEY_LAST_AUTO_START, 0L)
        if (nowMillis - lastAutoStart < AUTO_WALK_COOLDOWN_MILLIS) return false
        val oldStart = preferences.getLong(KEY_AUTO_WINDOW_START, 0L)
        val oldCount = preferences.getInt(KEY_AUTO_WINDOW_STEPS, 0)
        val validWindow = oldStart > 0L && nowMillis >= oldStart &&
            nowMillis - oldStart <= AUTO_WALK_WINDOW_MILLIS
        val start = if (validWindow) oldStart else nowMillis
        val count = (if (validWindow) oldCount else 0) + stepDelta
        if (count >= AUTO_WALK_MIN_STEPS) {
            preferences.edit()
                .putLong(KEY_LAST_AUTO_START, nowMillis)
                .putLong(KEY_AUTO_WINDOW_START, 0L)
                .putInt(KEY_AUTO_WINDOW_STEPS, 0)
                .apply()
            return true
        }
        preferences.edit().putLong(KEY_AUTO_WINDOW_START, start).putInt(KEY_AUTO_WINDOW_STEPS, count).apply()
        return false
    }

    /** Complete local JSON snapshot. No account IDs, network calls, or external storage paths are included. */
    // ---- Local backup and restore ----
    override fun exportBackupJson(): String {
        val db = readableDatabase
        val tables = listOf("daily_steps", "workouts", "track_points", "workout_samples",
            "favorite_routes", "favorite_route_points")
        val tableData = JSONObject()
        tables.forEach { table ->
            val rows = JSONArray()
            db.rawQuery("SELECT * FROM $table", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val row = JSONObject()
                    for (index in 0 until cursor.columnCount) {
                        val name = cursor.getColumnName(index)
                        when (cursor.getType(index)) {
                            Cursor.FIELD_TYPE_NULL -> row.put(name, JSONObject.NULL)
                            Cursor.FIELD_TYPE_INTEGER -> row.put(name, cursor.getLong(index))
                            Cursor.FIELD_TYPE_FLOAT -> row.put(name, cursor.getDouble(index))
                            Cursor.FIELD_TYPE_BLOB -> row.put(name, Base64.encodeToString(cursor.getBlob(index), Base64.NO_WRAP))
                            else -> row.put(name, cursor.getString(index))
                        }
                    }
                    rows.put(row)
                }
            }
            tableData.put(table, rows)
        }
        val settings = JSONObject()
            .put(KEY_DAILY_GOAL, getDailyGoal())
            .put(KEY_AUTO_WALK, isAutoWalkEnabled())
            .put(KEY_VOICE_COACH, isVoiceCoachEnabled())
            .put(KEY_PROFILE_AGE, getProfileAge())
        val json = JSONObject()
            .put("format", "adimrotam-local-backup")
            .put("schema_version", 1)
            .put("exported_at", System.currentTimeMillis())
            .put("tables", tableData)
            .put("settings", settings)
            .toString(2)
        check(json.length <= MAX_BACKUP_JSON_CHARS) {
            "Yedek boyutu güvenli sınırı aşıyor. Daha küçük bir yedek için eski rota kayıtlarını temizle."
        }
        return json
    }

    /** Replaces local data only after validating the backup envelope; the change is transactional. */
    override fun restoreBackupJson(json: String) {
        require(json.isNotBlank()) { "Yedek dosyası boş." }
        require(json.length <= MAX_BACKUP_JSON_CHARS) {
            "Yedek dosyası güvenli boyut sınırını aşıyor."
        }
        val root = runCatching { JSONObject(json) }.getOrElse {
            throw IllegalArgumentException("Yedek dosyasının JSON biçimi okunamadı.", it)
        }
        require(root.optString("format") == "adimrotam-local-backup") {
            "Bu dosya AdımRotam yedeği değil."
        }
        require(root.optInt("schema_version") == 1) {
            "Yedek biçimi bu uygulama sürümüyle uyumlu değil."
        }

        val tables = root.optJSONObject("tables")
            ?: throw IllegalArgumentException("Yedekte tablo verileri bulunamadı.")
        val tableNames = BACKUP_TABLE_NAMES
        require(tables.length() == tableNames.size && tableNames.all { tables.has(it) }) {
            "Yedekte eksik veya tanınmayan veri tabloları var."
        }

        var totalRows = 0
        tableNames.forEach { table ->
            val rows = tables.optJSONArray(table)
                ?: throw IllegalArgumentException("Yedekte $table tablosu eksik.")
            val rowLimit = BACKUP_ROW_LIMITS[table] ?: MAX_BACKUP_TOTAL_ROWS
            require(rows.length() <= rowLimit) {
                "Yedekte $table tablosu güvenli kayıt sınırını aşıyor."
            }
            totalRows += rows.length()
            require(totalRows <= MAX_BACKUP_TOTAL_ROWS) {
                "Yedek çok fazla kayıt içeriyor; mevcut veriler korunarak işlem durduruldu."
            }

            val allowedColumns = BACKUP_TABLE_COLUMNS[table]
                ?: throw IllegalArgumentException("Yedekte tanınmayan tablo: $table")
            val requiredColumns = BACKUP_REQUIRED_COLUMNS[table].orEmpty()
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index)
                    ?: throw IllegalArgumentException("$table tablosundaki ${index + 1}. kayıt geçersiz.")
                val keys = row.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    require(key in allowedColumns) {
                        "$table tablosunda tanınmayan alan bulundu: $key"
                    }
                    validateBackupColumnValue(table, row, index, key)
                }
                require(requiredColumns.all { row.has(it) }) {
                    "$table tablosundaki ${index + 1}. kayıtta zorunlu alan eksik."
                }
                validateBackupRowSemantics(table, row, index)
            }
        }

        val settings = root.optJSONObject("settings")
            ?: throw IllegalArgumentException("Yedekte uygulama ayarları bulunamadı.")
        require(settings.opt(KEY_DAILY_GOAL) is Number) { "Yedekte günlük hedef geçersiz." }
        require(settings.opt(KEY_AUTO_WALK) is Boolean) { "Yedekte otomatik yürüyüş ayarı geçersiz." }
        require(settings.opt(KEY_VOICE_COACH) is Boolean) { "Yedekte sesli koçluk ayarı geçersiz." }
        require(settings.opt(KEY_PROFILE_AGE) is Number) { "Yedekte yaş bilgisi geçersiz." }
        val restoredGoal = settings.getInt(KEY_DAILY_GOAL)
        val restoredAge = settings.getInt(KEY_PROFILE_AGE)
        require(restoredGoal in MIN_DAILY_GOAL..MAX_DAILY_GOAL) { "Yedekte günlük hedef aralık dışında." }
        require(restoredAge in 0..110) { "Yedekte yaş bilgisi aralık dışında." }

        // Validate the whole envelope before touching the database. All row changes, including
        // synced step samples, happen in one SQLite transaction so a failed insert rolls back.
        val db = writableDatabase
        db.beginTransaction()
        try {
            listOf(
                "favorite_route_points", "favorite_routes", "workout_samples",
                "track_points", "workouts", "daily_steps", "step_samples"
            ).forEach { db.delete(it, null, null) }

            tableNames.forEach { table ->
                insertJsonRows(db, table, tables.getJSONArray(table))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        val now = System.currentTimeMillis()
        preferences.edit()
            .putInt(KEY_DAILY_GOAL, restoredGoal)
            .putLong(KEY_DAILY_GOAL_UPDATED_AT, now)
            .putString(KEY_DAILY_GOAL_UPDATED_BY, DeviceSource.PHONE.wireValue)
            .putBoolean(KEY_AUTO_WALK, settings.getBoolean(KEY_AUTO_WALK))
            .putBoolean(KEY_VOICE_COACH, settings.getBoolean(KEY_VOICE_COACH))
            .putInt(KEY_PROFILE_AGE, restoredAge)
            .putLong(KEY_STEP_SYNC_CUTOFF_MILLIS, now)
            .putBoolean(KEY_TRACKING_ENABLED, false)
            .remove(KEY_LAST_RAW_STEPS)
            .remove(KEY_LAST_RAW_DAY)
            .apply()

        // A restored phone goal is a new local edit and must be reconciled with the watch.
        PhoneDataLayerSync.publishSettings(appContext, getDailyGoalSettings())
    }

    private fun validateBackupRowSemantics(table: String, row: JSONObject, rowIndex: Int) {
        val prefix = "$table tablosundaki ${rowIndex + 1}. kayıt"
        fun number(key: String): Double? =
            if (row.isNull(key)) null else (row.opt(key) as? Number)?.toDouble()
        fun integer(key: String): Long? = number(key)?.takeIf { it % 1.0 == 0.0 }?.toLong()
        fun requireCoordinateRange() {
            require(number("latitude")?.let { it in -90.0..90.0 } == true) {
                "$prefix geçerli enlem içermiyor."
            }
            require(number("longitude")?.let { it in -180.0..180.0 } == true) {
                "$prefix geçerli boylam içermiyor."
            }
        }
        fun requireNonNegative(vararg fields: String) {
            fields.forEach { field ->
                require(number(field)?.let { it >= 0.0 } == true) {
                    "$prefix $field alanı negatif veya eksik."
                }
            }
        }

        when (table) {
            "daily_steps" -> {
                require(runCatching { LocalDate.parse(row.getString("day_key")) }.isSuccess) {
                    "$prefix geçerli gün anahtarı içermiyor."
                }
                requireNonNegative("steps", "updated_at")
                require(integer("steps")?.let { it in 0L..Int.MAX_VALUE.toLong() } == true) {
                    "$prefix adım sayısı sınır dışında."
                }
            }
            "workouts" -> {
                require(integer("id")?.let { it > 0L } == true) { "$prefix yürüyüş kimliği geçersiz." }
                requireNonNegative("started_at", "duration_seconds", "distance_meters", "steps", "calories")
                require(integer("steps") in 0L..Int.MAX_VALUE.toLong()) { "$prefix adım sayısı sınır dışında." }
                require(integer("calories")?.let { it in 0L..Int.MAX_VALUE.toLong() } == true) { "$prefix kalori değeri sınır dışında." }
                require(integer("is_paused")?.let { it in 0L..1L } == true) { "$prefix duraklatma değeri geçersiz." }
                val startedAt = integer("started_at") ?: 0L
                val endedAt = integer("ended_at")
                require(endedAt == null || endedAt >= startedAt) {
                    "$prefix bitiş zamanı başlangıç zamanından önce."
                }
            }
            "track_points" -> {
                require(integer("id")?.let { it > 0L } == true) { "$prefix nokta kimliği geçersiz." }
                require(integer("workout_id")?.let { it > 0L } == true) { "$prefix yürüyüş bağı geçersiz." }
                requireNonNegative("timestamp", "accuracy_meters", "distance_from_previous_meters")
                require(number("speed_meters_per_second")?.let { it >= 0.0 } != false) {
                    "$prefix hız değeri negatif."
                }
                requireCoordinateRange()
            }
            "workout_samples" -> {
                require(integer("id")?.let { it > 0L } == true) { "$prefix örnek kimliği geçersiz." }
                require(integer("workout_id")?.let { it > 0L } == true) { "$prefix yürüyüş bağı geçersiz." }
                requireNonNegative("timestamp")
                require(integer("heart_rate_bpm")?.let { it in 30L..240L } == true) { "$prefix nabız değeri 30–240 bpm aralığında olmalı." }
            }
            "favorite_routes" -> {
                require(integer("id")?.let { it > 0L } == true) { "$prefix rota kimliği geçersiz." }
                require(row.optString("name").isNotBlank()) { "$prefix rota adı boş." }
                requireNonNegative("created_at", "distance_meters")
                require(integer("source_workout_id")?.let { it > 0L } != false) {
                    "$prefix kaynak yürüyüş kimliği geçersiz."
                }
            }
            "favorite_route_points" -> {
                require(integer("id")?.let { it > 0L } == true) { "$prefix nokta kimliği geçersiz." }
                require(integer("route_id")?.let { it > 0L } == true) { "$prefix rota bağı geçersiz." }
                requireNonNegative("ordinal", "timestamp", "accuracy_meters", "distance_from_previous_meters")
                require(number("speed_meters_per_second")?.let { it >= 0.0 } != false) {
                    "$prefix hız değeri negatif."
                }
                requireCoordinateRange()
            }
        }
    }

    private fun validateBackupColumnValue(table: String, row: JSONObject, rowIndex: Int, key: String) {
        val location = "$table tablosundaki ${rowIndex + 1}. kayıt, $key alanı"
        if (row.isNull(key)) {
            require(key in BACKUP_NULLABLE_COLUMNS[table].orEmpty()) {
                "$location boş bırakılamaz."
            }
            return
        }

        val value = row.get(key)
        when {
            key in BACKUP_INTEGER_COLUMNS[table].orEmpty() -> {
                require(value is Number && value.toDouble().isFinite() &&
                    value.toDouble() % 1.0 == 0.0
                ) { "$location tam sayı olmalı." }
            }
            key in BACKUP_REAL_COLUMNS[table].orEmpty() -> {
                require(value is Number && value.toDouble().isFinite()) {
                    "$location geçerli bir sayı olmalı."
                }
            }
            key in BACKUP_TEXT_COLUMNS[table].orEmpty() -> {
                require(value is String) { "$location metin olmalı." }
            }
            else -> throw IllegalArgumentException("$location için veri türü tanımlı değil.")
        }
    }

    private fun insertJsonRows(db: SQLiteDatabase, table: String, rows: JSONArray) {
        val allowedColumns = BACKUP_TABLE_COLUMNS.getValue(table)
        for (index in 0 until rows.length()) {
            val jsonRow = rows.getJSONObject(index)
            val values = ContentValues()
            val keys = jsonRow.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                require(key in allowedColumns) { "$table tablosunda tanınmayan alan bulundu: $key" }
                if (jsonRow.isNull(key)) {
                    values.putNull(key)
                } else {
                    when (val value = jsonRow.get(key)) {
                        is Boolean -> values.put(key, if (value) 1 else 0)
                        is Int -> values.put(key, value)
                        is Long -> values.put(key, value)
                        is Double -> values.put(key, value)
                        is Float -> values.put(key, value)
                        is String -> values.put(key, value)
                        else -> throw IllegalArgumentException("$table tablosunda geçersiz veri türü var.")
                    }
                }
            }
            db.insertOrThrow(table, null, values)
        }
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
        note = getString(getColumnIndexOrThrow("note")),
        wearWorkoutId = getString(getColumnIndexOrThrow("wear_workout_id"))
            ?.takeIf { it.isNotBlank() }
    )

    companion object {
        private const val DATABASE_NAME = "adimrotam_local.db"
        private const val DATABASE_VERSION = 5
        private const val PREFERENCES_NAME = "adimrotam_preferences"
        private const val KEY_DAILY_GOAL = "daily_step_goal"
        private const val KEY_DAILY_GOAL_UPDATED_AT = "daily_step_goal_updated_at"
        private const val KEY_DAILY_GOAL_UPDATED_BY = "daily_step_goal_updated_by"
        private const val KEY_STEP_SYNC_CUTOFF_MILLIS = "wear_sync_cutoff_millis"
        private const val KEY_REMOTE_WATCH_STEPS_PREFIX = "remote_watch_steps:"
        private const val KEY_REMOTE_WATCH_REVISION_PREFIX = "remote_watch_revision:"
        private const val MAX_STEP_SAMPLE_DURATION_MILLIS = 24L * 60L * 60L * 1000L
        private const val KEY_TRACKING_ENABLED = "tracking_enabled"
        private const val KEY_LAST_RAW_STEPS = "last_raw_step_counter"
        private const val KEY_LAST_RAW_DAY = "last_raw_step_day"
        private const val KEY_LAST_RAW_STEP_TIMESTAMP = "last_raw_step_counter_at"
        private const val KEY_AUTO_WALK = "auto_walk_enabled"
        private const val KEY_VOICE_COACH = "voice_coach_enabled"
        private const val KEY_PROFILE_AGE = "profile_age"
        private const val KEY_AUTO_WINDOW_START = "auto_walk_window_start"
        private const val KEY_AUTO_WINDOW_STEPS = "auto_walk_window_steps"
        private const val KEY_LAST_AUTO_START = "auto_walk_last_start"
        private const val AUTO_WALK_MIN_STEPS = 45
        private const val AUTO_WALK_WINDOW_MILLIS = 120_000L
        private const val AUTO_WALK_COOLDOWN_MILLIS = 1_800_000L
        const val DEFAULT_DAILY_GOAL = 8_000
        const val MIN_DAILY_GOAL = 1_000
        const val MAX_DAILY_GOAL = 100_000

        private const val MAX_BACKUP_JSON_CHARS = 16 * 1024 * 1024
        private const val MAX_BACKUP_TOTAL_ROWS = 200_000
        private val BACKUP_TABLE_NAMES = listOf(
            "daily_steps", "workouts", "track_points",
            "workout_samples", "favorite_routes", "favorite_route_points"
        )
        private val BACKUP_ROW_LIMITS = mapOf(
            "daily_steps" to 50_000,
            "workouts" to 25_000,
            "track_points" to 150_000,
            "workout_samples" to 100_000,
            "favorite_routes" to 25_000,
            "favorite_route_points" to 150_000
        )
        private val BACKUP_TABLE_COLUMNS = mapOf(
            "daily_steps" to setOf("day_key", "steps", "updated_at"),
            "workouts" to setOf(
                "id", "started_at", "ended_at", "duration_seconds", "active_since",
                "distance_meters", "steps", "calories", "status", "is_paused", "note", "wear_workout_id", "wear_updated_at"
            ),
            "track_points" to setOf(
                "id", "workout_id", "timestamp", "latitude", "longitude", "accuracy_meters",
                "altitude_meters", "speed_meters_per_second", "distance_from_previous_meters"
            ),
            "workout_samples" to setOf("id", "workout_id", "timestamp", "heart_rate_bpm"),
            "favorite_routes" to setOf(
                "id", "name", "created_at", "distance_meters", "source_workout_id"
            ),
            "favorite_route_points" to setOf(
                "id", "route_id", "ordinal", "timestamp", "latitude", "longitude",
                "accuracy_meters", "altitude_meters", "speed_meters_per_second",
                "distance_from_previous_meters"
            )
        )
        private val BACKUP_INTEGER_COLUMNS = mapOf(
            "daily_steps" to setOf("steps", "updated_at"),
            "workouts" to setOf("id", "started_at", "ended_at", "duration_seconds", "active_since", "steps", "calories", "is_paused", "wear_updated_at"),
            "track_points" to setOf("id", "workout_id", "timestamp"),
            "workout_samples" to setOf("id", "workout_id", "timestamp", "heart_rate_bpm"),
            "favorite_routes" to setOf("id", "created_at", "source_workout_id"),
            "favorite_route_points" to setOf("id", "route_id", "ordinal", "timestamp")
        )
        private val BACKUP_REAL_COLUMNS = mapOf(
            "workouts" to setOf("distance_meters"),
            "track_points" to setOf("latitude", "longitude", "accuracy_meters", "altitude_meters", "speed_meters_per_second", "distance_from_previous_meters"),
            "favorite_routes" to setOf("distance_meters"),
            "favorite_route_points" to setOf("latitude", "longitude", "accuracy_meters", "altitude_meters", "speed_meters_per_second", "distance_from_previous_meters")
        )
        private val BACKUP_TEXT_COLUMNS = mapOf(
            "daily_steps" to setOf("day_key"),
            "workouts" to setOf("status", "note", "wear_workout_id"),
            "favorite_routes" to setOf("name")
        )
        private val BACKUP_NULLABLE_COLUMNS = mapOf(
            "workouts" to setOf("ended_at", "active_since", "note", "wear_workout_id"),
            "track_points" to setOf("altitude_meters", "speed_meters_per_second"),
            "favorite_routes" to setOf("source_workout_id"),
            "favorite_route_points" to setOf("altitude_meters", "speed_meters_per_second")
        )
        private val BACKUP_REQUIRED_COLUMNS = mapOf(
            "daily_steps" to setOf("day_key", "steps", "updated_at"),
            "workouts" to setOf(
                "id", "started_at", "duration_seconds", "distance_meters",
                "steps", "calories", "status", "is_paused"
            ),
            "track_points" to setOf(
                "id", "workout_id", "timestamp", "latitude", "longitude",
                "accuracy_meters", "distance_from_previous_meters"
            ),
            "workout_samples" to setOf("id", "workout_id", "timestamp", "heart_rate_bpm"),
            "favorite_routes" to setOf("id", "name", "created_at", "distance_meters"),
            "favorite_route_points" to setOf(
                "id", "route_id", "ordinal", "timestamp", "latitude", "longitude",
                "accuracy_meters", "distance_from_previous_meters"
            )
        )
    }
}
