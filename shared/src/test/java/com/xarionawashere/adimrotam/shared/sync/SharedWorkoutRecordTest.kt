package com.xarionawashere.adimrotam.shared.sync

import com.xarionawashere.adimrotam.shared.model.DeviceSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedWorkoutRecordTest {
    private fun record(
        startedAt: Long = 1_000L,
        endedAt: Long? = 2_000L,
        durationSeconds: Long = 60L,
        distanceMeters: Double = 0.0,
        steps: Int = 120,
        calories: Int = 4,
        status: String = "COMPLETED"
    ) = SharedWorkoutRecord(
        id = "b29fd841-4a17-4e7a-92dd-75decc20c5a1",
        source = DeviceSource.WATCH,
        startedAtMillis = startedAt,
        endedAtMillis = endedAt,
        durationSeconds = durationSeconds,
        distanceMeters = distanceMeters,
        steps = steps,
        calories = calories,
        status = status,
        updatedAtMillis = 2_000L
    )

    @Test fun completedWatchWorkoutSummaryIsValidWithoutInventedGpsDistance() {
        assertTrue(record(distanceMeters = 0.0).isValid())
    }

    @Test fun invalidTimeBoundsAndNegativeMetricsAreRejected() {
        assertFalse(record(startedAt = 2_001L, endedAt = 2_000L).isValid())
        assertFalse(record(durationSeconds = -1L).isValid())
        assertFalse(record(distanceMeters = Double.NaN).isValid())
        assertFalse(record(steps = -1).isValid())
        assertFalse(record(calories = -1).isValid())
    }

    @Test fun completedSummaryMustHaveAnEndTimeAtPersistenceBoundary() {
        assertTrue(record(endedAt = null, status = "IN_PROGRESS").isValid())
        assertFalse(record(endedAt = null, status = "COMPLETED").isValid())
    }

    @Test fun pausedStateIsOnlyValidForAnActiveWorkout() {
        val active = record(endedAt = null, status = "IN_PROGRESS")
        assertTrue(active.copy(paused = true).isValid())
        assertFalse(record(status = "COMPLETED").copy(paused = true).isValid())
    }
}
