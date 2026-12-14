package com.xarionawashere.adimrotam.data.local

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class StepSampleImportPolicyTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun at(day: String, hour: Int, minute: Int = 0): Long =
        LocalDate.parse(day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun backfillsEarlierSamplesFromCutoffDayWhenNoLegacyStepsExist() {
        assertTrue(
            StepSampleImportPolicy.shouldBackfillSameDaySampleBeforeCutoff(
                sampleStartTimeMillis = at("2026-12-14", 0),
                cutoffMillis = at("2026-12-14", 6, 7),
                legacyBaselineSteps = 0,
                zone = zone
            )
        )
    }

    @Test
    fun doesNotBackfillWhenLegacyPhoneStepsCouldBeDuplicated() {
        assertFalse(
            StepSampleImportPolicy.shouldBackfillSameDaySampleBeforeCutoff(
                sampleStartTimeMillis = at("2026-12-14", 0),
                cutoffMillis = at("2026-12-14", 6, 7),
                legacyBaselineSteps = 120,
                zone = zone
            )
        )
    }

    @Test
    fun doesNotBackfillSamplesFromAnEarlierDay() {
        assertFalse(
            StepSampleImportPolicy.shouldBackfillSameDaySampleBeforeCutoff(
                sampleStartTimeMillis = at("2026-12-13", 23),
                cutoffMillis = at("2026-12-14", 6, 7),
                legacyBaselineSteps = 0,
                zone = zone
            )
        )
    }

    @Test
    fun samplesStartingAfterTheCutoffDoNotNeedBackfill() {
        assertFalse(
            StepSampleImportPolicy.shouldBackfillSameDaySampleBeforeCutoff(
                sampleStartTimeMillis = at("2026-12-14", 6, 8),
                cutoffMillis = at("2026-12-14", 6, 7),
                legacyBaselineSteps = 0,
                zone = zone
            )
        )
    }
}
