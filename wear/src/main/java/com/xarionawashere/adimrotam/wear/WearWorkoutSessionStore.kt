package com.xarionawashere.adimrotam.wear

import android.content.Context
import java.time.Instant
import java.time.ZoneId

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
    val segmentStartSteps: Int = 0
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
        segmentStartSteps = prefs.getInt(KEY_SEGMENT_START_STEPS, prefs.getInt(KEY_START_STEPS, 0))
    )

    fun start(currentSteps: Int, now: Long = System.currentTimeMillis()) {
        prefs.edit()
            .putBoolean(KEY_ACTIVE, true)
            .putBoolean(KEY_PAUSED, false)
            .putLong(KEY_STARTED_AT, now)
            .putLong(KEY_PAUSED_AT, 0L)
            .putLong(KEY_PAUSED_DURATION, 0L)
            .putInt(KEY_START_STEPS, currentSteps.coerceAtLeast(0))
            .putInt(KEY_SEGMENT_START_STEPS, currentSteps.coerceAtLeast(0))
            .putInt(KEY_ACCUMULATED_STEPS, 0)
            .apply()
    }

    fun togglePause(currentSteps: Int, now: Long = System.currentTimeMillis()) {
        val state = read()
        if (!state.active) return
        if (state.paused) {
            val pauseSpan = (now - state.pausedAtMillis).coerceAtLeast(0L)
            prefs.edit()
                .putBoolean(KEY_PAUSED, false)
                .putLong(KEY_PAUSED_AT, 0L)
                .putLong(KEY_PAUSED_DURATION, state.pausedDurationMillis + pauseSpan)
                .putInt(KEY_SEGMENT_START_STEPS, currentSteps.coerceAtLeast(0))
                .apply()
        } else {
            val segmentSteps = (currentSteps - state.segmentStartSteps).coerceAtLeast(0)
            val accumulatedSteps = (state.accumulatedSteps.toLong() + segmentSteps.toLong())
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            prefs.edit()
                .putBoolean(KEY_PAUSED, true)
                .putLong(KEY_PAUSED_AT, now)
                .putInt(KEY_ACCUMULATED_STEPS, accumulatedSteps)
                .apply()
        }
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

    fun finish(currentSteps: Int, now: Long = System.currentTimeMillis()): WatchWalkSession {
        val state = read()
        if (!state.active) return state
        val finalSegmentSteps = if (state.paused) 0 else
            (currentSteps - state.segmentStartSteps).coerceAtLeast(0)
        val summarySteps = (state.accumulatedSteps.toLong() + finalSegmentSteps.toLong())
            .coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val duration = elapsedSeconds(now)
        val calories = (summarySteps * CALORIES_PER_STEP).toInt().coerceAtLeast(0)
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
            .putInt(KEY_LAST_CALORIES, calories)
            .putString(KEY_ACTIVE_DAY, today)
            .putLong(KEY_ACTIVE_DAY_SECONDS, completedToday + duration)
            .apply()
        return read()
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
        private const val KEY_LAST_STEPS = "last_steps"
        private const val KEY_LAST_DURATION = "last_duration_seconds"
        private const val KEY_LAST_CALORIES = "last_calories"
        private const val KEY_ACTIVE_DAY = "active_day"
        private const val KEY_ACTIVE_DAY_SECONDS = "active_day_seconds"
        private const val CALORIES_PER_STEP = 0.04
    }
}
