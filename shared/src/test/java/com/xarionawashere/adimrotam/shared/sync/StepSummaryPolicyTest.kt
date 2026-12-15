package com.xarionawashere.adimrotam.shared.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StepSummaryPolicyTest {
    @Test
    fun summaryMergeDoesNotAddSameDayTotals() {
        assertEquals(1_200, StepSummaryPolicy.mergedCount(1_200, 950))
        assertEquals(1_200, StepSummaryPolicy.mergedCount(950, 1_200))
        assertEquals(250, StepSummaryPolicy.mergedCount(0, 250))
        assertEquals(0, StepSummaryPolicy.mergedCount(-4, null))
    }

    @Test
    fun onlyStrictlyNewerValidSnapshotReplacesPeerState() {
        assertTrue(StepSummaryPolicy.shouldApply(101L, 100L, 500))
        assertFalse(StepSummaryPolicy.shouldApply(100L, 100L, 501))
        assertFalse(StepSummaryPolicy.shouldApply(99L, 100L, 400))
        assertFalse(StepSummaryPolicy.shouldApply(0L, 0L, 400))
        assertFalse(StepSummaryPolicy.shouldApply(101L, 100L, -1))
    }
}
