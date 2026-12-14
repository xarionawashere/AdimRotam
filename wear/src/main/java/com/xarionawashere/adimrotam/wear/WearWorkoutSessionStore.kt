package com.xarionawashere.adimrotam.wear

import android.content.Context
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

internal data class WatchWalkSession(
    val active: Boolean,
    val paused: Boolean,
    val startedAtMillis: Long,
    val pausedAtMillis: Long,
    val pausedDurationMillis: Long,
    val startSteps: Int,
    val lastSteps: Int,
    val lastDurationSeconds: Long,
    val lastCalories: Int,
    val accumulatedSteps: Int = 0,
    val segmentStartSteps: Int = 0,
    val currentExerciseSteps: Int = 0,
    val currentDistanceMeters: Double = 0.0,
    val remoteWorkout: SharedWorkoutRecord? = null
)

internal class WearWorkoutSessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("adimrotam_watch_walk", Context.MODE_PRIVATE)

    fun read(): WatchWalkSession = WatchWalkSession(
        active = prefs.getBoolean(KEY_ACTIVE, false),
        paused = prefs.getBoolean(KEY_PAUSED, false),
        startedAtMillis = prefs.getLong(KEY_STARTED_AT, 0L),
        pausedAtMillis = prefs.getLong(KEY_PAUSED_AT, 0L),
        pausedDurationMillis = prefs.getLong(KEY_PAUSED_DURATION, 0L),
        startSteps = prefs.getInt(KEY_START_STEPS, 0),
        lastSteps = prefs.getInt(KEY_LAST_STEPS, 0),
        lastDurationSeconds = prefs.getLong(KEY_LAST_DURATION, 0L),
        lastCalories = prefs.getInt(KEY_LAST_CALORIES, 0),
        accumulatedSteps = prefs.getInt(KEY_ACCUMULATED_STEPS, 0).coerceAtLeast(0),
        segmentStartSteps = prefs.getInt(KEY_SEGMENT_START_STEPS, prefs.getInt(KEY_START_STEPS, 0)),
        currentExerciseSteps = prefs.getInt(KEY_EXERCISE_STEPS, 0).coerceAtLeast(0),
        currentDistanceMeters = prefs.getFloat(KEY_EXERCISE_DISTANCE, 0f).toDouble().coerceAtLeast(0.0),
        remoteWorkout = readRemoteWorkout()
    )

    fun start(currentSteps: Int, now: Long = System.currentTimeMillis()) {
        prefs.edit()
            .putBoolean(KEY_ACTIVE, true)
            .putBoolean(KEY_PAUSED, false)
            .putLong(KEY_STARTED_AT, now)
            .putLong(KEY_PAUSED_AT, 0L)
            .putLong(KEY_PAUSED_DURATION, 0L)
            .putString(KEY_SESSION_ID, UUID.randomUUID().toString())
            .putInt(KEY_START_STEPS, currentSteps.coerceAtLeast(0))
            .putInt(KEY_SEGMENT_START_STEPS, currentSteps.coerceAtLeast(0))
            .putInt(KEY_ACCUMULATED_STEPS, 0)
            .putInt(KEY_EXERCISE_STEPS, 0)
            .putFloat(KEY_EXERCISE_DISTANCE, 0f)
            .remove(KEY_REMOTE_WORKOUT)
            .putLong(KEY_LAST_PHONE_METRICS_UPDATED_AT, 0L)
            .apply()
    }

    fun updateExerciseMetrics(steps: Int, distanceMeters: Double) {
        val state = read()
        if (!state.active) return
        prefs.edit()
            .putInt(KEY_EXERCISE_STEPS, steps.coerceAtLeast(state.currentExerciseSteps))
            .putFloat(KEY_EXERCISE_DISTANCE, distanceMeters.coerceAtLeast(state.currentDistanceMeters).toFloat())
            .apply()
    }

    fun currentSessionId(): String = prefs.getString(KEY_SESSION_ID, null).orEmpty()

    /** Store the phone-owned active workout so the watch renders the same live session. */
    fun setRemoteWorkout(record: SharedWorkoutRecord): Boolean {
        if (!record.isValid() || record.source != DeviceSource.PHONE) return false
        val current = readRemoteWorkout()
        if (current != null) {
            if (current.id == record.id && record.updatedAtMillis <= current.updatedAtMillis) return false
            if (current.id != record.id && record.startedAtMillis < current.startedAtMillis) return false
        }
        prefs.edit().putString(KEY_REMOTE_WORKOUT, record.toRemoteJson()).apply()
        return true
    }

    /** Apply phone GPS metrics only to the matching active watch-owned session. */
    fun updatePhoneMetrics(
        sessionId: String,
        steps: Int,
        distanceMeters: Double,
        updatedAtMillis: Long
    ): Boolean {
        if (sessionId.isBlank() || steps < 0 || !distanceMeters.isFinite() ||
            distanceMeters < 0.0 || updatedAtMillis <= prefs.getLong(KEY_LAST_PHONE_METRICS_UPDATED_AT, 0L)
        ) return false
        val state = read()
        if (!state.active || currentSessionId() != sessionId) return false
        updateExerciseMetrics(steps, distanceMeters)
        prefs.edit().putLong(KEY_LAST_PHONE_METRICS_UPDATED_AT, updatedAtMillis).apply()
        return true
    }

    private fun readRemoteWorkout(): SharedWorkoutRecord? =
        prefs.getString(KEY_REMOTE_WORKOUT, null)?.let { json ->
            runCatching {
                val value = JSONObject(json)
                val source = DeviceSource.fromWireValue(value.getString("source")) ?: return@runCatching null
                SharedWorkoutRecord(
                    id = value.getString("id"),
                    source = source,
                    startedAtMillis = value.getLong("started_at"),
                    endedAtMillis = value.optLong("ended_at", 0L).takeIf { it > 0L },
                    durationSeconds = value.getLong("duration_seconds"),
                    distanceMeters = value.getDouble("distance_meters"),
                    steps = value.getInt("steps"),
                    calories = value.getInt("calories"),
                    status = value.getString("status"),
                    updatedAtMillis = value.getLong("updated_at"),
                    paused = value.optBoolean("paused", false)
                ).takeIf { it.isValid() && it.source == DeviceSource.PHONE }
            }.getOrNull()
        }

    private fun SharedWorkoutRecord.toRemoteJson(): String = JSONObject()
        .put("id", id)
        .put("source", source.wireValue)
        .put("started_at", startedAtMillis)
        .put("ended_at", endedAtMillis ?: 0L)
        .put("duration_seconds", durationSeconds)
        .put("distance_meters", distanceMeters)
        .put("steps", steps)
        .put("calories", calories)
        .put("status", status)
        .put("updated_at", updatedAtMillis)
        .put("paused", paused)
        .toString()

    fun cancelActiveSession() {
        prefs.edit()
            .putBoolean(KEY_ACTIVE, false)
            .putBoolean(KEY_PAUSED, false)
            .putLong(KEY_PAUSED_AT, 0L)
            .putString(KEY_SESSION_ID, null)
            .apply()
    }

    fun getCurrentRecord(steps: Int, distanceMeters: Double, calories: Int): SharedWorkoutRecord? {
        val state = read()
        if (!state.active || state.startedAtMillis <= 0L) return null
        return SharedWorkoutRecord(
            id = currentSessionId().takeIf { it.isNotBlank() } ?: return null,
            source = DeviceSource.WATCH,
            startedAtMillis = state.startedAtMillis,
            endedAtMillis = null,
            durationSeconds = elapsedSeconds(),
            distanceMeters = maxOf(distanceMeters, state.currentDistanceMeters).coerceAtLeast(0.0),
            steps = (state.accumulatedSteps.toLong() +
                (maxOf(steps, state.currentExerciseSteps) - state.segmentStartSteps).coerceAtLeast(0).toLong())
                .coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
            calories = calories.coerceAtLeast(0),
            status = "IN_PROGRESS",
            updatedAtMillis = nextUpdatedAt(),
            paused = state.paused
        ).takeIf { it.isValid() }
    }

    /** Explicit pause state is safe to replay; duplicate PAUSE/RESUME commands do not toggle twice. */
    fun setPaused(shouldPause: Boolean, currentSteps: Int, now: Long = System.currentTimeMillis()) {
        val state = read()
        if (!state.active || state.paused == shouldPause) return
        if (shouldPause) {
            val segmentSteps = (currentSteps - state.segmentStartSteps).coerceAtLeast(0)
            val accumulatedSteps = (state.accumulatedSteps.toLong() + segmentSteps.toLong())
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            prefs.edit()
                .putBoolean(KEY_PAUSED, true)
                .putLong(KEY_PAUSED_AT, now)
                .putInt(KEY_ACCUMULATED_STEPS, accumulatedSteps)
                .apply()
        } else {
            val pauseSpan = (now - state.pausedAtMillis).coerceAtLeast(0L)
            prefs.edit()
                .putBoolean(KEY_PAUSED, false)
                .putLong(KEY_PAUSED_AT, 0L)
                .putLong(KEY_PAUSED_DURATION, state.pausedDurationMillis + pauseSpan)
                .putInt(KEY_SEGMENT_START_STEPS, currentSteps.coerceAtLeast(0))
                .apply()
        }
    }

    /** UI convenience only; transported commands should use explicit setPaused() states. */
    fun togglePause(currentSteps: Int, now: Long = System.currentTimeMillis()) {
        setPaused(!read().paused, currentSteps, now)
    }

    fun elapsedSeconds(now: Long = System.currentTimeMillis()): Long {
        val state = read()
        if (!state.active || state.startedAtMillis <= 0L) return 0L
        val activePause = if (state.paused) (now - state.pausedAtMillis).coerceAtLeast(0L) else 0L
        return ((now - state.startedAtMillis - state.pausedDurationMillis - activePause).coerceAtLeast(0L) / 1_000L)
    }

    fun activeSecondsToday(now: Long = System.currentTimeMillis()): Long {
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
        val completed = if (prefs.getString(KEY_ACTIVE_DAY, null) == today) {
            prefs.getLong(KEY_ACTIVE_DAY_SECONDS, 0L).coerceAtLeast(0L)
        } else 0L
        val state = read()
        val startedToday = state.active && state.startedAtMillis > 0L &&
            Instant.ofEpochMilli(state.startedAtMillis).atZone(zone).toLocalDate().toString() == today
        return completed + if (startedToday) elapsedSeconds(now) else 0L
    }

    fun finish(currentSteps: Int, now: Long = System.currentTimeMillis(), calories: Int? = null): WatchWalkSession {
        val state = read()
        if (!state.active) return state
        val liveSteps = maxOf(currentSteps, state.currentExerciseSteps)
        val finalSegmentSteps = if (state.paused) 0 else
            (liveSteps - state.segmentStartSteps).coerceAtLeast(0)
        val summarySteps = (state.accumulatedSteps.toLong() + finalSegmentSteps.toLong())
            .coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val duration = elapsedSeconds(now)
        val summaryCalories = maxOf((summarySteps * CALORIES_PER_STEP).toInt(), calories ?: 0).coerceAtLeast(0)
        val completedSessionId = prefs.getString(KEY_SESSION_ID, null)
            ?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
        val storedDay = prefs.getString(KEY_ACTIVE_DAY, null)
        val completedToday = if (storedDay == today) prefs.getLong(KEY_ACTIVE_DAY_SECONDS, 0L) else 0L
        prefs.edit()
            .putBoolean(KEY_ACTIVE, false)
            .putBoolean(KEY_PAUSED, false)
            .putLong(KEY_PAUSED_AT, 0L)
            .putInt(KEY_LAST_STEPS, summarySteps)
            .putInt(KEY_ACCUMULATED_STEPS, summarySteps)
            .putLong(KEY_LAST_DURATION, duration)
            .putInt(KEY_LAST_CALORIES, summaryCalories)
            .putString(KEY_LAST_COMPLETED_SESSION_ID, completedSessionId)
            .putLong(KEY_LAST_STARTED_AT, state.startedAtMillis)
            .putLong(KEY_LAST_ENDED_AT, now)
            .putLong(KEY_LAST_UPDATED_AT, maxOf(now, prefs.getLong(KEY_LAST_UPDATED_AT, 0L) + 1L))
            .putString(KEY_ACTIVE_DAY, today)
            .putLong(KEY_ACTIVE_DAY_SECONDS, completedToday + duration)
            .apply()
        return read()
    }

    /** The latest finished session is retained so the caller can enqueue a durable local copy. */
    fun getLastCompletedRecord(): SharedWorkoutRecord? {
        val id = prefs.getString(KEY_LAST_COMPLETED_SESSION_ID, null)?.takeIf { it.isNotBlank() }
            ?: return null
        val record = SharedWorkoutRecord(
            id = id,
            source = DeviceSource.WATCH,
            startedAtMillis = prefs.getLong(KEY_LAST_STARTED_AT, 0L),
            endedAtMillis = prefs.getLong(KEY_LAST_ENDED_AT, 0L).takeIf { it > 0L },
            durationSeconds = prefs.getLong(KEY_LAST_DURATION, 0L),
            // The watch currently records no GPS route, so it must not invent distance.
            distanceMeters = prefs.getFloat(KEY_EXERCISE_DISTANCE, 0f).toDouble().coerceAtLeast(0.0),
            steps = prefs.getInt(KEY_LAST_STEPS, 0).coerceAtLeast(0),
            calories = prefs.getInt(KEY_LAST_CALORIES, 0).coerceAtLeast(0),
            status = "COMPLETED",
            updatedAtMillis = prefs.getLong(KEY_LAST_UPDATED_AT, 0L)
        )
        return record.takeIf { it.isValid() }
    }

    private fun nextUpdatedAt(): Long {
        val revision = maxOf(System.currentTimeMillis(), prefs.getLong(KEY_LAST_UPDATED_AT, 0L) + 1L)
        prefs.edit().putLong(KEY_LAST_UPDATED_AT, revision).apply()
        return revision
    }

    companion object {
        private const val KEY_ACTIVE = "active"
        private const val KEY_PAUSED = "paused"
        private const val KEY_STARTED_AT = "started_at"
        private const val KEY_PAUSED_AT = "paused_at"
        private const val KEY_PAUSED_DURATION = "paused_duration"
        private const val KEY_START_STEPS = "start_steps"
        private const val KEY_SEGMENT_START_STEPS = "segment_start_steps"
        private const val KEY_ACCUMULATED_STEPS = "accumulated_steps"
        private const val KEY_EXERCISE_STEPS = "exercise_steps"
        private const val KEY_EXERCISE_DISTANCE = "exercise_distance_meters"
        private const val KEY_LAST_STEPS = "last_steps"
        private const val KEY_LAST_DURATION = "last_duration_seconds"
        private const val KEY_LAST_CALORIES = "last_calories"
        private const val KEY_SESSION_ID = "session_id"
        private const val KEY_LAST_COMPLETED_SESSION_ID = "last_completed_session_id"
        private const val KEY_LAST_STARTED_AT = "last_started_at"
        private const val KEY_LAST_ENDED_AT = "last_ended_at"
        private const val KEY_LAST_UPDATED_AT = "last_updated_at"
        private const val KEY_REMOTE_WORKOUT = "remote_phone_workout"
        private const val KEY_LAST_PHONE_METRICS_UPDATED_AT = "last_phone_metrics_updated_at"
        private const val KEY_ACTIVE_DAY = "active_day"
        private const val KEY_ACTIVE_DAY_SECONDS = "active_day_seconds"
        private const val CALORIES_PER_STEP = 0.04
    }
}
