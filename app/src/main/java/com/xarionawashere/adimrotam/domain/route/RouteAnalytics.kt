package com.xarionawashere.adimrotam.domain.route

import com.xarionawashere.adimrotam.domain.model.WorkoutTrackPoint

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal data class FavoriteRoute(
    val id: Long,
    val name: String,
    val createdAtMillis: Long,
    val distanceMeters: Double,
    val sourceWorkoutId: Long?,
    val points: List<WorkoutTrackPoint>
)

internal data class HeartRateSample(
    val timestampMillis: Long,
    val bpm: Int
)

internal data class PaceSample(
    val distanceMeters: Double,
    val secondsPerKilometer: Double,
    val timestampMillis: Long
)

internal data class ElevationSample(
    val distanceMeters: Double,
    val altitudeMeters: Double
)

internal data class HeartRateZoneSummary(
    val zone: Int,
    val label: String,
    val lowerBpm: Int,
    val upperBpm: Int,
    val durationSeconds: Long
)

internal fun haversineDistanceMeters(
    latitude1: Double,
    longitude1: Double,
    latitude2: Double,
    longitude2: Double
): Double {
    if (listOf(latitude1, longitude1, latitude2, longitude2).any { !it.isFinite() }) return 0.0
    val radians = PI / 180.0
    val lat1 = latitude1 * radians
    val lat2 = latitude2 * radians
    val deltaLat = (latitude2 - latitude1) * radians
    val deltaLon = (longitude2 - longitude1) * radians
    val a = sin(deltaLat / 2).let { it * it } +
        cos(lat1) * cos(lat2) * sin(deltaLon / 2).let { it * it }
    return 6_371_000.0 * 2.0 * atan2(sqrt(a.coerceIn(0.0, 1.0)), sqrt((1.0 - a).coerceAtLeast(0.0)))
}

internal fun reverseTrackPoints(points: List<WorkoutTrackPoint>): List<WorkoutTrackPoint> =
    points.asReversed().mapIndexed { index, point ->
        point.copy(
            distanceFromPreviousMeters = if (index == 0) 0.0 else
                haversineDistanceMeters(
                    points[points.lastIndex - index + 1].latitude,
                    points[points.lastIndex - index + 1].longitude,
                    point.latitude,
                    point.longitude
                )
        )
    }

internal fun buildPaceSeries(points: List<WorkoutTrackPoint>): List<PaceSample> {
    if (points.size < 2) return emptyList()
    val result = mutableListOf<PaceSample>()
    var cumulativeDistance = 0.0
    for (index in 1 until points.size) {
        val previous = points[index - 1]
        val current = points[index]
        val measuredDistance = current.distanceFromPreviousMeters
            .takeIf { it.isFinite() && it > 0.0 }
            ?: haversineDistanceMeters(
                previous.latitude, previous.longitude, current.latitude, current.longitude
            )
        cumulativeDistance += measuredDistance.coerceAtLeast(0.0)
        val elapsedMillis = current.timestampMillis - previous.timestampMillis
        if (measuredDistance < 5.0 || elapsedMillis <= 0L) continue
        val paceSeconds = elapsedMillis / 1_000.0 * 1_000.0 / measuredDistance
        if (paceSeconds.isFinite() && paceSeconds in 120.0..7_200.0) {
            result += PaceSample(cumulativeDistance, paceSeconds, current.timestampMillis)
        }
    }
    return result
}

internal fun buildElevationSeries(points: List<WorkoutTrackPoint>): List<ElevationSample> {
    var cumulativeDistance = 0.0
    val result = mutableListOf<ElevationSample>()
    points.forEachIndexed { index, point ->
        if (index > 0) {
            val distance = point.distanceFromPreviousMeters
                .takeIf { it.isFinite() && it > 0.0 }
                ?: haversineDistanceMeters(
                    points[index - 1].latitude, points[index - 1].longitude,
                    point.latitude, point.longitude
                )
            cumulativeDistance += distance.coerceAtLeast(0.0)
        }
        val altitude = point.altitudeMeters
        if (altitude != null && altitude.isFinite()) {
            result += ElevationSample(cumulativeDistance, altitude)
        }
    }
    return result
}

internal fun heartRateZoneIndex(bpm: Int, maxHeartRate: Int): Int? {
    if (bpm !in 30..240 || maxHeartRate !in 100..240 || bpm > maxHeartRate) return null
    val percent = bpm.toDouble() / maxHeartRate
    return when {
        percent < 0.50 -> null
        percent < 0.60 -> 1
        percent < 0.70 -> 2
        percent < 0.80 -> 3
        percent < 0.90 -> 4
        else -> 5
    }
}

internal fun heartRateZones(
    samples: List<HeartRateSample>,
    maxHeartRate: Int
): List<HeartRateZoneSummary> {
    if (maxHeartRate !in 100..240) return emptyList()
    val labels = listOf("Isınma", "Hafif", "Aerobik", "Eşik", "Maksimum")
    val lower = listOf(0.50, 0.60, 0.70, 0.80, 0.90)
    val upper = listOf(0.60, 0.70, 0.80, 0.90, 1.01)
    val seconds = LongArray(5)
    samples.sortedBy { it.timestampMillis }.zipWithNext().forEach { (sample, next) ->
        val interval = ((next.timestampMillis - sample.timestampMillis) / 1_000L)
            .coerceIn(0L, 60L)
        heartRateZoneIndex(sample.bpm, maxHeartRate)?.let { zone ->
            seconds[zone - 1] += interval
        }
    }
    return (1..5).map { zone ->
        HeartRateZoneSummary(
            zone = zone,
            label = labels[zone - 1],
            lowerBpm = (maxHeartRate * lower[zone - 1]).toInt(),
            upperBpm = min(maxHeartRate, (maxHeartRate * upper[zone - 1]).toInt()),
            durationSeconds = seconds[zone - 1]
        )
    }
}

internal fun formatPace(secondsPerKilometer: Double): String {
    if (!secondsPerKilometer.isFinite() || secondsPerKilometer <= 0.0) return "—"
    val total = secondsPerKilometer.toLong().coerceAtLeast(0L)
    return "%d:%02d dk/km".format(total / 60L, total % 60L)
}
