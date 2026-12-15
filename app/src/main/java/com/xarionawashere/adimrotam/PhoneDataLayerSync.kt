package com.xarionawashere.adimrotam

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.xarionawashere.adimrotam.data.local.LocalFitnessStore
import com.xarionawashere.adimrotam.domain.model.WorkoutSummary
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.DailyGoalSnapshot
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject

/**
 * Phone half of the single-path, latest-value Wear protocol.
 *
 * Walk snapshots are coalesced before being written. Daily goals and step summaries are
 * one urgent DataItem per logical record. Commands use MessageClient + an urgent DataItem,
 * and remain pending until the peer returns an application ACK with the same command ID.
 */
internal object PhoneDataLayerSync {
    private const val TAG = "AdimRotamSync"
    private const val PREFS_PENDING = "adimrotam_sync_pending"
    private const val ACK_PREFIX = "pending_command_"
    private const val PREFS_STEP_OUTBOX = "adimrotam_step_sync_outbox"
    private const val PENDING_STEP_PREFIX = "pending_step_sample_"
    private const val ACKED_STEP_PREFIX = "acked_step_sample_"
    private const val TASK_TIMEOUT_SECONDS = 8L
    private val executor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "AdimRotam-DataLayer").apply { isDaemon = true }
        }
    private val sequence = AtomicLong(0L)
    private val summaryQueued = AtomicBoolean(false)
    private val stateLock = Any()
    @Volatile private var pendingWalkState: JSONObject? = null
    @Volatile private var walkDrainScheduled = false
    private val commandRetryDelays = longArrayOf(1_000L, 3_000L, 10_000L)
    private val stepSampleRetryDelays = longArrayOf(1_000L, 3_000L, 10_000L)
    private val stepSampleInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val stepOutboxDrainQueued = AtomicBoolean(false)

    fun publishStepSample(context: Context, sample: StepSampleWindow) {
        if (!sample.isValid() || sample.stepCount <= 0 || sample.deviceSource != DeviceSource.PHONE) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS_STEP_OUTBOX, Context.MODE_PRIVATE)
        if (!prefs.contains(ACKED_STEP_PREFIX + sample.id)) {
            prefs.edit().putString(PENDING_STEP_PREFIX + sample.id, stepSamplePayload(sample).toString()).apply()
            queueStepSampleTransmission(app, sample.id)
        }
        republishPendingStepSamples(app)
        scheduleStepSummary(app)
    }

    fun publishDailyGoal(context: Context, settings: DailyGoalSnapshot) {
        if (!settings.isValid()) return
        val app = context.applicationContext
        executor.execute { publishGoalNow(app, settings) }
    }

    fun publishLiveWorkoutRecord(context: Context, record: SharedWorkoutRecord) {
        if (!record.isValid()) return
        queueWalkState(context.applicationContext, recordPayload(record, record.source))
    }

    /** Phone GPS updates supplement the same shared active-walk snapshot. */
    fun publishWorkoutMetrics(
        context: Context,
        sessionId: String,
        steps: Int,
        distanceMeters: Double,
        durationSeconds: Long,
        paused: Boolean
    ) {
        if (sessionId.isBlank() || steps < 0 || !distanceMeters.isFinite() ||
            distanceMeters < 0.0 || durationSeconds < 0L
        ) return
        val now = nextRevision()
        val payload = JSONObject()
            .put(SyncDataKeys.ID, sessionId)
            .put(SyncDataKeys.SESSION_ID, sessionId)
            .put(SyncDataKeys.SOURCE, DeviceSource.PHONE.wireValue)
            .put(SyncDataKeys.OWNER_SOURCE, DeviceSource.WATCH.wireValue)
            .put(SyncDataKeys.STATUS, "IN_PROGRESS")
            .put(SyncDataKeys.STEP_COUNT, steps)
            .put(SyncDataKeys.DISTANCE_METERS, distanceMeters)
            .put(SyncDataKeys.DURATION_SECONDS, durationSeconds)
            .put(SyncDataKeys.PAUSED, paused)
            .put(SyncDataKeys.UPDATED_AT, now)
            .put(SyncDataKeys.TS, now)
            .put(SyncDataKeys.REVISION, now)
            
        queueWalkState(context.applicationContext, payload)
    }

    /** A command is not reported as applied until the remote ACK for its unique ID arrives. */
    fun sendWorkoutCommand(context: Context, sessionId: String, command: String) {
        val normalized = command.uppercase()
        if (normalized !in setOf("START", "PAUSE", "RESUME", "FINISH")) return
        if (normalized != "START" && sessionId.isBlank()) return
        val app = context.applicationContext
        val id = UUID.randomUUID().toString()
        val now = nextRevision()
        val payload = JSONObject()
            .put(SyncDataKeys.ID, id)
            .put(SyncDataKeys.COMMAND_ID, id)
            .put(SyncDataKeys.SESSION_ID, sessionId)
            .put(SyncDataKeys.COMMAND, normalized)
            .put(SyncDataKeys.SOURCE, DeviceSource.PHONE.wireValue)
            .put(SyncDataKeys.TS, now)
            .put(SyncDataKeys.REVISION, now)
        app.getSharedPreferences(PREFS_PENDING, Context.MODE_PRIVATE).edit()
            .putString(ACK_PREFIX + id, payload.toString()).apply()
        transmitCommand(app, payload, 0)
    }

    fun requestWatchReplay(context: Context) {
        val app = context.applicationContext
        executor.execute {
            val sentAt = System.currentTimeMillis()
            sendMessageToConnectedNodes(app, SyncPaths.PING, JSONObject()
                .put(SyncDataKeys.ID, UUID.randomUUID().toString())
                .put(SyncDataKeys.SOURCE, DeviceSource.PHONE.wireValue)
                .put("sent_at", sentAt)
                .put(SyncDataKeys.TS, sentAt)
                .put(SyncDataKeys.REVISION, nextRevision()).toString())
            publishLocalState(app)
            // Re-deliver still-pending commands with their original IDs after reconnect.
            app.getSharedPreferences(PREFS_PENDING, Context.MODE_PRIVATE).all
                .filterKeys { it.startsWith(ACK_PREFIX) }
                .values.filterIsInstance<String>().forEach { raw ->
                    runCatching { JSONObject(raw) }.onSuccess { transmitCommand(app, it, 0) }
                }
        }
    }

    fun publishLocalState(context: Context) {
        val app = context.applicationContext
        scheduleStepSummary(app)
        republishPendingStepSamples(app)
        val store = LocalFitnessStore(app)
        try {
            seedRecentLocalStepSamples(app, store)
            publishGoalNow(app, store.getDailyGoalSnapshot())
            val active = store.getActiveWorkout()
            // Watch-owned mirror rows are not phone-owned sessions: never echo them as a new
            // phone session during app start/reconnect. The watch republishes its authoritative snapshot.
            if (active != null && active.wearWorkoutId.isNullOrBlank()) {
                val record = active.toSharedWorkoutRecord()
                if (record.isValid()) queueWalkState(app, recordPayload(record, DeviceSource.PHONE))
            }
        } catch (error: Exception) {
            Log.w(TAG, "Local snapshot could not be assembled.", error)
            PhoneWatchStatusRepository.recordSyncError(app, "Telefon verisi hazırlanamadı: ${error.message}")
        } finally {
            store.close()
        }
        publishPhoneLink(app)
    }

    fun sendCommandAck(
        context: Context,
        commandId: String,
        accepted: Boolean,
        message: String,
        originNodeId: String? = null
    ) {
        if (commandId.isBlank()) return
        val app = context.applicationContext
        val now = nextRevision()
        val payload = JSONObject()
            .put(SyncDataKeys.ID, commandId)
            .put(SyncDataKeys.COMMAND_ID, commandId)
            .put("accepted", accepted)
            .put("message", message)
            .put(SyncDataKeys.SOURCE, DeviceSource.PHONE.wireValue)
            .put(SyncDataKeys.TS, now)
            .put(SyncDataKeys.REVISION, now)
        executor.execute {
            runCatching {
                val request = PutDataMapRequest.create(SyncPaths.ACK + "/" + Uri.encode(commandId)).apply {
                    dataMap.putString(SyncDataKeys.ID, commandId)
                    dataMap.putString(SyncDataKeys.COMMAND_ID, commandId)
                    dataMap.putBoolean("accepted", accepted)
                    dataMap.putString("message", message)
                    dataMap.putString(SyncDataKeys.SOURCE, DeviceSource.PHONE.wireValue)
                    dataMap.putLong(SyncDataKeys.TS, now)
                    dataMap.putLong(SyncDataKeys.REVISION, now)
                }.asPutDataRequest().setUrgent()
                Tasks.await(Wearable.getDataClient(app).putDataItem(request), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                sendMessageToConnectedNodes(app, SyncPaths.ACK, payload.toString(), originNodeId)
                PhoneWatchStatusRepository.recordSyncSuccess(app)
            }.onFailure {
                Log.w(TAG, "Could not publish command ACK $commandId.", it)
                PhoneWatchStatusRepository.recordSyncError(app, "Komut onayı gönderilemedi: ${it.message}")
            }
        }
    }

    fun handleCommandAck(
        context: Context,
        commandId: String,
        accepted: Boolean,
        message: String,
        ackUri: Uri? = null
    ) {
        if (commandId.isBlank()) return
        val app = context.applicationContext
        app.getSharedPreferences(PREFS_PENDING, Context.MODE_PRIVATE).edit()
            .remove(ACK_PREFIX + commandId).apply()
        if (ackUri != null) {
            runCatching { Wearable.getDataClient(app).deleteDataItems(ackUri) }
                .onFailure { Log.w(TAG, "Could not consume ACK item $commandId.", it) }
        }
        if (accepted) {
            PhoneWatchStatusRepository.recordSyncSuccess(app)
            Log.i(TAG, "COMMAND_ACK id=$commandId accepted=true message=$message")
        } else {
            PhoneWatchStatusRepository.recordSyncError(app, message.ifBlank { "Saat komutu reddetti." })
            Log.w(TAG, "COMMAND_ACK id=$commandId accepted=false message=$message")
        }
    }

    /** Consume a durable ACK DataItem discovered while the process was not active. */
    fun acknowledgeSyncItem(context: Context, syncId: String, durableAckUri: Uri? = null) {
        handleCommandAck(context, syncId, true, "Saat komutu onaylandı.", durableAckUri)
    }

    private fun stepSamplePayload(sample: StepSampleWindow): JSONObject {
        val payload = JSONObject()
            .put(SyncDataKeys.ID, sample.id)
            .put(SyncDataKeys.SOURCE, sample.deviceSource.wireValue)
            .put(SyncDataKeys.START_TIME, sample.startTimeMillis)
            .put(SyncDataKeys.END_TIME, sample.endTimeMillis)
            .put(SyncDataKeys.STEP_COUNT, sample.stepCount)
            .put(SyncDataKeys.WATCH_ON_BODY_KNOWN, sample.watchOnBody != null)
            .put(SyncDataKeys.UPDATED_AT, sample.updatedAtMillis)
        sample.watchOnBody?.let { payload.put(SyncDataKeys.WATCH_ON_BODY, it) }
        return payload
    }

    private fun stepSampleRequest(payload: JSONObject) =
        PutDataMapRequest.create(SyncPaths.STEP_SAMPLE_PREFIX + Uri.encode(payload.getString(SyncDataKeys.ID))).apply {
            val known = payload.optBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, false)
            dataMap.putString(SyncDataKeys.ID, payload.getString(SyncDataKeys.ID))
            dataMap.putString(SyncDataKeys.SOURCE, payload.getString(SyncDataKeys.SOURCE))
            dataMap.putLong(SyncDataKeys.START_TIME, payload.getLong(SyncDataKeys.START_TIME))
            dataMap.putLong(SyncDataKeys.END_TIME, payload.getLong(SyncDataKeys.END_TIME))
            dataMap.putInt(SyncDataKeys.STEP_COUNT, payload.getInt(SyncDataKeys.STEP_COUNT))
            dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, known)
            if (known) dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY, payload.optBoolean(SyncDataKeys.WATCH_ON_BODY))
            dataMap.putLong(SyncDataKeys.UPDATED_AT, payload.optLong(SyncDataKeys.UPDATED_AT, System.currentTimeMillis()))
            dataMap.putLong(SyncDataKeys.TS, System.currentTimeMillis())
        }.asPutDataRequest().setUrgent()

    /** Keep the sender's outbox record and DataItem until the receiver confirms durable storage. */
    private fun queueStepSampleTransmission(context: Context, sampleId: String) {
        if (sampleId.isBlank()) return
        if (stepSampleInFlight.add(sampleId)) transmitStepSample(context.applicationContext, sampleId, 0)
    }

    private fun transmitStepSample(context: Context, sampleId: String, attempt: Int) {
        executor.execute {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences(PREFS_STEP_OUTBOX, Context.MODE_PRIVATE)
            val raw = prefs.getString(PENDING_STEP_PREFIX + sampleId, null)
            if (raw == null) {
                stepSampleInFlight.remove(sampleId)
                return@execute
            }
            val payloadResult = runCatching { JSONObject(raw) }
            if (payloadResult.isFailure) {
                stepSampleInFlight.remove(sampleId)
                Log.e(TAG, "Invalid local step sample outbox payload id=" + sampleId, payloadResult.exceptionOrNull())
                return@execute
            }
            val payload = payloadResult.getOrThrow()
            val sent = runCatching {
                Tasks.await(Wearable.getDataClient(app).putDataItem(stepSampleRequest(payload)),
                    TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }
            if (sent.isFailure) {
                Log.w(TAG, "STEP_SAMPLE_SEND_FAILED id=" + sampleId + " attempt=" + (attempt + 1), sent.exceptionOrNull())
            } else {
                Log.i(TAG, "STEP_SAMPLE_PUBLISHED id=" + sampleId + " source=phone attempt=" + (attempt + 1))
            }
            if (attempt < stepSampleRetryDelays.size) {
                executor.schedule({ transmitStepSample(app, sampleId, attempt + 1) },
                    stepSampleRetryDelays[attempt.coerceAtMost(stepSampleRetryDelays.lastIndex)], TimeUnit.MILLISECONDS)
            } else if (prefs.contains(PENDING_STEP_PREFIX + sampleId)) {
                Log.w(TAG, "STEP_SAMPLE_ACK_TIMEOUT id=" + sampleId + "; retained for reconnect")
            }
            if (attempt >= stepSampleRetryDelays.size) stepSampleInFlight.remove(sampleId)
        }
    }

    private fun republishPendingStepSamples(context: Context) {
        if (!stepOutboxDrainQueued.compareAndSet(false, true)) return
        val app = context.applicationContext
        executor.execute {
            try {
                val prefs = app.getSharedPreferences(PREFS_STEP_OUTBOX, Context.MODE_PRIVATE)
                prefs.all.keys.filter { it.startsWith(PENDING_STEP_PREFIX) }.forEach { key ->
                    queueStepSampleTransmission(app, key.removePrefix(PENDING_STEP_PREFIX))
                }
            } finally {
                stepOutboxDrainQueued.set(false)
            }
        }
    }

    private fun seedRecentLocalStepSamples(context: Context, store: LocalFitnessStore) {
        val prefs = context.getSharedPreferences(PREFS_STEP_OUTBOX, Context.MODE_PRIVATE)
        val since = System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L
        store.getStepSamples(DeviceSource.PHONE, since).forEach { sample ->
            if (!prefs.contains(PENDING_STEP_PREFIX + sample.id) && !prefs.contains(ACKED_STEP_PREFIX + sample.id)) {
                publishStepSample(context.applicationContext, sample)
            }
        }
    }

    fun sendStepSampleAck(context: Context, sampleId: String, accepted: Boolean, message: String) {
        if (sampleId.isBlank()) return
        publishStepSampleAck(context.applicationContext, sampleId, accepted, message, 0)
    }

    private fun publishStepSampleAck(context: Context, sampleId: String, accepted: Boolean, message: String, attempt: Int) {
        executor.execute {
            val app = context.applicationContext
            val now = nextRevision()
            val request = PutDataMapRequest.create(SyncPaths.STEP_SAMPLE_ACK_PREFIX + Uri.encode(sampleId)).apply {
                dataMap.putString(SyncDataKeys.ID, sampleId)
                dataMap.putString(SyncDataKeys.SOURCE, DeviceSource.PHONE.wireValue)
                dataMap.putBoolean("accepted", accepted)
                dataMap.putString("message", message)
                dataMap.putLong(SyncDataKeys.TS, now)
                dataMap.putLong(SyncDataKeys.REVISION, now)
            }.asPutDataRequest().setUrgent()
            val result = runCatching {
                Tasks.await(Wearable.getDataClient(app).putDataItem(request), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }
            if (result.isFailure && attempt < stepSampleRetryDelays.size) {
                Log.w(TAG, "STEP_SAMPLE_ACK_SEND_FAILED id=" + sampleId + " attempt=" + (attempt + 1), result.exceptionOrNull())
                executor.schedule({ publishStepSampleAck(app, sampleId, accepted, message, attempt + 1) },
                    stepSampleRetryDelays[attempt.coerceAtMost(stepSampleRetryDelays.lastIndex)], TimeUnit.MILLISECONDS)
            }
        }
    }

    fun handleStepSampleAck(context: Context, sampleId: String, accepted: Boolean, message: String, ackUri: Uri? = null) {
        if (sampleId.isBlank()) return
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val prefs = app.getSharedPreferences(PREFS_STEP_OUTBOX, Context.MODE_PRIVATE)
        val editor = prefs.edit()
            .remove(PENDING_STEP_PREFIX + sampleId)
            .putString(ACKED_STEP_PREFIX + sampleId, now.toString())
        val cutoff = now - 14L * 24L * 60L * 60L * 1000L
        prefs.all.forEach { entry ->
            val acknowledgedAt = if (entry.key.startsWith(ACKED_STEP_PREFIX)) (entry.value as? String)?.toLongOrNull() else null
            if (acknowledgedAt != null && acknowledgedAt < cutoff) editor.remove(entry.key)
        }
        editor.apply()
        stepSampleInFlight.remove(sampleId)
        deleteStepSampleDataItem(app, sampleId)
        if (ackUri != null) {
            Wearable.getDataClient(app).deleteDataItems(ackUri)
                .addOnFailureListener { Log.w(TAG, "Could not consume step ACK item " + sampleId, it) }
        }
        if (accepted) {
            PhoneWatchStatusRepository.recordSyncSuccess(app)
            Log.i(TAG, "STEP_SAMPLE_ACK id=" + sampleId + " accepted=true")
        } else {
            PhoneWatchStatusRepository.recordSyncError(app, message.ifBlank { "Saat adım örneğini reddetti." })
            Log.w(TAG, "STEP_SAMPLE_ACK id=" + sampleId + " accepted=false message=" + message)
        }
    }

    private fun deleteStepSampleDataItem(context: Context, sampleId: String) {
        val targetPath = SyncPaths.STEP_SAMPLE_PREFIX + Uri.encode(sampleId)
        Wearable.getDataClient(context).getDataItems()
            .addOnSuccessListener { items ->
                val uris = try { items.filter { it.uri.path == targetPath }.map { it.uri } }
                    finally { items.release() }
                uris.forEach { uri ->
                    Wearable.getDataClient(context).deleteDataItems(uri)
                        .addOnFailureListener { Log.w(TAG, "Could not consume step sample " + sampleId, it) }
                }
            }
            .addOnFailureListener { Log.w(TAG, "Could not locate acknowledged step sample " + sampleId, it) }
    }

    private fun scheduleStepSummary(context: Context) {
        if (!summaryQueued.compareAndSet(false, true)) return
        executor.schedule({
            summaryQueued.set(false)
            val app = context.applicationContext
            val store = LocalFitnessStore(app)
            try {
                val day = LocalDate.now().toString()
                publishStepSummaryNow(app, day, store.getLocalStepsForDay(day))
            } catch (error: Exception) {
                Log.w(TAG, "Step summary snapshot failed.", error)
                PhoneWatchStatusRepository.recordSyncError(app, "Adım özeti gönderilemedi: ${error.message}")
            } finally {
                store.close()
            }
        }, 80L, TimeUnit.MILLISECONDS)
    }

    private fun publishStepSummaryNow(context: Context, dayKey: String, steps: Int) {
        val now = nextRevision()
        val id = "phone:$dayKey"
        val request = PutDataMapRequest.create(SyncPaths.STEP_SUMMARY_PHONE).apply {
            dataMap.putString(SyncDataKeys.ID, id)
            dataMap.putString(SyncDataKeys.SOURCE, DeviceSource.PHONE.wireValue)
            dataMap.putString(SyncDataKeys.DAY_KEY, dayKey)
            dataMap.putInt(SyncDataKeys.STEPS_TODAY, steps.coerceAtLeast(0))
            dataMap.putInt(SyncDataKeys.STEP_COUNT, steps.coerceAtLeast(0))
            dataMap.putLong(SyncDataKeys.TS, now)
            dataMap.putLong(SyncDataKeys.UPDATED_AT, now)
            dataMap.putLong(SyncDataKeys.REVISION, now)
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(context).putDataItem(request)
            .addOnFailureListener {
                Log.w(TAG, "Phone step summary remains local; Data Layer write failed.", it)
                PhoneWatchStatusRepository.recordSyncError(context, "Adım özeti saate aktarılamadı.")
            }
            .addOnSuccessListener { PhoneWatchStatusRepository.recordSyncSuccess(context) }
    }

    private fun publishGoalNow(context: Context, settings: DailyGoalSnapshot) {
        if (!settings.isValid()) return
        val revision = settings.updatedAtMillis.takeIf { it > 0L } ?: 1L
        val request = PutDataMapRequest.create(SyncPaths.DAILY_GOAL).apply {
            dataMap.putString(SyncDataKeys.ID, "goal:${settings.updatedBy.wireValue}:$revision")
            dataMap.putString(SyncDataKeys.SOURCE, settings.updatedBy.wireValue)
            dataMap.putInt(SyncDataKeys.DAILY_GOAL, settings.dailyGoal)
            dataMap.putLong(SyncDataKeys.UPDATED_AT, revision)
            dataMap.putLong(SyncDataKeys.TS, revision)
            dataMap.putLong(SyncDataKeys.REVISION, revision)
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(context).putDataItem(request)
            .addOnFailureListener {
                Log.w(TAG, "Daily goal remains local; Data Layer write failed.", it)
                PhoneWatchStatusRepository.recordSyncError(context, "Günlük hedef saate aktarılamadı.")
            }
            .addOnSuccessListener { PhoneWatchStatusRepository.recordSyncSuccess(context) }
    }

    private fun queueWalkState(context: Context, payload: JSONObject) {
        synchronized(stateLock) {
            pendingWalkState = JSONObject(payload.toString())
            if (!walkDrainScheduled) {
                walkDrainScheduled = true
                executor.schedule({ drainWalkState(context.applicationContext, 0) }, 80L, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun drainWalkState(context: Context, attempt: Int) {
        val payload = synchronized(stateLock) {
            val next = pendingWalkState
            pendingWalkState = null
            if (next == null) walkDrainScheduled = false
            next
        } ?: return
        val request = walkStateRequest(payload)
        runCatching {
            Tasks.await(Wearable.getDataClient(context).putDataItem(request), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }.onSuccess {
            PhoneWatchStatusRepository.recordSyncSuccess(context)
        }.onFailure { error ->
            Log.w(TAG, "Latest walk-state snapshot write failed.", error)
            PhoneWatchStatusRepository.recordSyncError(context, "Yürüyüş durumu saate aktarılamadı.")
            if (attempt < commandRetryDelays.size) {
                synchronized(stateLock) {
                    if (pendingWalkState == null) pendingWalkState = payload
                }
                executor.schedule({ drainWalkState(context, attempt + 1) },
                    commandRetryDelays[attempt], TimeUnit.MILLISECONDS)
                return
            }
        }
        synchronized(stateLock) {
            if (pendingWalkState != null) {
                executor.schedule({ drainWalkState(context, 0) }, 50L, TimeUnit.MILLISECONDS)
            } else {
                walkDrainScheduled = false
            }
        }
    }

    private fun walkStateRequest(payload: JSONObject) =
        PutDataMapRequest.create(SyncPaths.WALK_STATE).apply {
            dataMap.putString(SyncDataKeys.ID, payload.optString(SyncDataKeys.ID))
            dataMap.putString(SyncDataKeys.SESSION_ID, payload.optString(SyncDataKeys.SESSION_ID, payload.optString(SyncDataKeys.ID)))
            dataMap.putString(SyncDataKeys.SOURCE, payload.optString(SyncDataKeys.SOURCE, DeviceSource.PHONE.wireValue))
            dataMap.putString(SyncDataKeys.OWNER_SOURCE, payload.optString(SyncDataKeys.OWNER_SOURCE, payload.optString(SyncDataKeys.SOURCE)))
            dataMap.putLong(SyncDataKeys.START_TIME, payload.optLong(SyncDataKeys.START_TIME, 0L))
            dataMap.putLong(SyncDataKeys.END_TIME, payload.optLong(SyncDataKeys.END_TIME, 0L))
            dataMap.putLong(SyncDataKeys.DURATION_SECONDS, payload.optLong(SyncDataKeys.DURATION_SECONDS, 0L))
            dataMap.putDouble(SyncDataKeys.DISTANCE_METERS, payload.optDouble(SyncDataKeys.DISTANCE_METERS, 0.0))
            dataMap.putInt(SyncDataKeys.STEP_COUNT, payload.optInt(SyncDataKeys.STEP_COUNT, 0))
            dataMap.putInt(SyncDataKeys.CALORIES, payload.optInt(SyncDataKeys.CALORIES, 0))
            dataMap.putString(SyncDataKeys.STATUS, payload.optString(SyncDataKeys.STATUS, "IN_PROGRESS"))
            dataMap.putBoolean(SyncDataKeys.PAUSED, payload.optBoolean(SyncDataKeys.PAUSED, false))
            dataMap.putLong(SyncDataKeys.UPDATED_AT, payload.optLong(SyncDataKeys.UPDATED_AT, System.currentTimeMillis()))
            dataMap.putLong(SyncDataKeys.TS, payload.optLong(SyncDataKeys.TS, System.currentTimeMillis()))
            dataMap.putLong(SyncDataKeys.REVISION, payload.optLong(SyncDataKeys.REVISION, nextRevision()))
        }.asPutDataRequest().setUrgent()

    private fun recordPayload(record: SharedWorkoutRecord, owner: DeviceSource): JSONObject =
        JSONObject()
            .put(SyncDataKeys.ID, record.id)
            .put(SyncDataKeys.SESSION_ID, record.id)
            .put(SyncDataKeys.SOURCE, record.source.wireValue)
            .put(SyncDataKeys.OWNER_SOURCE, owner.wireValue)
            .put(SyncDataKeys.START_TIME, record.startedAtMillis)
            .put(SyncDataKeys.END_TIME, record.endedAtMillis ?: 0L)
            .put(SyncDataKeys.DURATION_SECONDS, record.durationSeconds)
            .put(SyncDataKeys.DISTANCE_METERS, record.distanceMeters)
            .put(SyncDataKeys.STEP_COUNT, record.steps)
            .put(SyncDataKeys.CALORIES, record.calories)
            .put(SyncDataKeys.STATUS, record.status)
            .put(SyncDataKeys.PAUSED, record.paused)
            .put(SyncDataKeys.UPDATED_AT, record.updatedAtMillis)
            .put(SyncDataKeys.TS, record.updatedAtMillis)
            .put(SyncDataKeys.REVISION, record.updatedAtMillis)

    private fun WorkoutSummary.toSharedWorkoutRecord(): SharedWorkoutRecord {
        val now = nextRevision()
        return SharedWorkoutRecord(
            id = "phone:$id",
            source = DeviceSource.PHONE,
            startedAtMillis = startedAtMillis,
            endedAtMillis = endedAtMillis,
            durationSeconds = durationSeconds,
            distanceMeters = distanceMeters,
            steps = steps,
            calories = calories,
            status = status,
            updatedAtMillis = maxOf(now, startedAtMillis),
            paused = isPaused
        )
    }

    private fun transmitCommand(context: Context, payload: JSONObject, attempt: Int) {
        executor.execute {
            val id = payload.optString(SyncDataKeys.COMMAND_ID, payload.optString(SyncDataKeys.ID))
            val key = ACK_PREFIX + id
            if (id.isBlank() || context.getSharedPreferences(PREFS_PENDING, Context.MODE_PRIVATE).getString(key, null) == null) return@execute
            runCatching {
                val nodes = Tasks.await(Wearable.getNodeClient(context).connectedNodes, TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                check(nodes.isNotEmpty()) { "Saat bağlı değil." }
                val bytes = payload.toString().toByteArray(StandardCharsets.UTF_8)
                nodes.forEach { node ->
                    Tasks.await(Wearable.getMessageClient(context).sendMessage(node.id, SyncPaths.COMMAND, bytes),
                        TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                }
                val request = PutDataMapRequest.create(SyncPaths.COMMAND_PREFIX + Uri.encode(id)).apply {
                    dataMap.putString(SyncDataKeys.ID, id)
                    dataMap.putString(SyncDataKeys.COMMAND_ID, id)
                    dataMap.putString(SyncDataKeys.SESSION_ID, payload.optString(SyncDataKeys.SESSION_ID))
                    dataMap.putString(SyncDataKeys.COMMAND, payload.optString(SyncDataKeys.COMMAND))
                    dataMap.putString(SyncDataKeys.SOURCE, DeviceSource.PHONE.wireValue)
                    dataMap.putLong(SyncDataKeys.TS, payload.optLong(SyncDataKeys.TS))
                    dataMap.putLong(SyncDataKeys.REVISION, payload.optLong(SyncDataKeys.REVISION))
                }.asPutDataRequest().setUrgent()
                Tasks.await(Wearable.getDataClient(context).putDataItem(request), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }.onFailure { error ->
                Log.w(TAG, "Command transport attempt ${attempt + 1} failed for $id.", error)
                if (attempt >= commandRetryDelays.size) {
                    PhoneWatchStatusRepository.recordSyncError(context, "Saat komutu gönderilemedi; ACK bekliyor.")
                    return@onFailure
                }
            }
            if (attempt < commandRetryDelays.size) {
                executor.schedule({ transmitCommand(context, payload, attempt + 1) },
                    commandRetryDelays[attempt.coerceAtMost(commandRetryDelays.lastIndex)], TimeUnit.MILLISECONDS)
            } else if (context.getSharedPreferences(PREFS_PENDING, Context.MODE_PRIVATE).contains(key)) {
                PhoneWatchStatusRepository.recordSyncError(context, "Saat komutu için ACK alınmadı.")
                Log.w(TAG, "COMMAND_ACK_TIMEOUT id=$id")
            }
        }
    }

    private fun sendMessageToConnectedNodes(context: Context, path: String, payload: String, onlyNodeId: String? = null) {
        runCatching {
            val nodes = Tasks.await(Wearable.getNodeClient(context).connectedNodes, TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            nodes.filter { onlyNodeId.isNullOrBlank() || it.id == onlyNodeId }.forEach { node ->
                Wearable.getMessageClient(context).sendMessage(node.id, path, payload.toByteArray(StandardCharsets.UTF_8))
            }
        }.onFailure { Log.w(TAG, "Could not send $path to connected nodes.", it) }
    }

    private fun publishPhoneLink(context: Context) {
        val connected = runCatching {
            Tasks.await(Wearable.getNodeClient(context).connectedNodes, TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS).isNotEmpty()
        }.getOrDefault(false)
        val now = nextRevision()
        val request = PutDataMapRequest.create(SyncPaths.LINK_PHONE).apply {
            dataMap.putString(SyncDataKeys.ID, "phone-link")
            dataMap.putString(SyncDataKeys.SOURCE, DeviceSource.PHONE.wireValue)
            dataMap.putBoolean(SyncDataKeys.CONNECTED, connected)
            dataMap.putLong(SyncDataKeys.TS, now)
            dataMap.putLong(SyncDataKeys.REVISION, now)
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(context).putDataItem(request)
            .addOnFailureListener { Log.w(TAG, "Phone link heartbeat failed.", it) }
    }

    private fun nextRevision(): Long {
        while (true) {
            val before = sequence.get()
            val next = maxOf(System.currentTimeMillis(), before + 1L)
            if (sequence.compareAndSet(before, next)) return next
        }
    }
}
