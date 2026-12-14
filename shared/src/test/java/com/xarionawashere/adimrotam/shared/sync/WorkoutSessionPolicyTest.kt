package com.xarionawashere.adimrotam.shared.sync

import org.junit.Assert.assertEquals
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

    @Test fun pausedWatchWorkoutDoesNotShowStepsAddedDuringPause() {
        assertEquals(120, WorkoutSessionPolicy.visibleSessionSteps(
            isActive = true,
            isPaused = true,
            lastSteps = 0,
            accumulatedSteps = 120,
            segmentStartSteps = 1_000,
            currentSteps = 1_900
        ))
    }

    @Test fun resumedWatchWorkoutAddsOnlyTheCurrentActiveSegment() {
        assertEquals(170, WorkoutSessionPolicy.visibleSessionSteps(
            isActive = true,
            isPaused = false,
            lastSteps = 0,
            accumulatedSteps = 120,
            segmentStartSteps = 1_500,
            currentSteps = 1_550
        ))
    }

    @Test fun finishedWatchWorkoutShowsItsStoredSummary() {
        assertEquals(240, WorkoutSessionPolicy.visibleSessionSteps(
            isActive = false,
            isPaused = false,
            lastSteps = 240,
            accumulatedSteps = 120,
            segmentStartSteps = 1_500,
            currentSteps = 1_600
        ))
    }
}
