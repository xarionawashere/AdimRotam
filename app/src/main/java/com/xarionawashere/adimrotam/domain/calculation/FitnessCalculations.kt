package com.xarionawashere.adimrotam.domain.calculation

import java.util.Locale
import kotlin.math.roundToInt

internal fun formatDuration(totalSeconds: Long): String {
    val safeSeconds = totalSeconds.coerceAtLeast(0L)
    val hours = safeSeconds / 3_600L
    val minutes = (safeSeconds % 3_600L) / 60L
    val seconds = safeSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
    }
}

internal fun formatDistance(meters: Double): String {
    val safeMeters = meters.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
    return if (safeMeters >= 1_000.0) {
        String.format(Locale.getDefault(), "%.2f km", safeMeters / 1_000.0)
    } else {
        "${safeMeters.roundToInt()} m"
    }
}

/**
 * Conservative placeholder for a walking-energy estimate until a user profile and a more
 * complete activity model are available. The UI should always label this value as approximate.
 */
internal fun estimateWalkingCalories(steps: Int): Int =
    (steps.coerceAtLeast(0) * 0.04).roundToInt()

/** Reject GPS jumps that are implausible for a walking workout and likely caused by poor fixes. */
internal fun isPlausibleWalkingGpsDelta(distanceMeters: Double, elapsedMillis: Long): Boolean {
    if (!distanceMeters.isFinite() || distanceMeters < 0.0 || elapsedMillis <= 0L) return false
    if (distanceMeters < 2.0) return false // Suppress stationary GPS drift.
    val elapsedSeconds = elapsedMillis / 1_000.0
    val allowedMeters = maxOf(35.0, elapsedSeconds * 8.0 + 10.0)
    return distanceMeters <= allowedMeters
}


/** Result of reconciling Android's cumulative step-counter value with the last stored sample. */
internal data class StepCounterUpdate(
    val rawCount: Long,
    val delta: Int,
    val resetBaseline: Boolean
)

/**
 * Produces only newly observed steps for the current local day. The first sample, a local-day
 * boundary, and a sensor counter reset establish a new baseline instead of inventing a delta.
 */
internal fun calculateStepCounterUpdate(
    rawCount: Long,
    previousRawCount: Long?,
    previousDayKey: String?,
    currentDayKey: String
): StepCounterUpdate {
    val raw = rawCount.coerceAtLeast(0L)
    val previous = previousRawCount
    if (previous == null || previousDayKey != currentDayKey || raw < previous) {
        return StepCounterUpdate(rawCount = raw, delta = 0, resetBaseline = true)
    }

    val difference = raw - previous
    return StepCounterUpdate(
        rawCount = raw,
        delta = difference.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
        resetBaseline = false
    )
}


internal fun formatDayLabel(dayKey: String): String = runCatching {
    val date = java.time.LocalDate.parse(dayKey)
    date.format(
        java.time.format.DateTimeFormatter.ofPattern(
            "EE",
            Locale.forLanguageTag("tr-TR")
        )
    ).replaceFirstChar {
        if (it.isLowerCase()) it.titlecase(Locale.forLanguageTag("tr-TR")) else it.toString()
    }
}.getOrDefault("—")

/** Fraction of a daily step goal completed, clamped for display. */
internal fun calculateStepProgress(steps: Int, goal: Int): Float =
    if (goal <= 0) 0f else (steps.coerceAtLeast(0).toFloat() / goal.toFloat()).coerceIn(0f, 1f)

/** Remaining steps never become negative after the goal has been reached. */
internal fun remainingSteps(steps: Int, goal: Int): Int =
    (goal.coerceAtLeast(0) - steps.coerceAtLeast(0)).coerceAtLeast(0)
