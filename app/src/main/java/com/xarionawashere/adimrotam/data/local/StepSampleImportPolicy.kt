package com.xarionawashere.adimrotam.data.local

import java.time.Instant
import java.time.ZoneId

/**
 * Protects legacy phone-only daily totals while allowing safe same-day watch backfill.
 * A legacy baseline is the part of a day's stored total not explained by known interval samples.
 */
internal object StepSampleImportPolicy {
    fun shouldBackfillSameDaySampleBeforeCutoff(
        sampleStartTimeMillis: Long,
        cutoffMillis: Long,
        legacyBaselineSteps: Int,
        zone: ZoneId = ZoneId.systemDefault()
    ): Boolean {
        if (cutoffMillis <= 0L || sampleStartTimeMillis >= cutoffMillis || legacyBaselineSteps > 0) {
            return false
        }
        val sampleDay = Instant.ofEpochMilli(sampleStartTimeMillis).atZone(zone).toLocalDate()
        val cutoffDay = Instant.ofEpochMilli(cutoffMillis).atZone(zone).toLocalDate()
        return sampleDay == cutoffDay
    }
}
