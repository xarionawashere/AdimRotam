package com.xarionawashere.adimrotam

import org.junit.Assert.assertEquals
import org.junit.Test

class StepProgressTest {
    @Test
    fun progressIsZeroAtStart() {
        assertEquals(0f, calculateStepProgress(0, 8_000), 0.0001f)
    }

    @Test
    fun progressIsCalculatedForPartialGoal() {
        assertEquals(0.5f, calculateStepProgress(4_000, 8_000), 0.0001f)
    }

    @Test
    fun progressNeverExceedsOne() {
        assertEquals(1f, calculateStepProgress(9_000, 8_000), 0.0001f)
    }

    @Test
    fun negativeValuesAreHandledSafely() {
        assertEquals(0f, calculateStepProgress(-100, 8_000), 0.0001f)
        assertEquals(8_000, remainingSteps(-100, 8_000))
    }

    @Test
    fun invalidGoalDoesNotDivideByZero() {
        assertEquals(0f, calculateStepProgress(500, 0), 0.0001f)
        assertEquals(0, remainingSteps(500, -1))
    }

    @Test
    fun remainingStepsNeverBecomesNegative() {
        assertEquals(0, remainingSteps(9_000, 8_000))
        assertEquals(4_000, remainingSteps(4_000, 8_000))
    }
}
