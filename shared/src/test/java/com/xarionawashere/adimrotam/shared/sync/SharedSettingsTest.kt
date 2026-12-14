package com.xarionawashere.adimrotam.shared.sync

import com.xarionawashere.adimrotam.shared.model.DeviceSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedSettingsTest {
    @Test fun explicitWatchGoalWinsOverLegacyPhoneGoalWithoutTimestamp() {
        val legacyPhoneGoal = SharedSettings(10_000, 0L, DeviceSource.PHONE)
        val editedWatchGoal = SharedSettings(6_000, 1_800_000_000_000L, DeviceSource.WATCH)

        assertTrue(editedWatchGoal.isNewerThan(legacyPhoneGoal))
    }

    @Test fun olderGoalCannotReplaceNewerGoal() {
        val current = SharedSettings(6_000, 1_800_000_000_000L, DeviceSource.WATCH)
        val stale = SharedSettings(10_000, 1_700_000_000_000L, DeviceSource.PHONE)

        assertFalse(stale.isNewerThan(current))
    }

    @Test fun sameTimestampUsesStableSourceTieBreak() {
        val phone = SharedSettings(10_000, 1_800_000_000_000L, DeviceSource.PHONE)
        val watch = SharedSettings(6_000, 1_800_000_000_000L, DeviceSource.WATCH)

        assertTrue(watch.isNewerThan(phone))
        assertFalse(phone.isNewerThan(watch))
    }
}
