package com.xarionawashere.adimrotam.shared.sync

import com.xarionawashere.adimrotam.shared.model.DeviceSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyGoalSnapshotTest {
    @Test
    fun newerWatchGoalWinsOverLegacyPhoneGoal() {
        val legacyPhoneGoal = DailyGoalSnapshot(10_000, 1L, DeviceSource.PHONE)
        val editedWatchGoal = DailyGoalSnapshot(6_000, 1_800_000_000_000L, DeviceSource.WATCH)
        assertTrue(editedWatchGoal.isNewerThan(legacyPhoneGoal))
    }

    @Test
    fun staleGoalDoesNotOverwriteNewerValue() {
        val current = DailyGoalSnapshot(6_000, 1_800_000_000_000L, DeviceSource.WATCH)
        val stale = DailyGoalSnapshot(10_000, 1_700_000_000_000L, DeviceSource.PHONE)
        assertFalse(stale.isNewerThan(current))
    }

    @Test
    fun equalRevisionUsesStableSourceTieBreak() {
        val phone = DailyGoalSnapshot(10_000, 1_800_000_000_000L, DeviceSource.PHONE)
        val watch = DailyGoalSnapshot(6_000, 1_800_000_000_000L, DeviceSource.WATCH)
        assertTrue(watch.isNewerThan(phone))
        assertFalse(phone.isNewerThan(watch))
    }

    @Test
    fun invalidDailyGoalsAreRejected() {
        assertFalse(DailyGoalSnapshot(0, 1L, DeviceSource.PHONE).isValid())
        assertFalse(DailyGoalSnapshot(101_000, 2L, DeviceSource.WATCH).isValid())
        assertFalse(DailyGoalSnapshot(8_000, 0L, DeviceSource.PHONE).isValid())
    }
}
