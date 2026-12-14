package com.xarionawashere.adimrotam.domain.model

/** A day-keyed, locally stored step total. The key uses the device's local calendar date. */
internal data class DailySteps(
    val dayKey: String,
    val steps: Int
)

/**
 * A locally stored walking session. Distances and sensor-derived values are estimates, not
 * medical measurements. [activeSinceMillis] is non-null while a session is actively running.
 */
internal data class WorkoutSummary(
    val id: Long,
    val startedAtMillis: Long,
    val endedAtMillis: Long?,
    val durationSeconds: Long,
    val distanceMeters: Double,
    val steps: Int,
    val calories: Int,
    val status: String,
    val isPaused: Boolean,
    val activeSinceMillis: Long?,
    val note: String?,
    /** Non-null for a workout whose lifecycle is owned by the paired Wear OS session. */
    val wearWorkoutId: String? = null
) {
    val isInProgress: Boolean get() = status == STATUS_IN_PROGRESS

    companion object {
        const val STATUS_IN_PROGRESS = "IN_PROGRESS"
        const val STATUS_COMPLETED = "COMPLETED"
    }
}

/** One accepted GPS sample belonging to a locally stored workout. */
internal data class WorkoutTrackPoint(
    val timestampMillis: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val altitudeMeters: Double?,
    val speedMetersPerSecond: Float?,
    val distanceFromPreviousMeters: Double
)
