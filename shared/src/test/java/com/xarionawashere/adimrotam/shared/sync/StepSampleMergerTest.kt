package com.xarionawashere.adimrotam.shared.sync

import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import org.junit.Assert.assertEquals
import org.junit.Test

class StepSampleMergerTest {
    private fun sample(
        id: String, source: DeviceSource, start: Long, end: Long,
        steps: Int, onBody: Boolean? = null
    ) = StepSampleWindow(id, source, start, end, steps, onBody, updatedAtMillis = 100L)

    @Test fun watchWinsWhenConfirmedOnBody() {
        assertEquals(
            84,
            StepSampleMerger.totalForRange(
                listOf(sample("p", DeviceSource.PHONE, 0, 60_000, 120),
                    sample("w", DeviceSource.WATCH, 0, 60_000, 84, true)),
                0, 60_000
            )
        )
    }

    @Test fun watchWinsWhenOnBodyStateIsUnknownButPhoneWinsWhenWatchIsOffBody() {
        val phone = sample("p", DeviceSource.PHONE, 0, 60_000, 120)
        assertEquals(120, StepSampleMerger.totalForRange(
            listOf(phone, sample("w1", DeviceSource.WATCH, 0, 60_000, 84, false)), 0, 60_000
        ))
        // Health Services often cannot report an on-body flag. That must not demote the primary
        // watch source or make incoming watch steps appear to have no effect.
        assertEquals(90, StepSampleMerger.totalForRange(
            listOf(phone, sample("w2", DeviceSource.WATCH, 0, 60_000, 90, null)), 0, 60_000
        ))
    }

    @Test fun watchGoalSizedStepTotalIsPreservedAcrossMultipleIntervals() {
        val hour = 60_000L * 60L
        val samples = listOf(
            sample("w4", DeviceSource.WATCH, hour * 3, hour * 4, 2_500),
            sample("w2", DeviceSource.WATCH, hour, hour * 2, 2_500),
            sample("w1", DeviceSource.WATCH, 0, hour, 2_500),
            sample("w3", DeviceSource.WATCH, hour * 2, hour * 3, 2_500)
        )
        assertEquals(10_000, StepSampleMerger.totalForRange(samples, 0L, hour * 24L))
    }

    @Test fun watchRemainsUsableWhenPhoneHasNoSamples() {
        assertEquals(900, StepSampleMerger.totalForRange(
            listOf(sample("w", DeviceSource.WATCH, 0, 60_000, 900)), 0, 60_000
        ))
    }

    @Test fun partialOverlapDoesNotDoubleCountBothSources() {
        assertEquals(80, StepSampleMerger.totalForRange(
            listOf(
                sample("p", DeviceSource.PHONE, 0, 120_000, 120),
                sample("w", DeviceSource.WATCH, 60_000, 120_000, 20, true)
            ), 0, 120_000
        ))
    }

    @Test fun duplicateStableIdsAndInvalidIntervalsAreHandled() {
        val older = sample("same", DeviceSource.PHONE, 0, 60_000, 100)
        val newer = older.copy(stepCount = 110, updatedAtMillis = 200)
        val invalid = sample("bad", DeviceSource.WATCH, 10, 10, 50, true)
        assertEquals(110, StepSampleMerger.totalForRange(
            listOf(older, newer, older, invalid), 0, 60_000
        ))
        assertEquals(0, StepSampleMerger.totalForRange(listOf(older), 50_000, 50_000))
    }

    @Test fun replayedIntervalGetsSameId() {
        val first = StepSampleWindow.fromInterval(DeviceSource.WATCH, 10, 20, 5, updatedAtMillis = 1)
        val replay = StepSampleWindow.fromInterval(DeviceSource.WATCH, 10, 20, 5, updatedAtMillis = 2)
        assertEquals(first.id, replay.id)
    }
}
