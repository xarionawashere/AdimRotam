package com.xarionawashere.adimrotam.shared.sync

import com.xarionawashere.adimrotam.shared.model.DeviceSource
import java.util.UUID

/** Stable Wear Data Layer paths and keys shared by the phone and watch modules. */
/** Small shared contract. Each state path stores only the latest snapshot. */
object SyncPaths {
    const val WALK_STATE = "/adimrotam/walk_state"
    const val DAILY_GOAL = "/adimrotam/daily_goal"
    const val STEP_SUMMARY_PREFIX = "/adimrotam/step_summary/"
    const val STEP_SUMMARY_PHONE = "/adimrotam/step_summary/phone"
    const val STEP_SUMMARY_WATCH = "/adimrotam/step_summary/watch"
    const val COMMAND = "/adimrotam/cmd"
    const val COMMAND_PREFIX = "/adimrotam/cmd/"
    const val ACK = "/adimrotam/ack"
    const val LINK_PHONE = "/adimrotam/link/phone"
    const val LINK_WATCH = "/adimrotam/link/watch"
    const val PING = "/adimrotam/link/ping"
    const val PONG = "/adimrotam/link/pong"

    // The status screen consumes the watch's link snapshot.
    const val WATCH_STATUS = "/adimrotam/watch_status"
}

/** Stable DataMap field names shared by the phone and Wear OS modules. */
object SyncDataKeys {
    const val TS = "ts"
    const val REVISION = "revision"
    const val DAY_KEY = "day_key"
    const val STEPS_TODAY = "steps_today"
    const val OWNER_SOURCE = "owner_source"
    const val CONNECTED = "connected"
    const val ID = "id"
    const val SOURCE = "source"
    const val START_TIME = "start_time"
    const val END_TIME = "end_time"
    const val STEP_COUNT = "step_count"
    const val DURATION_SECONDS = "duration_seconds"
    const val DISTANCE_METERS = "distance_meters"
    const val CALORIES = "calories"
    const val STATUS = "status"
    const val UPDATED_AT = "updated_at"
    const val WATCH_ON_BODY = "watch_on_body"
    const val WATCH_ON_BODY_KNOWN = "watch_on_body_known"
    const val DAILY_GOAL = "daily_goal"
    const val UPDATED_BY = "updated_by"
    const val AUTO_WALK_ENABLED = "auto_walk_enabled"
    const val VOICE_COACH_ENABLED = "voice_coach_enabled"
    const val PROFILE_AGE = "profile_age"
    const val PAUSED = "paused"
    const val SESSION_ID = "session_id"
    const val COMMAND = "command"
    const val COMMAND_ID = "command_id"
    const val SYNC_ID = "sync_id"
    const val ORIGIN_NODE_ID = "origin_node_id"
    const val TRANSFER_REVISION = "transfer_revision"
    const val WATCH_STATUS_PUBLISHED_AT = "watch_status_published_at"
    const val WATCH_BATTERY_PERCENT = "watch_battery_percent"
    const val WATCH_IS_CHARGING = "watch_is_charging"
    const val WATCH_CHARGING_KNOWN = "watch_charging_known"
    const val WATCH_MODEL = "watch_model"
    const val WATCH_APP_VERSION = "watch_app_version"
    const val WATCH_RAW_STEPS_TODAY = "watch_raw_steps_today"
    const val WATCH_MERGED_STEPS_TODAY = "watch_merged_steps_today"
    const val WATCH_DAILY_GOAL = "watch_daily_goal"
    const val WATCH_LAST_SAMPLE_AT = "watch_last_sample_at"
    const val WATCH_HEALTH_STATUS = "watch_health_status"
}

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
    val updatedBy: DeviceSource,
    val autoWalkEnabled: Boolean = false,
    val voiceCoachEnabled: Boolean = false,
    val profileAge: Int = 0
) {
    fun isValid(): Boolean =
        dailyGoal in 1_000..100_000 && profileAge in 0..110 && updatedAtMillis > 0L

    /** Deterministic last-writer-wins comparison; timestamp 0 represents legacy data with no edit time. */
    fun isNewerThan(current: SharedSettings): Boolean =
        updatedAtMillis > current.updatedAtMillis ||
            (updatedAtMillis == current.updatedAtMillis && updatedBy.wireValue > current.updatedBy.wireValue)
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
    val updatedAtMillis: Long,
    val paused: Boolean = false
) {
    fun isValid(): Boolean =
        id.isNotBlank() && startedAtMillis > 0L &&
            (endedAtMillis == null && status == "IN_PROGRESS" ||
                endedAtMillis != null && endedAtMillis >= startedAtMillis) &&
            durationSeconds >= 0L && distanceMeters.isFinite() && distanceMeters >= 0.0 &&
            steps >= 0 && calories >= 0 &&
            status in setOf("IN_PROGRESS", "COMPLETED", "CANCELLED") &&
            (status == "IN_PROGRESS" || !paused) &&
            updatedAtMillis > 0L
}
