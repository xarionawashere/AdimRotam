package com.xarionawashere.adimrotam

import android.content.Intent
import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.xarionawashere.adimrotam.data.local.LocalFitnessStore
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import java.nio.charset.StandardCharsets
import org.json.JSONObject

/** Applies watch DataItems to phone-local SQLite and ACKs only after the local decision is durable. */
internal class PhoneDataLayerListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        try {
            dataEvents.forEach { event ->
                if (event.type == DataEvent.TYPE_CHANGED) {
                    Log.i(TAG, "DL_RECEIVE_EVENT type=CHANGED path=${event.dataItem.uri.path} uri=${event.dataItem.uri}")
                    runCatching { handleChangedItem(event.dataItem) }
                        .onFailure { error ->
                            Log.e(TAG, "Could not apply one incoming DataItem.", error)
                            PhoneWatchStatusRepository.recordSyncError(
                                applicationContext,
                                "Senkronizasyon verisi uygulanamadı: ${error.message ?: "bilinmeyen hata"}"
                            )
                        }
                }
            }
        } catch (error: Exception) {
            Log.e(TAG, "Could not iterate Wear Data Layer updates.", error)
            PhoneWatchStatusRepository.recordSyncError(
                applicationContext,
                "Senkronizasyon verisi okunamadı: ${error.message ?: "bilinmeyen hata"}"
            )
        } finally {
            dataEvents.release()
        }
    }

    private fun handleChangedItem(item: DataItem) {
        val path = item.uri.path ?: return
        val data = DataMapItem.fromDataItem(item).dataMap
        when {
            path.startsWith(SyncPaths.STEP_SAMPLE_PREFIX) -> handleStepSample(item, data)
            path.startsWith(SyncPaths.WORKOUT_PREFIX) -> handleWorkout(item, data)
            path.startsWith(SyncPaths.DAILY_GOAL_PREFIX) -> handleDailyGoal(item, data)
        }
    }

    private fun handleStepSample(item: DataItem, data: DataMap) {
        val id = data.getString(SyncDataKeys.ID) ?: return
        val source = DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) ?: return
        if (source != DeviceSource.WATCH) return
        val syncId = data.getString(SyncDataKeys.SYNC_ID)?.takeIf { it.isNotBlank() } ?: id
        val sample = StepSampleWindow(
            id = id,
            deviceSource = source,
            startTimeMillis = data.getLong(SyncDataKeys.START_TIME),
            endTimeMillis = data.getLong(SyncDataKeys.END_TIME),
            stepCount = data.getInt(SyncDataKeys.STEP_COUNT),
            watchOnBody = if (data.getBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, false))
                data.getBoolean(SyncDataKeys.WATCH_ON_BODY, false) else null,
            updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT)
        )
        if (!sample.isValid() || sample.stepCount <= 0) {
            Log.w(TAG, "STEP_REJECT_INVALID id=$id steps=${sample.stepCount} start=${sample.startTimeMillis} end=${sample.endTimeMillis}")
            return
        }
        Log.i(TAG, "STEP_RECEIVED id=$id steps=${sample.stepCount} start=${sample.startTimeMillis} end=${sample.endTimeMillis}")

        val store = LocalFitnessStore(applicationContext)
        val result = try {
            val normalized = store.normalizeIncomingStepSample(sample)
            if (normalized == null) {
                // Intentional legacy baseline policy: valid old samples are deliberately excluded.
                Log.w(TAG, "STEP_FILTERED_BY_CUTOFF id=$id start=${sample.startTimeMillis} end=${sample.endTimeMillis}")
                Triple(false, false, true)
            } else {
                val inserted = store.addStepSample(normalized)
                val duplicate = !inserted && store.hasStepSample(normalized.id)
                Log.i(TAG, "STEP_APPLY id=${normalized.id} steps=${normalized.stepCount} inserted=$inserted duplicate=$duplicate normalizedStart=${normalized.startTimeMillis} normalizedEnd=${normalized.endTimeMillis}")
                Triple(inserted, duplicate, false)
            }
        } finally {
            store.close()
        }
        Log.i(TAG, "STEP_RESULT id=$id inserted=${result.first} duplicate=${result.second} filtered=${result.third}")
        if (result.first) {
            PhoneWatchStatusRepository.recordSyncSuccess(applicationContext)
            notifyPhoneDataChanged()
        }
        // ACK inserted, already-present and deliberately filtered records; never ACK malformed data.
        if (result.first || result.second || result.third) {
            sendAcknowledgement(item, data.getString(SyncDataKeys.ORIGIN_NODE_ID), syncId)
        }
    }

    private fun handleWorkout(item: DataItem, data: DataMap) {
        val id = data.getString(SyncDataKeys.ID) ?: return
        val source = DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) ?: return
        if (source != DeviceSource.WATCH) return
        val status = data.getString(SyncDataKeys.STATUS) ?: return
        val endedAt = data.getLong(SyncDataKeys.END_TIME).takeIf { it > 0L }
        val record = SharedWorkoutRecord(
            id = id,
            source = source,
            startedAtMillis = data.getLong(SyncDataKeys.START_TIME),
            endedAtMillis = endedAt,
            durationSeconds = data.getLong(SyncDataKeys.DURATION_SECONDS),
            distanceMeters = data.getDouble(SyncDataKeys.DISTANCE_METERS),
            steps = data.getInt(SyncDataKeys.STEP_COUNT),
            calories = data.getInt(SyncDataKeys.CALORIES),
            status = status,
            updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT),
            paused = data.getBoolean(SyncDataKeys.PAUSED, false)
        )
        if (!record.isValid()) return
        val store = LocalFitnessStore(applicationContext)
        val inserted = try { store.addSyncedWorkout(record) } finally { store.close() }
        if (inserted) {
            PhoneWatchStatusRepository.recordSyncSuccess(applicationContext)
            notifyPhoneDataChanged()
        }
        // Each live snapshot upserts the same UUID; stale revisions are safely ignored.
        val syncId = data.getString(SyncDataKeys.SYNC_ID)?.takeIf { it.isNotBlank() } ?: "workout:$id"
        if (record.status == "COMPLETED") {
            sendAcknowledgement(item, data.getString(SyncDataKeys.ORIGIN_NODE_ID), syncId)
        }
    }

    private fun handleDailyGoal(item: DataItem, data: DataMap) {
        val source = DeviceSource.fromWireValue(data.getString(SyncDataKeys.UPDATED_BY)) ?: return
        if (source != DeviceSource.WATCH) return
        val store = LocalFitnessStore(applicationContext)
        val settings: SharedSettings
        val result = try {
            val current = store.getDailyGoalSettings()
            settings = SharedSettings(
                dailyGoal = data.getInt(SyncDataKeys.DAILY_GOAL),
                updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT),
                updatedBy = source,
                autoWalkEnabled = if (data.containsKey(SyncDataKeys.AUTO_WALK_ENABLED))
                    data.getBoolean(SyncDataKeys.AUTO_WALK_ENABLED) else current.autoWalkEnabled,
                voiceCoachEnabled = if (data.containsKey(SyncDataKeys.VOICE_COACH_ENABLED))
                    data.getBoolean(SyncDataKeys.VOICE_COACH_ENABLED) else current.voiceCoachEnabled,
                profileAge = if (data.containsKey(SyncDataKeys.PROFILE_AGE))
                    data.getInt(SyncDataKeys.PROFILE_AGE) else current.profileAge
            )
            if (!settings.isValid()) return
            val changed = store.applySyncedDailyGoal(settings)
            changed to store.getDailyGoalSettings()
        } finally {
            store.close()
        }
        if (result.first) {
            PhoneWatchStatusRepository.recordSyncSuccess(applicationContext)
            notifyPhoneDataChanged()
        } else if (result.second.isValid() && result.second.isNewerThan(settings)) {
            // Phone's newer revision wins; send it back so the watch converges instead of retrying stale data.
            PhoneDataLayerSync.publishSettings(applicationContext, result.second)
        }
        val syncId = data.getString(SyncDataKeys.SYNC_ID)?.takeIf { it.isNotBlank() }
            ?: "goal:${settings.updatedAtMillis}:${settings.updatedBy.wireValue}"
        sendAcknowledgement(item, data.getString(SyncDataKeys.ORIGIN_NODE_ID), syncId)
    }

    private fun sendAcknowledgement(item: DataItem, explicitOriginNodeId: String?, syncId: String) {
        if (syncId.isBlank()) return
        val nodeId = explicitOriginNodeId?.takeIf { it.isNotBlank() }
            ?: item.uri.host?.takeIf { it.isNotBlank() && it != "local" }

        // Durable ACK first: like Garajım, this survives a lost MessageClient notification.
        // The watch removes its outbox row and then deletes this ACK DataItem.
        runCatching {
            val ackRequest = PutDataMapRequest.create(SyncPaths.ACK + "/" + android.net.Uri.encode(syncId)).apply {
                dataMap.putString(SyncDataKeys.ID, syncId)
                dataMap.putString(SyncDataKeys.SYNC_ID, syncId)
                dataMap.putBoolean("accepted", true)
                dataMap.putString("message", "Telefon veriyi yerel depolamaya uyguladı.")
                dataMap.putLong(SyncDataKeys.UPDATED_AT, System.currentTimeMillis())
                dataMap.putString(SyncDataKeys.ORIGIN_NODE_ID, nodeId.orEmpty())
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(applicationContext).putDataItem(ackRequest)
                .addOnSuccessListener { result ->
                    Log.i(TAG, "DL_ACK_ITEM_PUBLISHED syncId=$syncId uri=${result.uri}")
                }
                .addOnFailureListener { error ->
                    Log.e(TAG, "DL_ACK_ITEM_FAILED syncId=$syncId; message ACK remains as fallback.", error)
                }
        }.onFailure { Log.e(TAG, "Could not publish durable ACK for $syncId.", it) }

        // Fast path retained from the existing protocol; duplicate ACKs are idempotent.
        if (nodeId.isNullOrBlank()) {
            Log.w(TAG, "No sender node ID for fast ACK ($syncId); durable ACK was attempted.")
            return
        }
        runCatching {
            Wearable.getMessageClient(applicationContext).sendMessage(
                nodeId,
                SyncPaths.ACK,
                syncId.toByteArray(StandardCharsets.UTF_8)
            ).addOnSuccessListener {
                Log.i(TAG, "DL_ACK_MESSAGE_SENT syncId=$syncId node=$nodeId")
            }.addOnFailureListener {
                Log.w(TAG, "Fast phone ACK failed for $syncId; durable ACK remains available.", it)
            }
        }.onFailure { Log.w(TAG, "Could not queue fast phone ACK for $syncId.", it) }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        when (messageEvent.path) {
            SyncPaths.PONG -> PhoneWatchStatusRepository.recordPingReply(applicationContext, messageEvent.data)
            SyncPaths.WORKOUT_COMMAND -> handleWatchWorkoutCommand(messageEvent.data)
        }
        super.onMessageReceived(messageEvent)
    }

    private fun handleWatchWorkoutCommand(payload: ByteArray) {
        val command = runCatching { JSONObject(String(payload, StandardCharsets.UTF_8)) }.getOrNull() ?: return
        val sessionId = command.optString(SyncDataKeys.SESSION_ID).takeIf { it.isNotBlank() } ?: return
        val action = command.optString(SyncDataKeys.COMMAND)
        val store = LocalFitnessStore(applicationContext)
        val active = try { store.getActiveWorkout() } finally { store.close() }
        if (active == null || !active.wearWorkoutId.isNullOrBlank() || sessionId != "phone:${active.id}") return
        val serviceAction = when (action) {
            "PAUSE" -> if (!active.isPaused) StepTrackingService.ACTION_PAUSE_WORKOUT else null
            "RESUME" -> if (active.isPaused) StepTrackingService.ACTION_RESUME_WORKOUT else null
            "FINISH" -> StepTrackingService.ACTION_FINISH_WORKOUT
            else -> null
        } ?: return
        val intent = Intent(applicationContext, StepTrackingService::class.java).setAction(serviceAction)
        runCatching { applicationContext.startForegroundService(intent) }
            .onFailure {
                Log.w(TAG, "Could not apply watch workout command $action.", it)
                PhoneWatchStatusRepository.recordSyncError(
                    applicationContext, "Saat yürüyüş komutu uygulanamadı: ${it.message}"
                )
            }
    }

    private fun notifyPhoneDataChanged() {
        sendBroadcast(Intent(StepTrackingService.ACTION_DATA_CHANGED).setPackage(packageName))
        StepWidgetProvider.refreshAll(applicationContext)
    }

    companion object { private const val TAG = "AdimRotamSync" }
}
