package com.xarionawashere.adimrotam.wear

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.DailyGoalSnapshot
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single Wear transport facade. Sensor samples are kept locally; only one current-day
 * summary and one current walk-state DataItem are transported. Walk snapshots coalesce.
 * Commands are idempotent, retried with the original ID, and removed only after application ACK.
 */
internal object WearDataLayerSync {
    private const val TAG = "AdimRotamSync"
    private const val PREFS = "adimrotam_sync_pending"
    private const val PENDING_PREFIX = "pending_command_"
    private const val LAST_COMMAND_PREFIX = "processed_command_"
    private const val PREFS_STEP_OUTBOX = "adimrotam_step_sync_outbox"
    private const val PENDING_STEP_PREFIX = "pending_step_sample_"
    private const val ACKED_STEP_PREFIX = "acked_step_sample_"
    private const val TIMEOUT_SECONDS = 8L
    private val executor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "AdimRotam-WearSync").apply { isDaemon = true }
        }
    private val revision = java.util.concurrent.atomic.AtomicLong(0L)
    private val stateLock = Any()
    private val stepSummaryQueued = AtomicBoolean(false)
    @Volatile private var pendingWalkState: JSONObject? = null
    @Volatile private var walkDrainScheduled = false
    private val retryDelays = longArrayOf(1_000L, 3_000L, 10_000L)
    private val stepSampleRetryDelays = longArrayOf(1_000L, 3_000L, 10_000L)
    private val stepSampleInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val stepOutboxDrainQueued = AtomicBoolean(false)

    fun publishStepSample(context: Context, sample: StepSampleWindow) {
        if (!sample.isValid() || sample.stepCount <= 0 || sample.deviceSource != DeviceSource.WATCH) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS_STEP_OUTBOX, Context.MODE_PRIVATE)
        if (!prefs.contains(ACKED_STEP_PREFIX + sample.id)) {
            prefs.edit().putString(PENDING_STEP_PREFIX + sample.id, stepSamplePayload(sample).toString()).apply()
            queueStepSampleTransmission(app, sample.id)
        }
        republishPendingStepSamples(app)
        if (stepSummaryQueued.compareAndSet(false, true)) {
            executor.schedule({
                stepSummaryQueued.set(false)
                publishStepSummaryNow(app)
            }, 80L, TimeUnit.MILLISECONDS)
        }
    }

    fun publishDailyGoal(context: Context, settings: DailyGoalSnapshot) {
        if (!settings.isValid()) return
        executor.execute { publishGoalNow(context.applicationContext, settings) }
    }

    fun publishWorkoutRecord(context: Context, record: SharedWorkoutRecord) {
        if (!record.isValid()) return
        queueWalkState(context.applicationContext, recordPayload(record, record.source))
    }

    fun publishLiveWorkoutRecord(context: Context, record: SharedWorkoutRecord) {
        if (!record.isValid()) return
        queueWalkState(context.applicationContext, recordPayload(record, record.source))
    }

    fun publishLocalState(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        republishPendingStepSamples(app)
        executor.execute {
            runCatching {
                publishStepSummaryNow(app)
                val store = WearLocalStore(app)
                try {
                    seedRecentLocalStepSamples(app, store)
                    publishGoalNow(app, store.getDailyGoalSnapshot())
                    val walkStore = WearWorkoutSessionStore(app)
                    val session = walkStore.read()
                    val activeRecord = if (session.active) {
                        walkStore.getCurrentRecord(
                            steps = session.lastSteps.coerceAtLeast(session.accumulatedSteps),
                            distanceMeters = session.currentDistanceMeters,
                            calories = session.lastCalories
                        )
                    } else null
                    val record = activeRecord ?: walkStore.getLastCompletedRecord()
                    if (record != null) queueWalkState(app, recordPayload(record, DeviceSource.WATCH))
                    WearDeviceStatusReporter.publish(app, store)
                    val connected = runCatching {
                        Tasks.await(Wearable.getNodeClient(app).connectedNodes, TIMEOUT_SECONDS, TimeUnit.SECONDS).isNotEmpty()
                    }.getOrDefault(false)
                    publishLink(app, connected = connected, reason = if (force) "reconnect_snapshot" else "snapshot")
                } finally {
                    store.close()
                }
            }.onFailure { error ->
                Log.w(TAG, "Could not assemble latest local Wear snapshot.", error)
            }
        }
    }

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
            .put(SyncDataKeys.SOURCE, DeviceSource.WATCH.wireValue)
            .put(SyncDataKeys.TS, now)
            .put(SyncDataKeys.REVISION, now)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(PENDING_PREFIX + id, payload.toString()).apply()
        transmitCommand(app, payload, 0)
    }

    private fun transmitCommand(context: Context, payload: JSONObject, attempt: Int) {
        executor.execute {
            val id = payload.optString(SyncDataKeys.COMMAND_ID, payload.optString(SyncDataKeys.ID))
            val pendingKey = PENDING_PREFIX + id
            if (id.isBlank() ||
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(pendingKey, null) == null
            ) return@execute
            val delivered = runCatching {
                val nodes = Tasks.await(
                    Wearable.getNodeClient(context).connectedNodes, TIMEOUT_SECONDS, TimeUnit.SECONDS
                )
                check(nodes.isNotEmpty()) { "Telefon bağlı değil." }
                val bytes = payload.toString().toByteArray(StandardCharsets.UTF_8)
                nodes.forEach { node ->
                    Tasks.await(
                        Wearable.getMessageClient(context).sendMessage(node.id, SyncPaths.COMMAND, bytes),
                        TIMEOUT_SECONDS, TimeUnit.SECONDS
                    )
                }
                val request = PutDataMapRequest.create(SyncPaths.COMMAND_PREFIX + Uri.encode(id)).apply {
                    dataMap.putString(SyncDataKeys.ID, id)
                    dataMap.putString(SyncDataKeys.COMMAND_ID, id)
                    dataMap.putString(SyncDataKeys.SESSION_ID, payload.optString(SyncDataKeys.SESSION_ID))
                    dataMap.putString(SyncDataKeys.COMMAND, payload.optString(SyncDataKeys.COMMAND))
                    dataMap.putString(SyncDataKeys.SOURCE, DeviceSource.WATCH.wireValue)
                    dataMap.putLong(SyncDataKeys.TS, payload.optLong(SyncDataKeys.TS))
                    dataMap.putLong(SyncDataKeys.REVISION, payload.optLong(SyncDataKeys.REVISION))
                }.asPutDataRequest().setUrgent()
                Tasks.await(Wearable.getDataClient(context).putDataItem(request), TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }.isSuccess
            if (!delivered) Log.w(TAG, "Command transport attempt ${attempt + 1} failed for $id.")
            if (attempt < retryDelays.size) {
                executor.schedule(
                    { transmitCommand(context.applicationContext, payload, attempt + 1) },
                    retryDelays[attempt], TimeUnit.MILLISECONDS
                )
            } else if (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(pendingKey)) {
                Log.e(TAG, "COMMAND_ACK_TIMEOUT id=$id; command remains pending until reconnect.")
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString("last_command_status", "Onay bekleniyor: ${payload.optString(SyncDataKeys.COMMAND)}")
                    .apply()
            }
        }
    }

    fun sendCommandAck(
        context: Context,
        commandId: String,
        accepted: Boolean,
        message: String,
        @Suppress("UNUSED_PARAMETER") originNodeId: String? = null
    ) {
        if (commandId.isBlank()) return
        val app = context.applicationContext
        val now = nextRevision()
        executor.execute {
            runCatching {
                val request = PutDataMapRequest.create(SyncPaths.ACK + "/" + Uri.encode(commandId)).apply {
                    dataMap.putString(SyncDataKeys.ID, commandId)
                    dataMap.putString(SyncDataKeys.COMMAND_ID, commandId)
                    dataMap.putBoolean("accepted", accepted)
                    dataMap.putString("message", message)
                    dataMap.putString(SyncDataKeys.SOURCE, DeviceSource.WATCH.wireValue)
                    dataMap.putLong(SyncDataKeys.TS, now)
                    dataMap.putLong(SyncDataKeys.REVISION, now)
                }.asPutDataRequest().setUrgent()
                Tasks.await(Wearable.getDataClient(app).putDataItem(request), TIMEOUT_SECONDS, TimeUnit.SECONDS)
                val payload = JSONObject()
                    .put(SyncDataKeys.ID, commandId)
                    .put(SyncDataKeys.COMMAND_ID, commandId)
                    .put("accepted", accepted)
                    .put("message", message)
                    .put(SyncDataKeys.SOURCE, DeviceSource.WATCH.wireValue)
                    .put(SyncDataKeys.TS, now)
                    .put(SyncDataKeys.REVISION, now).toString().toByteArray(StandardCharsets.UTF_8)
                val nodes = Tasks.await(Wearable.getNodeClient(app).connectedNodes, TIMEOUT_SECONDS, TimeUnit.SECONDS)
                nodes.forEach { node ->
                    runCatching {
                        Tasks.await(Wearable.getMessageClient(app).sendMessage(node.id, SyncPaths.ACK, payload),
                            TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    }.onFailure { Log.w(TAG, "Fast ACK transport failed for $commandId.", it) }
                }
            }.onFailure {
                Log.w(TAG, "Could not publish command ACK $commandId.", it)
            }
        }
    }

    fun acknowledgeSyncItem(context: Context, syncId: String, durableAckUri: Uri? = null) {
        handleCommandAck(context, syncId, true, "Telefon komutu onayladı.", durableAckUri)
    }

    fun handleCommandAck(
        context: Context,
        commandId: String,
        accepted: Boolean,
        message: String,
        ackUri: Uri? = null
    ) {
        if (commandId.isBlank()) return
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(PENDING_PREFIX + commandId)
            .putString("last_command_status", if (accepted) "Onaylandı: $message" else "Reddedildi: $message")
            .apply()
        ackUri?.let { uri ->
            runCatching { Wearable.getDataClient(context.applicationContext).deleteDataItems(uri) }
                .onFailure { Log.w(TAG, "Could not consume ACK DataItem.", it) }
        }
        Log.i(TAG, "COMMAND_ACK id=$commandId accepted=$accepted message=$message")
        publishLocalState(context.applicationContext, force = true)
    }

    /** Executes one phone-owned command idempotently and returns its remembered result on replay. */
    @Synchronized
    fun dispatchPhoneCommand(
        context: Context,
        commandId: String,
        sessionId: String,
        command: String
    ): Pair<Boolean, String> {
        if (commandId.isBlank()) return false to "Komut kimliği eksik."
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(LAST_COMMAND_PREFIX + commandId, null)?.let { raw ->
            runCatching { JSONObject(raw) }.getOrNull()?.let {
                return it.optBoolean("accepted") to it.optString("message")
            }
        }
        val normalized = command.uppercase()
        if (normalized !in setOf("START", "PAUSE", "RESUME", "FINISH")) return false to "Bilinmeyen yürüyüş komutu."
        val store = WearWorkoutSessionStore(app)
        val current = store.read()
        val action = when (normalized) {
            "START" -> if (!current.active) WearWorkoutTrackingService.ACTION_START else null
            "PAUSE" -> if (current.active && !current.paused) WearWorkoutTrackingService.ACTION_PAUSE else null
            "RESUME" -> if (current.active && current.paused) WearWorkoutTrackingService.ACTION_RESUME else null
            "FINISH" -> if (current.active) WearWorkoutTrackingService.ACTION_FINISH else null
            else -> null
        }
        val validSession = normalized == "START" || sessionId.isBlank() ||
            sessionId == store.currentSessionId() || sessionId == current.remoteWorkout?.id
        if (!validSession) return false to "Yürüyüş oturumu artık etkin değil."
        if (action == null) {
            val alreadyInRequestedState = when (normalized) {
                "START" -> current.active
                "PAUSE" -> current.active && current.paused
                "RESUME" -> current.active && !current.paused
                "FINISH" -> !current.active
                else -> false
            }
            val result = alreadyInRequestedState to if (alreadyInRequestedState) "Komut zaten uygulanmış." else "Etkin yürüyüş yok."
            rememberCommandResult(prefs, commandId, result.first, result.second)
            return result
        }
        val accepted = runCatching {
            ContextCompat.startForegroundService(app, Intent(app, WearWorkoutTrackingService::class.java).setAction(action))
            true
        }.getOrDefault(false)
        val message = if (accepted) "Komut uygulamaya iletildi." else "Saat yürüyüş servisi başlatılamadı."
        rememberCommandResult(prefs, commandId, accepted, message)
        return accepted to message
    }

    private fun rememberCommandResult(
        prefs: android.content.SharedPreferences,
        commandId: String,
        accepted: Boolean,
        message: String
    ) {
        prefs.edit().putString(LAST_COMMAND_PREFIX + commandId,
            JSONObject().put("accepted", accepted).put("message", message).toString()).apply()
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

    /** Retransmit the same sample ID until the peer ACKs durable SQLite storage. */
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
                    TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }
            if (sent.isFailure) {
                Log.w(TAG, "STEP_SAMPLE_SEND_FAILED id=" + sampleId + " attempt=" + (attempt + 1), sent.exceptionOrNull())
            } else {
                Log.i(TAG, "STEP_SAMPLE_PUBLISHED id=" + sampleId + " source=watch attempt=" + (attempt + 1))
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

    private fun seedRecentLocalStepSamples(context: Context, store: WearLocalStore) {
        val prefs = context.getSharedPreferences(PREFS_STEP_OUTBOX, Context.MODE_PRIVATE)
        val since = System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L
        store.getStepSamples(DeviceSource.WATCH, since).forEach { sample ->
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
                dataMap.putString(SyncDataKeys.SOURCE, DeviceSource.WATCH.wireValue)
                dataMap.putBoolean("accepted", accepted)
                dataMap.putString("message", message)
                dataMap.putLong(SyncDataKeys.TS, now)
                dataMap.putLong(SyncDataKeys.REVISION, now)
            }.asPutDataRequest().setUrgent()
            val result = runCatching {
                Tasks.await(Wearable.getDataClient(app).putDataItem(request), TIMEOUT_SECONDS, TimeUnit.SECONDS)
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
        val nowPrefs = app.getSharedPreferences("adimrotam_watch_status_local", Context.MODE_PRIVATE)
        nowPrefs.edit().putLong("last_remote_sync", now).apply()
        if (accepted) {
            Log.i(TAG, "STEP_SAMPLE_ACK id=" + sampleId + " accepted=true")
        } else {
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

    private fun publishStepSummaryNow(context: Context) {
        val store = WearLocalStore(context)
        try {
            val day = LocalDate.now().toString()
            val steps = store.getLocalWatchStepsForDay(day)
            val now = nextRevision()
            val request = PutDataMapRequest.create(SyncPaths.STEP_SUMMARY_WATCH).apply {
                dataMap.putString(SyncDataKeys.ID, "watch:$day")
                dataMap.putString(SyncDataKeys.SOURCE, DeviceSource.WATCH.wireValue)
                dataMap.putString(SyncDataKeys.DAY_KEY, day)
                dataMap.putInt(SyncDataKeys.STEPS_TODAY, steps)
                dataMap.putInt(SyncDataKeys.STEP_COUNT, steps)
                dataMap.putLong(SyncDataKeys.TS, now)
                dataMap.putLong(SyncDataKeys.UPDATED_AT, now)
                dataMap.putLong(SyncDataKeys.REVISION, now)
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(context).putDataItem(request)
                .addOnSuccessListener { Log.i(TAG, "STEP_SUMMARY_PUBLISHED day=$day steps=$steps revision=$now") }
                .addOnFailureListener { Log.w(TAG, "Step summary remains local; transport failed.", it) }
        } finally { store.close() }
    }

    private fun publishGoalNow(context: Context, settings: DailyGoalSnapshot) {
        if (!settings.isValid()) return
        val rev = if (settings.updatedAtMillis > 0L) settings.updatedAtMillis else 1L
        val request = PutDataMapRequest.create(SyncPaths.DAILY_GOAL).apply {
            dataMap.putString(SyncDataKeys.ID, "goal:${settings.updatedBy.wireValue}:$rev")
            dataMap.putString(SyncDataKeys.SOURCE, settings.updatedBy.wireValue)
            dataMap.putInt(SyncDataKeys.DAILY_GOAL, settings.dailyGoal)
            dataMap.putLong(SyncDataKeys.UPDATED_AT, rev)
            dataMap.putLong(SyncDataKeys.TS, rev)
            dataMap.putLong(SyncDataKeys.REVISION, rev)
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(context).putDataItem(request)
            .addOnFailureListener { Log.w(TAG, "Goal remains local; Data Layer write failed.", it) }
            .addOnSuccessListener { Log.i(TAG, "GOAL_PUBLISHED source=${settings.updatedBy.wireValue} goal=${settings.dailyGoal} revision=$rev") }
    }

    private fun queueWalkState(context: Context, payload: JSONObject) {
        synchronized(stateLock) {
            pendingWalkState = JSONObject(payload.toString())
            if (!walkDrainScheduled) {
                walkDrainScheduled = true
                executor.schedule({ drainWalkState(context.applicationContext, 0) }, 75L, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun drainWalkState(context: Context, attempt: Int) {
        val payload = synchronized(stateLock) {
            val item = pendingWalkState
            pendingWalkState = null
            if (item == null) walkDrainScheduled = false
            item
        } ?: return
        val request = PutDataMapRequest.create(SyncPaths.WALK_STATE).apply {
            dataMap.putString(SyncDataKeys.ID, payload.optString(SyncDataKeys.ID))
            dataMap.putString(SyncDataKeys.SESSION_ID, payload.optString(SyncDataKeys.SESSION_ID, payload.optString(SyncDataKeys.ID)))
            dataMap.putString(SyncDataKeys.SOURCE, payload.optString(SyncDataKeys.SOURCE, DeviceSource.WATCH.wireValue))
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
        runCatching {
            Tasks.await(Wearable.getDataClient(context).putDataItem(request), TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }.onFailure { error ->
            Log.w(TAG, "Latest walk-state write failed.", error)
            if (attempt < retryDelays.size) {
                synchronized(stateLock) { if (pendingWalkState == null) pendingWalkState = payload }
                executor.schedule({ drainWalkState(context, attempt + 1) }, retryDelays[attempt], TimeUnit.MILLISECONDS)
                return
            }
        }.onSuccess {
            Log.i(TAG, "WALK_STATE_PUBLISHED id=${payload.optString(SyncDataKeys.ID)} revision=${payload.optLong(SyncDataKeys.REVISION)}")
        }
        synchronized(stateLock) {
            if (pendingWalkState != null) executor.schedule({ drainWalkState(context, 0) }, 40L, TimeUnit.MILLISECONDS)
            else walkDrainScheduled = false
        }
    }

    private fun recordPayload(record: SharedWorkoutRecord, owner: DeviceSource): JSONObject = JSONObject()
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

    fun publishLinkStatus(context: Context, connected: Boolean, reason: String = "heartbeat") {
        executor.execute { publishLink(context.applicationContext, connected, reason) }
    }

    private fun publishLink(context: Context, connected: Boolean, reason: String) {
        val now = nextRevision()
        val request = PutDataMapRequest.create(SyncPaths.LINK_WATCH).apply {
            dataMap.putString(SyncDataKeys.ID, "watch-link")
            dataMap.putString(SyncDataKeys.SOURCE, DeviceSource.WATCH.wireValue)
            dataMap.putBoolean(SyncDataKeys.CONNECTED, connected)
            dataMap.putString("reason", reason)
            dataMap.putLong(SyncDataKeys.TS, now)
            dataMap.putLong(SyncDataKeys.REVISION, now)
            dataMap.putLong(SyncDataKeys.WATCH_STATUS_PUBLISHED_AT, now)
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(context).putDataItem(request)
            .addOnFailureListener { Log.w(TAG, "Watch link snapshot failed.", it) }
    }

    fun sendPong(context: Context, payload: ByteArray, receiverNodeId: String?) {
        val app = context.applicationContext
        executor.execute {
            runCatching {
                val raw = String(payload, StandardCharsets.UTF_8)
                val json = runCatching { JSONObject(raw) }.getOrElse {
                    JSONObject().put("sent_at", raw.toLongOrNull() ?: 0L)
                }
                val now = System.currentTimeMillis()
                json.put(SyncDataKeys.SOURCE, DeviceSource.WATCH.wireValue)
                json.put("reply_to", json.optString(SyncDataKeys.ID))
                if (json.optLong("sent_at", 0L) <= 0L) json.put("sent_at", json.optLong(SyncDataKeys.TS, now))
                json.put(SyncDataKeys.TS, now)
                json.put(SyncDataKeys.REVISION, nextRevision())
                val nodes = Tasks.await(Wearable.getNodeClient(app).connectedNodes, TIMEOUT_SECONDS, TimeUnit.SECONDS)
                nodes.filter { receiverNodeId.isNullOrBlank() || it.id == receiverNodeId }.forEach {
                    Wearable.getMessageClient(app).sendMessage(it.id, SyncPaths.PONG, json.toString().toByteArray(StandardCharsets.UTF_8))
                }
                publishLocalState(app, force = true)
            }.onFailure { Log.w(TAG, "PING reply failed.", it) }
        }
    }

    private fun nextRevision(): Long {
        while (true) {
            val old = revision.get()
            val next = maxOf(System.currentTimeMillis(), old + 1L)
            if (revision.compareAndSet(old, next)) return next
        }
    }
}
