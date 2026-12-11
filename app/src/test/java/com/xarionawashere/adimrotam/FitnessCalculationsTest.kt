package com.xarionawashere.adimrotam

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
