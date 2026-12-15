package com.xarionawashere.adimrotam.shared.model

/**
 * Device-local preferences. This value is never a Data Layer payload; only DailyGoalSnapshot
 * crosses the phone/Wear boundary.
 */
data class LocalSettings(
    val dailyGoal: Int,
    val updatedAtMillis: Long,
    val updatedBy: DeviceSource,
    val autoWalkEnabled: Boolean = false,
    val voiceCoachEnabled: Boolean = false,
    val profileAge: Int = 0
)
