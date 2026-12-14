package com.xarionawashere.adimrotam.shared.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutSessionPolicyTest {
    @Test fun counterIntervalCrossingSessionStartIsExcluded() {
        assertFalse(
            WorkoutSessionPolicy.canCountStepInterval(
                intervalStartMillis = 900L,
                intervalEndMillis = 1_100L,
                activeSinceMillis = 1_000L,
                isInProgress = true,
                isPaused = false
            )
        )
    }

    @Test fun intervalEntirelyInsideActiveSegmentIsCounted() {
        assertTrue(
            WorkoutSessionPolicy.canCountStepInterval(
                intervalStartMillis = 1_000L,
                intervalEndMillis = 1_200L,
                activeSinceMillis = 1_000L,
                isInProgress = true,
                isPaused = false
            )
        )
    }

    @Test fun missingBoundaryPausedOrFinishedWorkoutRejectsStepDelta() {
        assertFalse(WorkoutSessionPolicy.canCountStepInterval(1_100L, 1_200L, null, true, false))
        assertFalse(WorkoutSessionPolicy.canCountStepInterval(1_100L, 1_200L, 1_000L, true, true))
        assertFalse(WorkoutSessionPolicy.canCountStepInterval(1_100L, 1_200L, 1_000L, false, false))
    }

    @Test fun gpsPointBeforeCurrentActiveSegmentIsRejected() {
        assertFalse(WorkoutSessionPolicy.canAcceptGpsPoint(900L, 1_000L, true, false))
        assertFalse(WorkoutSessionPolicy.canAcceptGpsPoint(1_100L, 1_000L, true, true))
        assertTrue(WorkoutSessionPolicy.canAcceptGpsPoint(1_100L, 1_000L, true, false))
    }
}
