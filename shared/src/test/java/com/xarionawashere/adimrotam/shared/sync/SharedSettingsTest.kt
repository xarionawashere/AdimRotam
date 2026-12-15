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

    @Test fun sharedPreferencesTravelAsOneRevision() {
        val phone = SharedSettings(
            dailyGoal = 9_000,
            updatedAtMillis = 1_800_000_000_001L,
            updatedBy = DeviceSource.PHONE,
            autoWalkEnabled = true,
            voiceCoachEnabled = false,
            profileAge = 34
        )
        val watch = SharedSettings(
            dailyGoal = 8_000,
            updatedAtMillis = 1_800_000_000_000L,
            updatedBy = DeviceSource.WATCH,
            autoWalkEnabled = false,
            voiceCoachEnabled = true,
            profileAge = 28
        )

        assertTrue(phone.isValid())
        assertTrue(phone.isNewerThan(watch))
        assertTrue(phone.autoWalkEnabled)
        assertFalse(phone.voiceCoachEnabled)
        assertTrue(phone.profileAge == 34)
    }

    @Test fun invalidProfileAgeIsRejected() {
        val invalid = SharedSettings(
            dailyGoal = 8_000,
            updatedAtMillis = 1_800_000_000_000L,
            updatedBy = DeviceSource.WATCH,
            profileAge = 111
        )
        assertFalse(invalid.isValid())
    }
}
