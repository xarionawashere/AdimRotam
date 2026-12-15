package com.xarionawashere.adimrotam.wear

import org.junit.Assert.assertEquals
import org.junit.Test

class WearSyncDeliveryPolicyTest {
    @Test
    fun neverAttemptedItemIsImmediatelyEligible() {
        assertEquals(0L, WearSyncDeliveryPolicy.remainingDelayMillis(0, 0L, 100_000L))
    }

    @Test
    fun retryDelayIsBoundedAndIncreases() {
        assertEquals(5_000L, WearSyncDeliveryPolicy.retryDelayMillis(1))
        assertEquals(15_000L, WearSyncDeliveryPolicy.retryDelayMillis(2))
        assertEquals(300_000L, WearSyncDeliveryPolicy.retryDelayMillis(99))
    }

    @Test
    fun elapsedTimeReducesRemainingDelay() {
        assertEquals(3_000L, WearSyncDeliveryPolicy.remainingDelayMillis(1, 10_000L, 12_000L))
        assertEquals(0L, WearSyncDeliveryPolicy.remainingDelayMillis(1, 10_000L, 20_000L))
    }
}
