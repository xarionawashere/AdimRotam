package com.xarionawashere.adimrotam

import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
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
import com.xarionawashere.adimrotam.shared.sync.DailyGoalSnapshot
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/** Phone-side receiver for watch snapshots, status heartbeats, commands and ACKs. */
internal class PhoneDataLayerListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        try {
            dataEvents.forEach { event ->
                if (event.type == DataEvent.TYPE_CHANGED) handleChangedItem(event.dataItem)
            }
        } catch (error: Exception) {
            Log.e(TAG, "Data Layer event processing failed.", error)
        } finally { dataEvents.release() }
    }

    private fun handleChangedItem(item: DataItem) {
        val path = item.uri.path ?: return
        val data = DataMapItem.fromDataItem(item).dataMap
        when {
            path.startsWith(SyncPaths.STEP_SAMPLE_ACK_PREFIX) -> {
                if (DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) == DeviceSource.WATCH) {
                    val id = data.getString(SyncDataKeys.ID).orEmpty()
                    if (id.isNotBlank()) PhoneDataLayerSync.handleStepSampleAck(
                        applicationContext, id, data.getBoolean("accepted", false),
                        data.getString("message").orEmpty(), item.uri
                    )
                }
            }
            path.startsWith(SyncPaths.STEP_SAMPLE_PREFIX) -> handleWatchStepSample(data)
            path.startsWith(SyncPaths.ACK + "/") -> {
                val id = data.getString(SyncDataKeys.COMMAND_ID)
                    ?: data.getString(SyncDataKeys.ID).orEmpty()
                if (id.isNotBlank()) PhoneDataLayerSync.handleCommandAck(
                    applicationContext, id, data.getBoolean("accepted", true),
                    data.getString("message").orEmpty(), item.uri
                )
            }
            path == SyncPaths.STEP_SUMMARY_WATCH -> handleWatchStepSummary(data)
            path == SyncPaths.WALK_STATE -> handleWatchWalkState(data)
            path == SyncPaths.DAILY_GOAL -> handleWatchGoal(data)
            path == SyncPaths.COMMAND || path.startsWith(SyncPaths.COMMAND_PREFIX) -> {
                handleWatchCommand(data)
                // Durable command DataItems are consumed after the result is cached and ACK dispatch begins.
                if (path.startsWith(SyncPaths.COMMAND_PREFIX)) {
                    Wearable.getDataClient(applicationContext).deleteDataItems(item.uri)
                        .addOnFailureListener { Log.w(TAG, "Could not consume command DataItem.", it) }
                }
            }
            path == SyncPaths.LINK_WATCH -> {
                if (DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) == DeviceSource.WATCH) {
                    PhoneWatchStatusRepository.recordSyncSuccess(applicationContext)
                }
            }
        }
    }

    private fun handleWatchStepSample(data: DataMap) {
        if (DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) != DeviceSource.WATCH) return
        val id = data.getString(SyncDataKeys.ID).orEmpty()
        if (id.isBlank()) return
        val sample = runCatching {
            val known = data.getBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, false)
            StepSampleWindow(
                id = id,
                deviceSource = DeviceSource.WATCH,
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
            PhoneDataLayerSync.sendStepSampleAck(applicationContext, id, false, "Adım aralığı geçersiz.")
            return
        }
        val store = LocalFitnessStore(applicationContext)
        try {
            val inserted = store.addStepSample(sample)
            val accepted = inserted || store.hasStepSample(sample.id)
            if (!accepted) {
                PhoneDataLayerSync.sendStepSampleAck(applicationContext, id, false, "Adım aralığı yerel kayda eklenemedi.")
                return
            }
            if (inserted) {
                Log.i(TAG, "WATCH_STEP_SAMPLE_APPLIED id=" + sample.id + " steps=" + sample.stepCount)
                notifyPhoneDataChanged()
            } else {
                Log.i(TAG, "WATCH_STEP_SAMPLE_DUPLICATE id=" + sample.id)
            }
            PhoneWatchStatusRepository.recordSyncSuccess(applicationContext)
            PhoneDataLayerSync.sendStepSampleAck(applicationContext, id, true, "Adım aralığı kalıcı kayda alındı.")
        } finally {
            store.close()
        }
    }

    private fun handleWatchStepSummary(data: DataMap) {
        if (DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) != DeviceSource.WATCH) return
        val day = data.getString(SyncDataKeys.DAY_KEY)?.takeIf { it.isNotBlank() } ?: return
        val steps = data.getInt(SyncDataKeys.STEPS_TODAY, data.getInt(SyncDataKeys.STEP_COUNT, -1))
        val revision = data.getLong(SyncDataKeys.REVISION, data.getLong(SyncDataKeys.TS, 0L))
        if (steps < 0 || revision <= 0L) return
        val store = LocalFitnessStore(applicationContext)
        try {
            val accepted = store.applyRemoteWatchStepSummary(day, steps, revision)
            if (accepted) {
                Log.i(TAG, "WATCH_STEP_SUMMARY_APPLIED day=$day steps=$steps revision=$revision")
                PhoneWatchStatusRepository.recordSyncSuccess(applicationContext)
                notifyPhoneDataChanged()
            }
        } finally { store.close() }
    }

    private fun handleWatchGoal(data: DataMap) {
        if (DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) != DeviceSource.WATCH
        ) return
        val store = LocalFitnessStore(applicationContext)
        try {
            val local = store.getDailyGoalSnapshot()
            val incoming = DailyGoalSnapshot(
                dailyGoal = data.getInt(SyncDataKeys.DAILY_GOAL),
                updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT, data.getLong(SyncDataKeys.REVISION, 0L)),
                updatedBy = DeviceSource.WATCH
            )
            if (!incoming.isValid()) return
            if (store.applySyncedDailyGoal(incoming)) {
                Log.i(TAG, "GOAL_APPLIED source=watch goal=${incoming.dailyGoal} revision=${incoming.updatedAtMillis}")
                PhoneWatchStatusRepository.recordSyncSuccess(applicationContext)
                notifyPhoneDataChanged()
            } else if (local.isNewerThan(incoming)) {
                PhoneDataLayerSync.publishDailyGoal(applicationContext, local)
            }
        } finally { store.close() }
    }

    private fun handleWatchWalkState(data: DataMap) {
        if (DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) != DeviceSource.WATCH) return
        val sessionId = data.getString(SyncDataKeys.SESSION_ID)?.takeIf { it.isNotBlank() }
            ?: data.getString(SyncDataKeys.ID)?.takeIf { it.isNotBlank() } ?: return
        val record = SharedWorkoutRecord(
            id = sessionId,
            source = DeviceSource.WATCH,
            startedAtMillis = data.getLong(SyncDataKeys.START_TIME, 0L),
            endedAtMillis = data.getLong(SyncDataKeys.END_TIME, 0L).takeIf { it > 0L },
            durationSeconds = data.getLong(SyncDataKeys.DURATION_SECONDS, 0L),
            distanceMeters = data.getDouble(SyncDataKeys.DISTANCE_METERS, 0.0),
            steps = data.getInt(SyncDataKeys.STEP_COUNT, 0),
            calories = data.getInt(SyncDataKeys.CALORIES, 0),
            status = data.getString(SyncDataKeys.STATUS) ?: "IN_PROGRESS",
            updatedAtMillis = data.getLong(SyncDataKeys.REVISION, data.getLong(SyncDataKeys.UPDATED_AT, 0L)),
            paused = data.getBoolean(SyncDataKeys.PAUSED, false)
        )
        if (!record.isValid()) {
            Log.w(TAG, "Ignored invalid watch walk state for $sessionId.")
            return
        }
        val store = LocalFitnessStore(applicationContext)
        try {
            if (store.addSyncedWorkout(record)) {
                Log.i(TAG, "WATCH_WALK_STATE_APPLIED session=$sessionId status=${record.status} steps=${record.steps}")
                PhoneWatchStatusRepository.recordSyncSuccess(applicationContext)
                notifyPhoneDataChanged()
            }
        } finally { store.close() }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        val raw = String(messageEvent.data ?: ByteArray(0), StandardCharsets.UTF_8)
        when (messageEvent.path) {
            SyncPaths.PONG -> PhoneWatchStatusRepository.recordPingReply(applicationContext, messageEvent.data)
            SyncPaths.PING -> replyPong(messageEvent.data, messageEvent.sourceNodeId)
            SyncPaths.ACK -> runCatching { JSONObject(raw) }.getOrNull()?.let { ack ->
                val id = ack.optString(SyncDataKeys.COMMAND_ID, ack.optString(SyncDataKeys.ID))
                if (id.isNotBlank()) PhoneDataLayerSync.handleCommandAck(
                    applicationContext, id, ack.optBoolean("accepted", true), ack.optString("message")
                )
            }
            SyncPaths.COMMAND -> runCatching { JSONObject(raw) }.onSuccess(::handleWatchCommand)
                .onFailure { Log.w(TAG, "Watch command JSON was invalid.", it) }
        }
        super.onMessageReceived(messageEvent)
    }

    private fun replyPong(payload: ByteArray, nodeId: String?) {
        runCatching { JSONObject(String(payload, StandardCharsets.UTF_8)) }.getOrElse { JSONObject() }.let { json ->
            val now = System.currentTimeMillis()
            if (json.optLong("sent_at", 0L) <= 0L) json.put("sent_at", json.optLong(SyncDataKeys.TS, now))
            json.put(SyncDataKeys.SOURCE, DeviceSource.PHONE.wireValue)
            json.put(SyncDataKeys.TS, now)
            json.put(SyncDataKeys.REVISION, now)
            val bytes = json.toString().toByteArray(StandardCharsets.UTF_8)
            Wearable.getNodeClient(applicationContext).connectedNodes.addOnSuccessListener { nodes ->
                nodes.filter { nodeId.isNullOrBlank() || it.id == nodeId }.forEach { node ->
                    Wearable.getMessageClient(applicationContext).sendMessage(node.id, SyncPaths.PONG, bytes)
                }
            }
        }
    }

    private fun handleWatchCommand(data: DataMap) {
        val command = JSONObject()
            .put(SyncDataKeys.ID, data.getString(SyncDataKeys.ID).orEmpty())
            .put(SyncDataKeys.COMMAND_ID, data.getString(SyncDataKeys.COMMAND_ID).orEmpty())
            .put(SyncDataKeys.SESSION_ID, data.getString(SyncDataKeys.SESSION_ID).orEmpty())
            .put(SyncDataKeys.COMMAND, data.getString(SyncDataKeys.COMMAND).orEmpty())
            .put(SyncDataKeys.SOURCE, data.getString(SyncDataKeys.SOURCE).orEmpty())
        handleWatchCommand(command)
    }

    /** Apply watch-originated control commands only to phone-owned sessions, never a watch-owned one. */
    @Synchronized
    private fun handleWatchCommand(command: JSONObject) {
        if (DeviceSource.fromWireValue(command.optString(SyncDataKeys.SOURCE)) != DeviceSource.WATCH) return
        val id = command.optString(SyncDataKeys.COMMAND_ID, command.optString(SyncDataKeys.ID))
        val actionName = command.optString(SyncDataKeys.COMMAND).uppercase()
        val sessionId = command.optString(SyncDataKeys.SESSION_ID)
        val prefs = getSharedPreferences("adimrotam_sync_commands", MODE_PRIVATE)
        val remembered = prefs.getString("processed_command_$id", null)
        if (id.isNotBlank() && remembered != null) {
            val ack = runCatching { JSONObject(remembered) }.getOrNull() ?: return
            PhoneDataLayerSync.sendCommandAck(
                applicationContext, id, ack.optBoolean("accepted"), ack.optString("message"), messageOrigin(command)
            )
            return
        }
        val store = LocalFitnessStore(applicationContext)
        val active = try { store.getActiveWorkout() } finally { store.close() }
        val action = when (actionName) {
            "START" -> if (active == null) StepTrackingService.ACTION_START_WORKOUT else null
            "PAUSE" -> if (active != null && active.isInProgress && !active.isPaused &&
                active.wearWorkoutId.isNullOrBlank() && sessionId == "phone:${active.id}") StepTrackingService.ACTION_PAUSE_WORKOUT else null
            "RESUME" -> if (active != null && active.isInProgress && active.isPaused &&
                active.wearWorkoutId.isNullOrBlank() && sessionId == "phone:${active.id}") StepTrackingService.ACTION_RESUME_WORKOUT else null
            "FINISH" -> if (active != null && active.isInProgress && active.wearWorkoutId.isNullOrBlank() &&
                sessionId == "phone:${active.id}") StepTrackingService.ACTION_FINISH_WORKOUT else null
            else -> null
        }
        val alreadyApplied = when (actionName) {
            "START" -> active != null
            "PAUSE" -> active != null && active.isPaused && sessionId == "phone:${active.id}"
            "RESUME" -> active != null && !active.isPaused && sessionId == "phone:${active.id}"
            "FINISH" -> active == null
            else -> false
        }
        val accepted: Boolean
        val message: String
        if (action == null) {
            accepted = alreadyApplied
            message = if (accepted) "Komut zaten uygulanmış." else "Komut bu telefon oturumuna uygulanamaz."
        } else {
            val launched = runCatching {
                ContextCompat.startForegroundService(
                    applicationContext,
                    Intent(applicationContext, StepTrackingService::class.java).setAction(action)
                )
            }
            accepted = launched.isSuccess
            message = if (accepted) "Yürüyüş komutu uygulandı." else "Telefon yürüyüş servisi başlatılamadı."
            if (launched.isFailure) Log.e(TAG, "Watch command $id could not start phone service.", launched.exceptionOrNull())
        }
        if (id.isNotBlank()) prefs.edit().putString("processed_command_$id",
            JSONObject().put("accepted", accepted).put("message", message).toString()).apply()
        PhoneDataLayerSync.sendCommandAck(applicationContext, id, accepted, message)
        if (accepted) notifyPhoneDataChanged()
    }

    private fun messageOrigin(@Suppress("UNUSED_PARAMETER") command: JSONObject): String? = null

    private fun notifyPhoneDataChanged() {
        sendBroadcast(Intent(StepTrackingService.ACTION_DATA_CHANGED).setPackage(packageName))
    }

    companion object { private const val TAG = "AdimRotamSync" }
}
