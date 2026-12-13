package com.xarionawashere.adimrotam.wear

import android.content.Context

internal data class WatchWalkSession(
    val active: Boolean,
    val paused: Boolean,
    val startedAtMillis: Long,
    val pausedAtMillis: Long,
    val pausedDurationMillis: Long,
    val startSteps: Int,
    val lastSteps: Int,
    val lastDurationSeconds: Long,
    val lastCalories: Int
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
        lastCalories = prefs.getInt(KEY_LAST_CALORIES, 0)
    )

    fun start(currentSteps: Int, now: Long = System.currentTimeMillis()) {
        prefs.edit()
            .putBoolean(KEY_ACTIVE, true)
            .putBoolean(KEY_PAUSED, false)
            .putLong(KEY_STARTED_AT, now)
            .putLong(KEY_PAUSED_AT, 0L)
            .putLong(KEY_PAUSED_DURATION, 0L)
            .putInt(KEY_START_STEPS, currentSteps.coerceAtLeast(0))
            .apply()
    }

    fun togglePause(now: Long = System.currentTimeMillis()) {
        val state = read()
        if (!state.active) return
        if (state.paused) {
            val pauseSpan = (now - state.pausedAtMillis).coerceAtLeast(0L)
            prefs.edit()
                .putBoolean(KEY_PAUSED, false)
                .putLong(KEY_PAUSED_AT, 0L)
                .putLong(KEY_PAUSED_DURATION, state.pausedDurationMillis + pauseSpan)
                .apply()
        } else {
            prefs.edit().putBoolean(KEY_PAUSED, true).putLong(KEY_PAUSED_AT, now).apply()
        }
    }

    fun elapsedSeconds(now: Long = System.currentTimeMillis()): Long {
        val state = read()
        if (!state.active || state.startedAtMillis <= 0L) return 0L
        val activePause = if (state.paused) (now - state.pausedAtMillis).coerceAtLeast(0L) else 0L
        return ((now - state.startedAtMillis - state.pausedDurationMillis - activePause).coerceAtLeast(0L) / 1_000L)
    }

    fun finish(currentSteps: Int, now: Long = System.currentTimeMillis()): WatchWalkSession {
        val state = read()
        val summarySteps = (currentSteps - state.startSteps).coerceAtLeast(0)
        val duration = elapsedSeconds(now)
        val calories = (summarySteps * CALORIES_PER_STEP).toInt().coerceAtLeast(0)
        prefs.edit()
            .putBoolean(KEY_ACTIVE, false)
            .putBoolean(KEY_PAUSED, false)
            .putLong(KEY_PAUSED_AT, 0L)
            .putInt(KEY_LAST_STEPS, summarySteps)
            .putLong(KEY_LAST_DURATION, duration)
            .putInt(KEY_LAST_CALORIES, calories)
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
        private const val KEY_LAST_STEPS = "last_steps"
        private const val KEY_LAST_DURATION = "last_duration_seconds"
        private const val KEY_LAST_CALORIES = "last_calories"
        private const val CALORIES_PER_STEP = 0.04
    }
}
