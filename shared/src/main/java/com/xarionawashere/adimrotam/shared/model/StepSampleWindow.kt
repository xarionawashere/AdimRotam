package com.xarionawashere.adimrotam.shared.model

import java.nio.charset.StandardCharsets
import java.util.UUID

enum class DeviceSource(val wireValue: String) {
    PHONE("phone"),
    WATCH("watch");

    companion object {
        fun fromWireValue(value: String?): DeviceSource? =
            entries.firstOrNull { it.wireValue == value }
    }
}

/**
 * A step delta observed over a time interval, never a daily aggregate.
 * watchOnBody is nullable because Wear Health Services does not expose a universal on-body
 * boolean in its passive step callback on every supported device.
 */
data class StepSampleWindow(
    val id: String,
    val deviceSource: DeviceSource,
    val startTimeMillis: Long,
    val endTimeMillis: Long,
    val stepCount: Int,
    val watchOnBody: Boolean? = null,
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    fun isValid(): Boolean =
        id.isNotBlank() && startTimeMillis >= 0L &&
            endTimeMillis > startTimeMillis && stepCount >= 0

    companion object {
        /** Deterministic ID means re-delivered identical Health Services intervals are idempotent. */
        fun fromInterval(
            deviceSource: DeviceSource,
            startTimeMillis: Long,
            endTimeMillis: Long,
            stepCount: Int,
            watchOnBody: Boolean? = null,
            updatedAtMillis: Long = System.currentTimeMillis()
        ): StepSampleWindow {
            val stablePayload = deviceSource.wireValue + ":" +
                startTimeMillis + ":" + endTimeMillis + ":" + stepCount
            val id = UUID.nameUUIDFromBytes(stablePayload.toByteArray(StandardCharsets.UTF_8)).toString()
            return StepSampleWindow(
                id, deviceSource, startTimeMillis, endTimeMillis,
                stepCount, watchOnBody, updatedAtMillis
            )
        }
    }
}
