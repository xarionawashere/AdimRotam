package com.xarionawashere.adimrotam

import com.xarionawashere.adimrotam.domain.calculation.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class FitnessCalculationsTest {

    @Test
    fun durationFormatsMinutesAndHoursSafely() {
        assertEquals("00:00", formatDuration(0L))
        assertEquals("00:59", formatDuration(59L))
        assertEquals("01:00", formatDuration(60L))
        assertEquals("1:00:05", formatDuration(3_605L))
        assertEquals("00:00", formatDuration(-10L))
    }

    @Test
    fun distanceFormatsMetersAndKilometers() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("0 m", formatDistance(0.0))
            assertEquals("999 m", formatDistance(999.0))
            assertEquals("1.50 km", formatDistance(1_500.0))
            assertEquals("0 m", formatDistance(Double.NaN))
            assertEquals("0 m", formatDistance(Double.NEGATIVE_INFINITY))
        } finally {
            Locale.setDefault(originalLocale)
        }
    }


    @Test
    fun dailyGoalProgressIsClampedAndHandlesInvalidGoals() {
        assertEquals(0f, calculateStepProgress(0, 8_000), 0.0f)
        assertEquals(0.5f, calculateStepProgress(4_000, 8_000), 0.0001f)
        assertEquals(1f, calculateStepProgress(10_000, 8_000), 0.0f)
        assertEquals(0f, calculateStepProgress(1_000, 0), 0.0f)
        assertEquals(0f, calculateStepProgress(-10, 8_000), 0.0f)
    }

    @Test
    fun remainingStepsNeverGoesBelowZero() {
        assertEquals(8_000, remainingSteps(0, 8_000))
        assertEquals(3_000, remainingSteps(5_000, 8_000))
        assertEquals(0, remainingSteps(9_000, 8_000))
        assertEquals(8_000, remainingSteps(-1, 8_000))
    }

    @Test
    fun calorieEstimateNeverUsesNegativeSteps() {
        assertEquals(0, estimateWalkingCalories(-400))
        assertEquals(40, estimateWalkingCalories(1_000))
    }

    @Test
    fun plausibleGpsDeltaRejectsNoiseAndTeleportLikeJumps() {
        assertFalse(isPlausibleWalkingGpsDelta(0.5, 2_000L))
        assertFalse(isPlausibleWalkingGpsDelta(Double.NaN, 2_000L))
        assertFalse(isPlausibleWalkingGpsDelta(500.0, 2_000L))
        assertFalse(isPlausibleWalkingGpsDelta(5.0, 0L))
        assertTrue(isPlausibleWalkingGpsDelta(8.0, 2_000L))
    }
}


class StepCounterUpdateTest {

    @Test
    fun firstSampleEstablishesBaselineWithoutInventingSteps() {
        val update = calculateStepCounterUpdate(1_234L, null, null, "2026-12-11")
        assertEquals(1_234L, update.rawCount)
        assertEquals(0, update.delta)
        assertTrue(update.resetBaseline)
    }

    @Test
    fun sameDaySampleAddsOnlyTheNewDifference() {
        val update = calculateStepCounterUpdate(6_120L, 6_000L, "2026-12-11", "2026-12-11")
        assertEquals(6_120L, update.rawCount)
        assertEquals(120, update.delta)
        assertFalse(update.resetBaseline)
    }

    @Test
    fun dayChangeDoesNotAttributeStepsToTheWrongDay() {
        val update = calculateStepCounterUpdate(20_050L, 20_000L, "2026-12-10", "2026-12-11")
        assertEquals(0, update.delta)
        assertTrue(update.resetBaseline)
    }

    @Test
    fun sensorCounterResetDoesNotCreateANegativeDelta() {
        val update = calculateStepCounterUpdate(12L, 30_000L, "2026-12-11", "2026-12-11")
        assertEquals(0, update.delta)
        assertTrue(update.resetBaseline)
    }

    @Test
    fun negativeRawValuesAreNormalized() {
        val update = calculateStepCounterUpdate(-5L, 10L, "2026-12-11", "2026-12-11")
        assertEquals(0L, update.rawCount)
        assertEquals(0, update.delta)
        assertTrue(update.resetBaseline)
    }

    @Test
    fun dayLabelFallsBackSafelyForInvalidDate() {
        assertEquals("—", formatDayLabel("not-a-date"))
        assertTrue(formatDayLabel("2026-12-11").isNotBlank())
    }
}
