package com.xarionawashere.adimrotam.wear

import android.content.Intent
import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import java.nio.charset.StandardCharsets
import org.json.JSONObject
import androidx.core.content.ContextCompat

/** Receives phone-originated records and explicit control/ACK messages from the phone. */
internal class WearDataLayerListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        try {
            dataEvents.forEach { event ->
                if (event.type == DataEvent.TYPE_CHANGED) {
                    runCatching { handleChangedItem(event.dataItem) }
                        .onFailure { Log.e(TAG, "Could not apply one incoming DataItem.", it) }
                }
            }
        } catch (error: Exception) {
            Log.e(TAG, "Could not iterate Wear Data Layer updates.", error)
        } finally {
            dataEvents.release()
        }
    }

    private fun handleChangedItem(item: DataItem) {
        val path = item.uri.path ?: return
        val data = DataMapItem.fromDataItem(item).dataMap
        Log.i(TAG, "DL_RECEIVE_EVENT type=CHANGED path=$path")
        when {
            path.startsWith(SyncPaths.ACK + "/") -> handleDurableAck(item, data)
            path.startsWith(SyncPaths.STEP_SAMPLE_PREFIX) -> handlePhoneSample(data)
            path.startsWith(SyncPaths.WORKOUT_PREFIX) -> handlePhoneWorkout(data)
            path.startsWith(SyncPaths.WORKOUT_METRICS_PREFIX) -> handlePhoneWorkoutMetrics(data)
            path.startsWith(SyncPaths.DAILY_GOAL_PREFIX) -> handlePhoneGoal(data)
        }
    }

    /** Durable ACK mirrors Garajım: receipt survives even if the fast MessageClient ACK is missed. */
    private fun handleDurableAck(item: DataItem, data: com.google.android.gms.wearable.DataMap) {
        val syncId = data.getString(SyncDataKeys.SYNC_ID)?.takeIf { it.isNotBlank() }
            ?: data.getString(SyncDataKeys.ID)?.takeIf { it.isNotBlank() }
            ?: return
        Log.i(TAG, "DL_ACK_RECEIVED syncId=$syncId path=${item.uri.path}")
        WearDataLayerSync.acknowledgeSyncItem(applicationContext, syncId, item.uri)
    }

    private fun handlePhoneSample(data: com.google.android.gms.wearable.DataMap) {
        val source = DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) ?: return
        if (source != DeviceSource.PHONE) return
        val sample = StepSampleWindow(
            id = data.getString(SyncDataKeys.ID) ?: return,
            deviceSource = source,
            startTimeMillis = data.getLong(SyncDataKeys.START_TIME),
            endTimeMillis = data.getLong(SyncDataKeys.END_TIME),
            stepCount = data.getInt(SyncDataKeys.STEP_COUNT),
            watchOnBody = if (data.getBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, false))
                data.getBoolean(SyncDataKeys.WATCH_ON_BODY, false) else null,
            updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT)
        )
        if (!sample.isValid() || sample.stepCount <= 0) return

        val store = WearLocalStore(applicationContext)
        val inserted = try {
            store.addStepSample(sample).also {
                if (it) WearDeviceStatusReporter.publish(applicationContext, store)
            }
        } finally {
            store.close()
        }
        if (inserted) {
            recordPhoneSync()
            broadcastRefresh()
        }
    }

    private fun handlePhoneWorkout(data: com.google.android.gms.wearable.DataMap) {
        val source = DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) ?: return
        if (source != DeviceSource.PHONE) return
        val record = SharedWorkoutRecord(
            id = data.getString(SyncDataKeys.ID) ?: return,
            source = source,
            startedAtMillis = data.getLong(SyncDataKeys.START_TIME),
            endedAtMillis = data.getLong(SyncDataKeys.END_TIME).takeIf { it > 0L },
            durationSeconds = data.getLong(SyncDataKeys.DURATION_SECONDS),
            distanceMeters = data.getDouble(SyncDataKeys.DISTANCE_METERS),
            steps = data.getInt(SyncDataKeys.STEP_COUNT),
            calories = data.getInt(SyncDataKeys.CALORIES),
            status = data.getString(SyncDataKeys.STATUS) ?: return,
            updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT),
            paused = data.getBoolean(SyncDataKeys.PAUSED, false)
        )
        if (!record.isValid()) return
        val changed = WearWorkoutSessionStore(applicationContext).setRemoteWorkout(record)
        if (changed) {
            recordPhoneSync()
            broadcastRefresh()
        }
    }

    private fun handlePhoneWorkoutMetrics(data: com.google.android.gms.wearable.DataMap) {
        if (DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) != DeviceSource.PHONE) return
        val sessionId = data.getString(SyncDataKeys.SESSION_ID)?.takeIf { it.isNotBlank() } ?: return
        val changed = WearWorkoutSessionStore(applicationContext).updatePhoneMetrics(
            sessionId = sessionId,
            steps = data.getInt(SyncDataKeys.STEP_COUNT),
            distanceMeters = data.getDouble(SyncDataKeys.DISTANCE_METERS),
            updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT)
        )
        if (changed) {
            val fitness = WearLocalStore(applicationContext)
            try { WearDeviceStatusReporter.publish(applicationContext, fitness) } finally { fitness.close() }
            recordPhoneSync()
            broadcastRefresh()
        }
    }

    private fun handlePhoneGoal(data: com.google.android.gms.wearable.DataMap) {
        val source = DeviceSource.fromWireValue(data.getString(SyncDataKeys.UPDATED_BY)) ?: return
        if (source != DeviceSource.PHONE) return

        val store = WearLocalStore(applicationContext)
        val local = store.getSharedSettings()
        val settings = SharedSettings(
            dailyGoal = data.getInt(SyncDataKeys.DAILY_GOAL),
            updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT),
            updatedBy = source,
            autoWalkEnabled = if (data.containsKey(SyncDataKeys.AUTO_WALK_ENABLED))
                data.getBoolean(SyncDataKeys.AUTO_WALK_ENABLED) else local.autoWalkEnabled,
            voiceCoachEnabled = if (data.containsKey(SyncDataKeys.VOICE_COACH_ENABLED))
                data.getBoolean(SyncDataKeys.VOICE_COACH_ENABLED) else local.voiceCoachEnabled,
            profileAge = if (data.containsKey(SyncDataKeys.PROFILE_AGE))
                data.getInt(SyncDataKeys.PROFILE_AGE) else local.profileAge
        )
        val (changed, current) = try {
            store.applySharedSettings(settings) to store.getSharedSettings()
        } finally {
            store.close()
        }

        if (changed) {
            recordPhoneSync()
            broadcastRefresh()
            runCatching {
                val refreshed = WearLocalStore(applicationContext)
                try { WearDeviceStatusReporter.publish(applicationContext, refreshed) }
                finally { refreshed.close() }
            }.onFailure { Log.w(TAG, "Could not publish updated watch status.", it) }
        } else if (current.isValid() && current.updatedBy == DeviceSource.WATCH &&
            current.isNewerThan(settings)
        ) {
            // The watch owns a newer offline edit; return it so both devices converge by revision.
            WearDataLayerSync.publishSettings(applicationContext, current)
        }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        when (messageEvent.path) {
            SyncPaths.PONG -> {
                applicationContext.getSharedPreferences("adimrotam_watch_status_local", MODE_PRIVATE).edit()
                    .putLong("last_remote_sync", System.currentTimeMillis())
                    .apply()
                broadcastRefresh()
                Log.i(TAG, "DL_PONG_RECEIVED node=${messageEvent.sourceNodeId}")
            }
            SyncPaths.ACK -> {
                val syncId = String(messageEvent.data ?: byteArrayOf(), StandardCharsets.UTF_8).trim()
                if (syncId.isNotEmpty()) WearDataLayerSync.acknowledgeSyncItem(applicationContext, syncId)
            }
            SyncPaths.WORKOUT_COMMAND -> handlePhoneWorkoutCommand(messageEvent.data)
            SyncPaths.PING -> {
                // The phone asks for durable replay, not just a connectivity response.
                WearDataLayerSync.publishLocalState(applicationContext, force = true)
                runCatching {
                    val store = WearLocalStore(applicationContext)
                    try { WearDeviceStatusReporter.publish(applicationContext, store) }
                    finally { store.close() }
                }.onFailure { Log.w(TAG, "Could not refresh watch status snapshot.", it) }

                runCatching {
                    Wearable.getMessageClient(applicationContext).sendMessage(
                        messageEvent.sourceNodeId,
                        SyncPaths.PONG,
                        messageEvent.data ?: byteArrayOf()
                    ).addOnFailureListener { Log.w(TAG, "Could not send PONG to phone.", it) }
                }.onFailure { Log.w(TAG, "Could not dispatch PONG.", it) }
            }
        }
        super.onMessageReceived(messageEvent)
    }

    private fun handlePhoneWorkoutCommand(payload: ByteArray) {
        val command = runCatching { JSONObject(String(payload, StandardCharsets.UTF_8)) }.getOrNull() ?: return
        val sessionId = command.optString(SyncDataKeys.SESSION_ID).takeIf { it.isNotBlank() } ?: return
        val commandName = command.optString(SyncDataKeys.COMMAND)
        val store = WearWorkoutSessionStore(applicationContext)
        val state = store.read()
        if (!state.active || store.currentSessionId() != sessionId) return
        val action = when (commandName) {
            "PAUSE" -> if (!state.paused) WearWorkoutTrackingService.ACTION_PAUSE else null
            "RESUME" -> if (state.paused) WearWorkoutTrackingService.ACTION_RESUME else null
            "FINISH" -> WearWorkoutTrackingService.ACTION_FINISH
            else -> null
        } ?: return
        val serviceIntent = Intent(applicationContext, WearWorkoutTrackingService::class.java).setAction(action)
        runCatching {
            ContextCompat.startForegroundService(applicationContext, serviceIntent)
        }.onFailure { Log.w(TAG, "Could not apply phone workout command $commandName.", it) }
    }

    private fun recordPhoneSync() {
        applicationContext.getSharedPreferences("adimrotam_watch_status_local", MODE_PRIVATE).edit()
            .putLong("last_remote_sync", System.currentTimeMillis())
            .apply()
    }

    private fun broadcastRefresh() {
        sendBroadcast(Intent(WearLocalStore.ACTION_STEPS_UPDATED).setPackage(packageName))
    }

    companion object { private const val TAG = "AdimRotamSync" }
}
