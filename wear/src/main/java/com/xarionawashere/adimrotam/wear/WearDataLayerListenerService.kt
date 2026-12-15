package com.xarionawashere.adimrotam.wear

import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.google.android.gms.wearable.Wearable
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.DailyGoalSnapshot
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/** Receives the phone's latest snapshots and idempotent command/ACK messages. */
internal class WearDataLayerListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        try {
            dataEvents.forEach { event ->
                if (event.type == DataEvent.TYPE_CHANGED) handleChangedItem(event.dataItem)
            }
        } catch (error: Exception) {
            Log.e(TAG, "Data Layer event processing failed.", error)
        } finally {
            dataEvents.release()
        }
    }

    private fun handleChangedItem(item: DataItem) {
        val path = item.uri.path ?: return
        val data = DataMapItem.fromDataItem(item).dataMap
        when {
            path.startsWith(SyncPaths.STEP_SAMPLE_ACK_PREFIX) -> {
                if (DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) == DeviceSource.PHONE) {
                    val id = data.getString(SyncDataKeys.ID).orEmpty()
                    if (id.isNotBlank()) {
                        WearDataLayerSync.handleStepSampleAck(
                            applicationContext, id, data.getBoolean("accepted", false),
                            data.getString("message").orEmpty(), item.uri
                        )
                    }
                }
            }
            path.startsWith(SyncPaths.STEP_SAMPLE_PREFIX) -> handlePhoneStepSample(data)
            path.startsWith(SyncPaths.ACK + "/") -> {
                val id = data.getString(SyncDataKeys.COMMAND_ID)
                    ?: data.getString(SyncDataKeys.ID).orEmpty()
                if (id.isNotBlank()) {
                    WearDataLayerSync.handleCommandAck(
                        applicationContext, id, data.getBoolean("accepted", true),
                        data.getString("message").orEmpty(), item.uri
                    )
                    recordPhoneSync()
                }
            }
            path == SyncPaths.DAILY_GOAL -> handlePhoneGoal(data)
            path == SyncPaths.STEP_SUMMARY_PHONE -> handlePhoneStepSummary(data)
            path == SyncPaths.WALK_STATE -> handlePhoneWalkState(data)
            path == SyncPaths.COMMAND || path.startsWith(SyncPaths.COMMAND_PREFIX) -> {
                handlePhoneCommand(data)
                // The processed result is cached before the durable command record is consumed.
                if (path.startsWith(SyncPaths.COMMAND_PREFIX)) {
                    Wearable.getDataClient(applicationContext).deleteDataItems(item.uri)
                        .addOnFailureListener { Log.w(TAG, "Could not consume command DataItem.", it) }
                }
            }
            path == SyncPaths.LINK_PHONE -> {
                if (DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) == DeviceSource.PHONE) {
                    recordPhoneSync()
                }
            }
        }
    }

    private fun handlePhoneGoal(data: DataMap) {
        if (DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) != DeviceSource.PHONE
        ) return
        val store = WearLocalStore(applicationContext)
        try {
            val local = store.getDailyGoalSnapshot()
            val incoming = DailyGoalSnapshot(
                dailyGoal = data.getInt(SyncDataKeys.DAILY_GOAL),
                updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT, data.getLong(SyncDataKeys.REVISION, 0L)),
                updatedBy = DeviceSource.PHONE
            )
            if (!incoming.isValid()) return
            if (store.applyDailyGoalSnapshot(incoming)) {
                Log.i(TAG, "GOAL_APPLIED source=phone goal=${incoming.dailyGoal} revision=${incoming.updatedAtMillis}")
                recordPhoneSync()
                broadcastRefresh()
                WearDeviceStatusReporter.publish(applicationContext, store)
            } else if (local.isNewerThan(incoming)) {
                WearDataLayerSync.publishDailyGoal(applicationContext, local)
            }
        } finally { store.close() }
    }

    private fun handlePhoneStepSample(data: DataMap) {
        if (DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) != DeviceSource.PHONE) return
        val id = data.getString(SyncDataKeys.ID).orEmpty()
        if (id.isBlank()) return
        val sample = runCatching {
            val known = data.getBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, false)
            StepSampleWindow(
                id = id,
                deviceSource = DeviceSource.PHONE,
                startTimeMillis = data.getLong(SyncDataKeys.START_TIME, -1L),
                endTimeMillis = data.getLong(SyncDataKeys.END_TIME, -1L),
                stepCount = data.getInt(SyncDataKeys.STEP_COUNT, -1),
                watchOnBody = if (known) data.getBoolean(SyncDataKeys.WATCH_ON_BODY) else null,
                updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT, data.getLong(SyncDataKeys.TS, System.currentTimeMillis()))
            )
        }.getOrNull()
        if (sample == null || !sample.isValid() || sample.stepCount <= 0 ||
            sample.endTimeMillis - sample.startTimeMillis > 24L * 60L * 60L * 1000L
        ) {
            WearDataLayerSync.sendStepSampleAck(applicationContext, id, false, "Adım aralığı geçersiz.")
            return
        }
        val store = WearLocalStore(applicationContext)
        try {
            val inserted = store.addStepSample(sample)
            val accepted = inserted || store.hasStepSample(sample.id)
            if (!accepted) {
                WearDataLayerSync.sendStepSampleAck(applicationContext, id, false, "Adım aralığı yerel kayda eklenemedi.")
                return
            }
            if (inserted) {
                Log.i(TAG, "PHONE_STEP_SAMPLE_APPLIED id=" + sample.id + " steps=" + sample.stepCount)
                broadcastRefresh()
            } else {
                Log.i(TAG, "PHONE_STEP_SAMPLE_DUPLICATE id=" + sample.id)
            }
            recordPhoneSync()
            WearDeviceStatusReporter.publish(applicationContext, store)
            WearDataLayerSync.sendStepSampleAck(applicationContext, id, true, "Adım aralığı kalıcı kayda alındı.")
        } finally {
            store.close()
        }
    }

    private fun handlePhoneStepSummary(data: DataMap) {
        if (DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) != DeviceSource.PHONE) return
        val day = data.getString(SyncDataKeys.DAY_KEY)?.takeIf { it.isNotBlank() } ?: return
        val steps = data.getInt(SyncDataKeys.STEPS_TODAY, data.getInt(SyncDataKeys.STEP_COUNT, -1))
        val rev = data.getLong(SyncDataKeys.REVISION, data.getLong(SyncDataKeys.TS, 0L))
        if (steps < 0 || rev <= 0L) return
        val store = WearLocalStore(applicationContext)
        try {
            if (store.applyPhoneStepSummary(day, steps, rev)) {
                Log.i(TAG, "PHONE_STEP_SUMMARY_APPLIED day=$day steps=$steps revision=$rev")
                recordPhoneSync()
                broadcastRefresh()
                WearDeviceStatusReporter.publish(applicationContext, store)
            }
        } finally { store.close() }
    }

    private fun handlePhoneWalkState(data: DataMap) {
        val source = DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) ?: return
        if (source != DeviceSource.PHONE) return
        val sessionId = data.getString(SyncDataKeys.SESSION_ID)?.takeIf { it.isNotBlank() }
            ?: data.getString(SyncDataKeys.ID)?.takeIf { it.isNotBlank() } ?: return
        val owner = DeviceSource.fromWireValue(data.getString(SyncDataKeys.OWNER_SOURCE)) ?: source
        val revision = data.getLong(SyncDataKeys.REVISION, data.getLong(SyncDataKeys.UPDATED_AT, 0L))
        val applied = if (owner == DeviceSource.WATCH) {
            WearWorkoutSessionStore(applicationContext).updatePhoneMetrics(
                sessionId,
                data.getInt(SyncDataKeys.STEP_COUNT, 0),
                data.getDouble(SyncDataKeys.DISTANCE_METERS, 0.0),
                revision
            )
        } else {
            val record = SharedWorkoutRecord(
                id = sessionId,
                source = DeviceSource.PHONE,
                startedAtMillis = data.getLong(SyncDataKeys.START_TIME, 0L),
                endedAtMillis = data.getLong(SyncDataKeys.END_TIME, 0L).takeIf { it > 0L },
                durationSeconds = data.getLong(SyncDataKeys.DURATION_SECONDS, 0L),
                distanceMeters = data.getDouble(SyncDataKeys.DISTANCE_METERS, 0.0),
                steps = data.getInt(SyncDataKeys.STEP_COUNT, 0),
                calories = data.getInt(SyncDataKeys.CALORIES, 0),
                status = data.getString(SyncDataKeys.STATUS) ?: "IN_PROGRESS",
                updatedAtMillis = revision,
                paused = data.getBoolean(SyncDataKeys.PAUSED, false)
            )
            if (!record.isValid()) return
            WearWorkoutSessionStore(applicationContext).setRemoteWorkout(record)
        }
        if (applied) {
            Log.i(TAG, "PHONE_WALK_STATE_APPLIED session=$sessionId owner=${owner.wireValue} revision=$revision")
            recordPhoneSync()
            broadcastRefresh()
        }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        val raw = messageEvent.data?.let { String(it, StandardCharsets.UTF_8) }.orEmpty()
        when (messageEvent.path) {
            SyncPaths.PING -> WearDataLayerSync.sendPong(applicationContext, messageEvent.data, messageEvent.sourceNodeId)
            SyncPaths.PONG -> {
                recordPhoneSync()
                val local = WearLocalStore(applicationContext)
                try { WearDeviceStatusReporter.publish(applicationContext, local) } finally { local.close() }
            }
            SyncPaths.ACK -> {
                runCatching { JSONObject(raw) }.getOrNull()?.let { ack ->
                    val id = ack.optString(SyncDataKeys.COMMAND_ID, ack.optString(SyncDataKeys.ID))
                    if (id.isNotBlank()) {
                        WearDataLayerSync.handleCommandAck(
                            applicationContext, id, ack.optBoolean("accepted", true), ack.optString("message")
                        )
                        recordPhoneSync()
                    }
                }
            }
            SyncPaths.COMMAND -> runCatching { JSONObject(raw) }.onSuccess(::handlePhoneCommand)
                .onFailure { Log.w(TAG, "Phone command JSON was invalid.", it) }
        }
        super.onMessageReceived(messageEvent)
    }

    private fun handlePhoneCommand(data: DataMap) {
        val payload = JSONObject()
            .put(SyncDataKeys.ID, data.getString(SyncDataKeys.ID).orEmpty())
            .put(SyncDataKeys.COMMAND_ID, data.getString(SyncDataKeys.COMMAND_ID).orEmpty())
            .put(SyncDataKeys.SESSION_ID, data.getString(SyncDataKeys.SESSION_ID).orEmpty())
            .put(SyncDataKeys.COMMAND, data.getString(SyncDataKeys.COMMAND).orEmpty())
            .put(SyncDataKeys.SOURCE, data.getString(SyncDataKeys.SOURCE).orEmpty())
        handlePhoneCommand(payload)
    }

    private fun handlePhoneCommand(command: JSONObject) {
        if (DeviceSource.fromWireValue(command.optString(SyncDataKeys.SOURCE)) != DeviceSource.PHONE) return
        val id = command.optString(SyncDataKeys.COMMAND_ID, command.optString(SyncDataKeys.ID))
        val sessionId = command.optString(SyncDataKeys.SESSION_ID)
        val action = command.optString(SyncDataKeys.COMMAND)
        val result = WearDataLayerSync.dispatchPhoneCommand(applicationContext, id, sessionId, action)
        WearDataLayerSync.sendCommandAck(applicationContext, id, result.first, result.second)
        recordPhoneSync()
    }

    private fun recordPhoneSync() {
        val now = System.currentTimeMillis()
        getSharedPreferences("adimrotam_sync_status", MODE_PRIVATE).edit()
            .putLong("last_phone_sync", now).apply()
        getSharedPreferences("adimrotam_watch_status_local", MODE_PRIVATE).edit()
            .putLong("last_remote_sync", now).apply()
    }

    private fun broadcastRefresh() {
        sendBroadcast(Intent(WearLocalStore.ACTION_STEPS_UPDATED).setPackage(packageName))
    }

    companion object { private const val TAG = "AdimRotamSync" }
}
