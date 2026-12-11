package com.xarionawashere.adimrotam

import com.xarionawashere.adimrotam.domain.model.*
import com.xarionawashere.adimrotam.domain.calculation.*
import com.xarionawashere.adimrotam.domain.route.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteAnalyticsTest {
    private fun point(
        time: Long,
        lat: Double,
        lon: Double,
        distance: Double,
        altitude: Double? = null
    ) = WorkoutTrackPoint(
        timestampMillis = time,
        latitude = lat,
        longitude = lon,
        accuracyMeters = 5f,
        altitudeMeters = altitude,
        speedMetersPerSecond = null,
        distanceFromPreviousMeters = distance
    )

    @Test
    fun paceSeriesUsesPositiveDistanceAndElapsedTime() {
        val series = buildPaceSeries(
            listOf(
                point(1_000L, 41.0, 29.0, 0.0),
                point(61_000L, 41.0001, 29.001, 100.0)
            )
        )
        assertEquals(1, series.size)
        assertEquals(600.0, series.single().secondsPerKilometer, 0.01)
        assertEquals("10:00 dk/km", formatPace(series.single().secondsPerKilometer))
    }

    @Test
    fun paceSeriesIgnoresInvalidTimeAndTinyDistance() {
        val series = buildPaceSeries(
            listOf(
                point(2_000L, 41.0, 29.0, 0.0),
                point(1_000L, 41.0, 29.00001, 1.0),
                point(4_000L, 41.0, 29.00002, 2.0)
            )
        )
        assertTrue(series.isEmpty())
    }

    @Test
    fun altitudeProfileOnlyIncludesRealFiniteAltitude() {
        val series = buildElevationSeries(
            listOf(
                point(1_000L, 41.0, 29.0, 0.0, 20.0),
                point(2_000L, 41.0001, 29.0001, 10.0, null),
                point(3_000L, 41.0002, 29.0002, 10.0, 31.5)
            )
        )
        assertEquals(2, series.size)
        assertEquals(31.5, series.last().altitudeMeters, 0.001)
    }

    @Test
    fun heartRateZonesRejectInvalidReadingsAndUseFiveZones() {
        assertEquals(2, heartRateZoneIndex(130, 200))
        assertEquals(5, heartRateZoneIndex(185, 200))
        assertEquals(null, heartRateZoneIndex(20, 200))
        assertEquals(null, heartRateZoneIndex(210, 200))
        val zones = heartRateZones(
            listOf(HeartRateSample(0L, 130), HeartRateSample(5_000L, 130)),
            200
        )
        assertEquals(5, zones.size)
        assertEquals(5L, zones[1].durationSeconds)
    }

    @Test
    fun routeReversalPreservesEndpointsInOppositeOrder() {
        val points = listOf(
            point(1_000L, 41.0, 29.0, 0.0),
            point(2_000L, 41.001, 29.0, 110.0),
            point(3_000L, 41.002, 29.0, 110.0)
        )
        val reversed = reverseTrackPoints(points)
        assertEquals(points.last().latitude, reversed.first().latitude, 0.000001)
        assertEquals(points.first().latitude, reversed.last().latitude, 0.000001)
        assertEquals(0.0, reversed.first().distanceFromPreviousMeters, 0.0)
        assertTrue(reversed[1].distanceFromPreviousMeters > 100.0)
    }


    @Test
    fun reversingEmptyAndSinglePointRoutesIsSafe() {
        assertTrue(reverseTrackPoints(emptyList()).isEmpty())
        val only = point(1_000L, 41.0, 29.0, 0.0)
        assertEquals(listOf(only), reverseTrackPoints(listOf(only)))
    }

    @Test
    fun invalidMaximumHeartRateProducesNoZones() {
        assertTrue(heartRateZones(listOf(HeartRateSample(0L, 140)), 0).isEmpty())
        assertTrue(heartRateZones(listOf(HeartRateSample(0L, 140)), 300).isEmpty())
    }

    @Test
    fun paceFormattingRejectsNonFiniteAndNonPositiveValues() {
        assertEquals("—", formatPace(Double.NaN))
        assertEquals("—", formatPace(Double.POSITIVE_INFINITY))
        assertEquals("—", formatPace(0.0))
        assertEquals("—", formatPace(-1.0))
    }

    @Test
    fun haversineValidatesCoordinates() {
        assertTrue(haversineDistanceMeters(41.0, 29.0, 41.001, 29.0) in 100.0..120.0)
        assertEquals(0.0, haversineDistanceMeters(Double.NaN, 29.0, 41.0, 29.0), 0.0)
    }
}
