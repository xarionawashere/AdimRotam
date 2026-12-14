package com.xarionawashere.adimrotam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchStatusFreshnessTest {
    @Test
    fun nullOrMissingSnapshotIsStale() {
        assertTrue(WatchStatusFreshness.isStale(null, nowMillis = 1_000_000L))
        assertTrue(WatchStatusFreshness.isStale(0L, nowMillis = 1_000_000L))
    }

    @Test
    fun snapshotWithinFiveMinutesIsFresh() {
        val now = 10_000_000L
        assertFalse(WatchStatusFreshness.isStale(now - 5 * 60_000L, now))
        assertFalse(WatchStatusFreshness.isStale(now - 30_000L, now))
    }

    @Test
    fun snapshotOlderThanFiveMinutesIsStale() {
        val now = 10_000_000L
        assertTrue(WatchStatusFreshness.isStale(now - 5 * 60_001L, now))
    }

    @Test
    fun excessiveFutureClockSkewIsStale() {
        val now = 10_000_000L
        assertTrue(WatchStatusFreshness.isStale(now + 2 * 60_001L, now))
    }

    @Test
    fun smallFutureClockSkewIsAccepted() {
        val now = 10_000_000L
        assertFalse(WatchStatusFreshness.isStale(now + 60_000L, now))
    }
}
