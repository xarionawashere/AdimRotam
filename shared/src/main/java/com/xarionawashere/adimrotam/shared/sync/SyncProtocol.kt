package com.xarionawashere.adimrotam.shared.sync

import com.xarionawashere.adimrotam.shared.model.DeviceSource
import java.util.UUID

/** Transport-neutral message types; later stages map durable records to DataClient and commands to MessageClient. */
enum class SyncMessageType(val wireValue: String) {
    STEP_SAMPLES("step_samples"),
    WORKOUT_RECORDS("workout_records"),
    SETTINGS("settings"),
    START_WORKOUT("start_workout"),
    PAUSE_WORKOUT("pause_workout"),
    RESUME_WORKOUT("resume_workout"),
    FINISH_WORKOUT("finish_workout"),
    ACKNOWLEDGEMENT("acknowledgement");

    companion object {
        fun fromWireValue(value: String?): SyncMessageType? =
            entries.firstOrNull { it.wireValue == value }
    }
}

data class SyncEnvelope(
    val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
    val messageId: String = UUID.randomUUID().toString(),
    val type: SyncMessageType,
    val source: DeviceSource,
    val createdAtMillis: Long,
    val payloadJson: String
) {
    fun isValid(): Boolean =
        protocolVersion in 1..CURRENT_PROTOCOL_VERSION &&
            messageId.isNotBlank() && createdAtMillis > 0L && payloadJson.isNotBlank()

    companion object { const val CURRENT_PROTOCOL_VERSION = 1 }
}

/** LWW settings conflict contract: the newest updatedAtMillis wins. */
data class SharedSettings(
    val dailyGoal: Int,
    val updatedAtMillis: Long,
    val updatedBy: DeviceSource
) {
    fun isValid(): Boolean = dailyGoal in 1_000..100_000 && updatedAtMillis > 0L
}

/** Cross-device workout identity is a UUID; SQLite row IDs are device-local only. */
data class SharedWorkoutRecord(
    val id: String,
    val source: DeviceSource,
    val startedAtMillis: Long,
    val endedAtMillis: Long?,
    val durationSeconds: Long,
    val distanceMeters: Double,
    val steps: Int,
    val calories: Int,
    val status: String,
    val updatedAtMillis: Long
) {
    fun isValid(): Boolean =
        id.isNotBlank() && startedAtMillis > 0L &&
            (endedAtMillis == null || endedAtMillis >= startedAtMillis) &&
            durationSeconds >= 0L && distanceMeters.isFinite() && distanceMeters >= 0.0 &&
            steps >= 0 && calories >= 0 &&
            status in setOf("IN_PROGRESS", "COMPLETED", "CANCELLED") &&
            updatedAtMillis > 0L
}
