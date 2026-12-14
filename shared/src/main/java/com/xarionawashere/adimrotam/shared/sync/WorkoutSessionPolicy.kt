package com.xarionawashere.adimrotam.shared.sync

/**
 * Session-boundary rules shared by workout collection code and plain JVM tests.
 *
 * Counter deltas are interval-based. If a sensor interval starts before the current active
 * segment (start, resume, or the last known sensor timestamp), its steps cannot be safely split
 * between in-session and out-of-session activity, so the whole delta is excluded from the workout.
 * Daily step collection remains independent of this workout-only decision.
 */
object WorkoutSessionPolicy {
    fun canCountStepInterval(
        intervalStartMillis: Long?,
        intervalEndMillis: Long,
        activeSinceMillis: Long?,
        isInProgress: Boolean,
        isPaused: Boolean
    ): Boolean {
        if (!isInProgress || isPaused) return false
        val intervalStart = intervalStartMillis ?: return false
        val activeSince = activeSinceMillis ?: return false
        return intervalStart >= activeSince &&
            intervalEndMillis >= intervalStart &&
            intervalEndMillis >= activeSince
    }

    fun canAcceptGpsPoint(
        pointTimeMillis: Long,
        activeSinceMillis: Long?,
        isInProgress: Boolean,
        isPaused: Boolean
    ): Boolean {
        if (!isInProgress || isPaused) return false
        val activeSince = activeSinceMillis ?: return false
        return pointTimeMillis >= activeSince
    }
}
