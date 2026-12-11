package com.xarionawashere.adimrotam

/**
 * Calculates bounded progress for the daily goal indicator.
 * Handles invalid goals and negative step counts defensively.
 */
internal fun calculateStepProgress(steps: Int, goal: Int): Float {
    if (goal <= 0) return 0f
    return (steps.coerceAtLeast(0).toFloat() / goal.toFloat()).coerceIn(0f, 1f)
}

internal fun remainingSteps(steps: Int, goal: Int): Int {
    return (goal.coerceAtLeast(0) - steps.coerceAtLeast(0)).coerceAtLeast(0)
}
