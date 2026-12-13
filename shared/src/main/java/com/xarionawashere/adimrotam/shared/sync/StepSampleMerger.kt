package com.xarionawashere.adimrotam.shared.sync

import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import kotlin.math.roundToInt

/**
 * Resolves overlapping phone/watch intervals for a selected time range.
 * Confirmed on-body watch data wins. Otherwise phone data wins an overlap; a watch-only
 * interval is retained. Partial intervals are apportioned uniformly in time, an explicit
 * estimate because interval totals do not reveal the exact instant of each step.
 */
object StepSampleMerger {
    fun totalForRange(
        samples: List<StepSampleWindow>,
        rangeStartMillis: Long,
        rangeEndMillis: Long
    ): Int {
        if (rangeStartMillis < 0L || rangeEndMillis <= rangeStartMillis) return 0
        val unique = samples.asSequence()
            .filter { it.isValid() && it.endTimeMillis > rangeStartMillis && it.startTimeMillis < rangeEndMillis }
            .groupBy { it.id }
            .values
            .mapNotNull { versions -> versions.maxByOrNull { it.updatedAtMillis } }
        if (unique.isEmpty()) return 0

        val boundaries = sortedSetOf(rangeStartMillis, rangeEndMillis)
        unique.forEach { sample ->
            boundaries.add(sample.startTimeMillis.coerceIn(rangeStartMillis, rangeEndMillis))
            boundaries.add(sample.endTimeMillis.coerceIn(rangeStartMillis, rangeEndMillis))
        }
        val cuts = boundaries.toList()
        var estimate = 0.0
        for (i in 0 until cuts.lastIndex) {
            val start = cuts[i]
            val end = cuts[i + 1]
            if (end <= start) continue
            val winner = unique.asSequence()
                .filter { it.startTimeMillis < end && it.endTimeMillis > start }
                .maxWithOrNull(
                    compareBy<StepSampleWindow> { priority(it) }
                        .thenBy { -(it.endTimeMillis - it.startTimeMillis) }
                        .thenBy { it.updatedAtMillis }
                ) ?: continue
            val duration = winner.endTimeMillis - winner.startTimeMillis
            if (duration > 0L) {
                estimate += winner.stepCount.toDouble() * (end - start).toDouble() / duration.toDouble()
            }
        }
        return estimate.roundToInt().coerceAtLeast(0)
    }

    private fun priority(sample: StepSampleWindow): Int = when {
        sample.deviceSource == DeviceSource.WATCH && sample.watchOnBody == true -> 3
        sample.deviceSource == DeviceSource.PHONE -> 2
        else -> 1
    }
}
