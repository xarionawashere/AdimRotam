package com.xarionawashere.adimrotam.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Wear-side transport. Domain data is committed to local SQLite first, then a durable outbox
 * writes DataItems sequentially. Each item stays pending until the phone confirms local application.
 */
internal object WearDataLayerSync {
    private const val TAG = "AdimRotamSync"
    private const val TASK_TIMEOUT_SECONDS = 12L
    private const val OUTBOX_BATCH_SIZE = 8
    private const val NORMAL_RETRY_MILLIS = 30_000L
    private object WearSyncCommandPolicy {
        val retryDelaysMillis = longArrayOf(1_000L, 5_000L, 15_000L, 30_000L)
    }

    private const val KIND_STEP = "step_sample"
    private const val KIND_GOAL = "daily_goal"
    private const val KIND_WORKOUT = "workout"

    private val executor = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "AdimRotam-WearSync").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }

    private val drainScheduled = AtomicBoolean(false)
    @Volatile private var cachedLocalNodeId: String? = null

    fun publishStepSample(context: Context, sample: StepSampleWindow) {
        if (!sample.isValid() || sample.deviceSource != DeviceSource.WATCH) return
        withStore(context, "queue watch step sample") { app, store ->
            store.enqueueSyncItem(sample.id, KIND_STEP, sample.toPayload().toString())
            WearDeviceStatusReporter.publish(app, store)
        }
    }

    fun publishSettings(context: Context, settings: SharedSettings) {
        if (!settings.isValid() || settings.updatedBy != DeviceSource.WATCH) return
        withStore(context, "queue watch daily goal") { _, store ->
            store.enqueueSyncItem(settings.syncId(), KIND_GOAL, settings.toPayload().toString())
        }
    }

    fun publishWorkoutRecord(context: Context, record: SharedWorkoutRecord) {
        if (!record.isValid() || record.source != DeviceSource.WATCH ||
            record.status != "COMPLETED" || record.endedAtMillis == null
        ) return
        withStore(context, "queue completed watch workout") { _, store ->
            store.addWorkoutRecord(record)
            store.enqueueSyncItem(record.syncId(), KIND_WORKOUT, record.toPayload().toString())
        }
    }

    /** Low-latency snapshot for the phone's active-workout screen; final records still use ACKed outbox. */
    fun publishLiveWorkoutRecord(context: Context, record: SharedWorkoutRecord) {
        if (!record.isValid() || record.source != DeviceSource.WATCH || record.status != "IN_PROGRESS") return
        val app = context.applicationContext
        executor.execute {
            runCatching {
                val localNodeId = resolveLocalNodeId(app)
                val path = SyncPaths.WORKOUT_PREFIX + record.id
                val request = PutDataMapRequest.create(path).apply {
                    dataMap.putString(SyncDataKeys.ID, record.id)
                    dataMap.putString(SyncDataKeys.SOURCE, record.source.wireValue)
                    dataMap.putLong(SyncDataKeys.START_TIME, record.startedAtMillis)
                    dataMap.putLong(SyncDataKeys.END_TIME, 0L)
                    dataMap.putLong(SyncDataKeys.DURATION_SECONDS, record.durationSeconds)
                    dataMap.putDouble(SyncDataKeys.DISTANCE_METERS, record.distanceMeters)
                    dataMap.putInt(SyncDataKeys.STEP_COUNT, record.steps)
                    dataMap.putInt(SyncDataKeys.CALORIES, record.calories)
                    dataMap.putString(SyncDataKeys.STATUS, record.status)
                    dataMap.putBoolean(SyncDataKeys.PAUSED, record.paused)
                    dataMap.putLong(SyncDataKeys.UPDATED_AT, record.updatedAtMillis)
                    dataMap.putString(SyncDataKeys.SYNC_ID, record.syncId())
                    dataMap.putString(SyncDataKeys.ORIGIN_NODE_ID, localNodeId.orEmpty())
                    dataMap.putLong(SyncDataKeys.TRANSFER_REVISION, System.currentTimeMillis())
                }.asPutDataRequest().setUrgent()
                Tasks.await(Wearable.getDataClient(app).putDataItem(request), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }.onFailure { Log.w(TAG, "Live workout update could not reach phone; next update or final outbox record will retry.", it) }
        }
    }

    /**
     * Garajım-inspired reconnect replay: every explicit resume/reconnect re-enqueues retained
     * local truth. SQLite uniqueness and phone-side idempotency make replay safe; a time-based
     * cooldown must never suppress recovery after a missed transfer or process restart.
     */
    fun publishLocalState(context: Context, force: Boolean = false) {
        withStore(context, if (force) "forced reconnect replay" else "local state replay") { app, store ->
            if (force) {
                store.resetPendingSyncAttempts()
                Log.i(TAG, "DL_REPLAY_RESET_BACKOFF pending=" + store.pendingSyncCount())
            }
            val since = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30)
            val samples = store.getStepSamples(DeviceSource.WATCH, since)
            val workouts = store.getWorkoutRecords()
            var queuedSamples = 0
            var queuedWorkouts = 0
            samples.forEach { sample ->
                if (store.enqueueSyncItem(sample.id, KIND_STEP, sample.toPayload().toString())) {
                    queuedSamples++
                }
            }
            workouts.forEach { record ->
                if (store.enqueueSyncItem(record.syncId(), KIND_WORKOUT, record.toPayload().toString())) {
                    queuedWorkouts++
                }
            }
            val settings = store.getSharedSettings()
            val queuedGoal = settings.isValid() && settings.updatedBy == DeviceSource.WATCH &&
                store.enqueueSyncItem(settings.syncId(), KIND_GOAL, settings.toPayload().toString())
            Log.i(
                TAG,
                "DL_REPLAY force=$force samples=${samples.size} newlyQueuedSamples=$queuedSamples " +
                    "workouts=${workouts.size} newlyQueuedWorkouts=$queuedWorkouts goalQueued=$queuedGoal " +
                    "pending=${store.pendingSyncCount()}"
            )
            WearDeviceStatusReporter.publish(app, store)
        }
    }

    /**
     * Flushes a bounded batch on the same serial executor as normal sends. WorkManager calls this
     * so a process death does not erase the retry schedule; false means the durable queue remains.
     */
    /**
     * Flushes one bounded batch on the serialized sender executor. Null means the queue is empty;
     * a non-null value is the delay until another persistent attempt should be scheduled.
     */
    fun flushPendingFromWorker(context: Context): Long? {
        val app = context.applicationContext
        val completion = CompletableFuture<Long?>()
        executor.execute {
            val store = WearLocalStore(app)
            try {
                drainOutbox(app, store)
                val now = System.currentTimeMillis()
                val nextDelay = store.getPendingSyncItems(OUTBOX_BATCH_SIZE)
                    .minOfOrNull {
                        WearSyncDeliveryPolicy.remainingDelayMillis(
                            it.attemptCount, it.lastAttemptAtMillis, now
                        )
                    }
                completion.complete(nextDelay?.coerceAtLeast(1_000L))
            } catch (error: Exception) {
                Log.w(TAG, "Persistent outbox worker could not flush the queue.", error)
                completion.complete(NORMAL_RETRY_MILLIS)
            } finally {
                store.close()
            }
        }
        return try {
            completion.get(3L, TimeUnit.MINUTES)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            NORMAL_RETRY_MILLIS
        } catch (error: Exception) {
            Log.w(TAG, "Persistent outbox worker timed out; queued records are retained.", error)
            NORMAL_RETRY_MILLIS
        }
    }

    /** Sends a stable, bounded-retry command to the phone-owned live session shown on the watch. */
    fun sendWorkoutCommand(context: Context, sessionId: String, command: String) {
        if (sessionId.isBlank() || command !in setOf("PAUSE", "RESUME", "FINISH")) return
        val app = context.applicationContext
        val commandId = java.util.UUID.randomUUID().toString()
        val payload = JSONObject()
            .put(SyncDataKeys.SESSION_ID, sessionId)
            .put(SyncDataKeys.COMMAND, command)
            .put(SyncDataKeys.COMMAND_ID, commandId)
            .toString().toByteArray(Charsets.UTF_8)
        executor.execute { sendWorkoutCommandAttempt(app, sessionId, command, commandId, payload, 0) }
    }

    private fun sendWorkoutCommandAttempt(
        context: Context,
        sessionId: String,
        command: String,
        commandId: String,
        payload: ByteArray,
        attempt: Int
    ) {
        runCatching {
            val nodes = Tasks.await(
                Wearable.getNodeClient(context).connectedNodes,
                TASK_TIMEOUT_SECONDS,
                TimeUnit.SECONDS
            )
            check(nodes.isNotEmpty()) { "Telefon bağlı değil." }
            nodes.forEach { node ->
                Tasks.await(
                    Wearable.getMessageClient(context).sendMessage(
                        node.id, SyncPaths.WORKOUT_COMMAND, payload
                    ),
                    TASK_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
                )
            }
        }.onFailure { error ->
            if (attempt < WearSyncCommandPolicy.retryDelaysMillis.size) {
                executor.schedule({
                    sendWorkoutCommandAttempt(
                        context.applicationContext, sessionId, command, commandId, payload, attempt + 1
                    )
                }, WearSyncCommandPolicy.retryDelaysMillis[attempt], TimeUnit.MILLISECONDS)
            } else {
                Log.w(TAG, "Command $commandId ($command) failed for $sessionId after retries.", error)
            }
        }
    }

    /**
     * ACKs can arrive over MessageClient (fast path) or as a durable DataItem (recovery path).
     * When a durable ACK URI is supplied, delete that DataItem only after the SQLite outbox
     * update has been queued on the same serial executor.
     */
    fun acknowledgeSyncItem(context: Context, syncId: String, durableAckUri: android.net.Uri? = null) {
        if (syncId.isBlank()) return
        withStore(context, "acknowledge phone-applied item") { app, store ->
            store.acknowledgeSyncItem(syncId)
            if (durableAckUri != null) {
                Wearable.getDataClient(app).deleteDataItems(durableAckUri)
                    .addOnFailureListener { error ->
                        Log.w(TAG, "Could not delete consumed durable ACK item for $syncId.", error)
                    }
            }
        }
    }

    private fun withStore(
        context: Context,
        operation: String,
        action: (Context, WearLocalStore) -> Unit
    ) {
        val app = context.applicationContext
        executor.execute {
            val store = WearLocalStore(app)
            try {
                action(app, store)
                drainOutbox(app, store)
                if (store.pendingSyncCount() > 0) {
                    runCatching { WearOutboxWorker.enqueue(app) }
                        .onFailure { Log.w(TAG, "Could not schedule persistent outbox work.", it) }
                }
            } catch (error: Exception) {
                Log.w(TAG, "Wear sync operation failed: $operation", error)
                scheduleDrain(app, NORMAL_RETRY_MILLIS)
            } finally {
                store.close()
            }
        }
    }

    private fun drainOutbox(context: Context, store: WearLocalStore) {
        val batch = store.getPendingSyncItems(OUTBOX_BATCH_SIZE)
        if (batch.isEmpty()) return
        for (item in batch) {
            val now = System.currentTimeMillis()
            val waitMillis = WearSyncDeliveryPolicy.remainingDelayMillis(
                item.attemptCount, item.lastAttemptAtMillis, now
            )
            if (waitMillis > 0L) continue
            try {
                putPendingItem(context, item)
                Log.i(TAG, "DL_SEND_OK kind=${item.kind} syncId=${item.id}; DataClient putDataItem completed, waiting for phone ACK.")
            } catch (error: Exception) {
                Log.w(TAG, "DataItem send failed; item remains queued (${item.id}).", error)
            } finally {
                runCatching { store.markSyncItemAttempted(item.id) }
                    .onFailure { Log.w(TAG, "Could not persist retry count for ${item.id}.", it) }
            }
        }

        if (store.pendingSyncCount() > 0) {
            val now = System.currentTimeMillis()
            val nextDelay = store.getPendingSyncItems(OUTBOX_BATCH_SIZE)
                .minOfOrNull {
                    WearSyncDeliveryPolicy.remainingDelayMillis(
                        it.attemptCount, it.lastAttemptAtMillis, now
                    )
                } ?: NORMAL_RETRY_MILLIS
            scheduleDrain(context, nextDelay.coerceAtLeast(1_000L))
        }
    }

    private fun scheduleDrain(context: Context, delayMillis: Long) {
        if (!drainScheduled.compareAndSet(false, true)) return
        val app = context.applicationContext
        executor.schedule({
            drainScheduled.set(false)
            val store = WearLocalStore(app)
            try {
                drainOutbox(app, store)
            } catch (error: Exception) {
                Log.w(TAG, "Scheduled Wear outbox retry failed.", error)
                scheduleDrain(app, NORMAL_RETRY_MILLIS)
            } finally {
                store.close()
            }
        }, delayMillis.coerceAtLeast(1_000L), TimeUnit.MILLISECONDS)
    }

    private fun putPendingItem(context: Context, item: PendingSyncItem) {
        val payload = JSONObject(item.payloadJson)
        // A successful DataClient write only proves local acceptance. Require a live paired node
        // before treating this attempt as a real transport attempt; the SQLite outbox remains the
        // source of truth and retries when the phone is reachable again.
        val nodes = Tasks.await(
            Wearable.getNodeClient(context).connectedNodes,
            TASK_TIMEOUT_SECONDS,
            TimeUnit.SECONDS
        )
        if (nodes.isEmpty()) {
            Log.w(TAG, "DL_WAIT_NO_CONNECTED_NODE kind=${item.kind} syncId=${item.id}; item retained in local outbox.")
            error("No connected phone/Wear node; retaining ${item.id} in the durable outbox.")
        }
        Log.i(TAG, "DL_TRANSPORT_READY kind=${item.kind} syncId=${item.id} nodes=${nodes.joinToString { it.displayName }}")
        val localNodeId = resolveLocalNodeId(context)
        val request = when (item.kind) {
            KIND_STEP -> {
                val path = SyncPaths.STEP_SAMPLE_PREFIX + payload.getString(SyncDataKeys.ID)
                PutDataMapRequest.create(path).apply {
                    dataMap.putString(SyncDataKeys.ID, payload.getString(SyncDataKeys.ID))
                    dataMap.putString(SyncDataKeys.SOURCE, payload.getString(SyncDataKeys.SOURCE))
                    dataMap.putLong(SyncDataKeys.START_TIME, payload.getLong(SyncDataKeys.START_TIME))
                    dataMap.putLong(SyncDataKeys.END_TIME, payload.getLong(SyncDataKeys.END_TIME))
                    dataMap.putInt(SyncDataKeys.STEP_COUNT, payload.getInt(SyncDataKeys.STEP_COUNT))
                    dataMap.putLong(SyncDataKeys.UPDATED_AT, payload.getLong(SyncDataKeys.UPDATED_AT))
                    dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN,
                        payload.optBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, false))
                    dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY,
                        payload.optBoolean(SyncDataKeys.WATCH_ON_BODY, false))
                    attachEnvelope(item, localNodeId)
                }.asPutDataRequest().setUrgent()
            }
            KIND_GOAL -> {
                val goalTime = payload.getLong(SyncDataKeys.UPDATED_AT)
                val source = payload.getString(SyncDataKeys.UPDATED_BY)
                val path = SyncPaths.DAILY_GOAL_PREFIX + goalTime + "-" + source
                PutDataMapRequest.create(path).apply {
                    dataMap.putString(SyncDataKeys.ID, "goal:" + goalTime + ":" + source)
                    dataMap.putInt(SyncDataKeys.DAILY_GOAL, payload.getInt(SyncDataKeys.DAILY_GOAL))
                    dataMap.putLong(SyncDataKeys.UPDATED_AT, goalTime)
                    dataMap.putString(SyncDataKeys.UPDATED_BY, source)
                    dataMap.putBoolean(SyncDataKeys.AUTO_WALK_ENABLED,
                        payload.optBoolean(SyncDataKeys.AUTO_WALK_ENABLED, false))
                    dataMap.putBoolean(SyncDataKeys.VOICE_COACH_ENABLED,
                        payload.optBoolean(SyncDataKeys.VOICE_COACH_ENABLED, false))
                    dataMap.putInt(SyncDataKeys.PROFILE_AGE,
                        payload.optInt(SyncDataKeys.PROFILE_AGE, 0))
                    attachEnvelope(item, localNodeId)
                }.asPutDataRequest().setUrgent()
            }
            KIND_WORKOUT -> {
                val workoutId = payload.getString(SyncDataKeys.ID)
                val path = SyncPaths.WORKOUT_PREFIX + workoutId
                PutDataMapRequest.create(path).apply {
                    dataMap.putString(SyncDataKeys.ID, workoutId)
                    dataMap.putString(SyncDataKeys.SOURCE, payload.getString(SyncDataKeys.SOURCE))
                    dataMap.putLong(SyncDataKeys.START_TIME, payload.getLong(SyncDataKeys.START_TIME))
                    dataMap.putLong(SyncDataKeys.END_TIME, payload.getLong(SyncDataKeys.END_TIME))
                    dataMap.putLong(SyncDataKeys.DURATION_SECONDS, payload.getLong(SyncDataKeys.DURATION_SECONDS))
                    dataMap.putDouble(SyncDataKeys.DISTANCE_METERS, payload.getDouble(SyncDataKeys.DISTANCE_METERS))
                    dataMap.putInt(SyncDataKeys.STEP_COUNT, payload.getInt(SyncDataKeys.STEP_COUNT))
                    dataMap.putInt(SyncDataKeys.CALORIES, payload.getInt(SyncDataKeys.CALORIES))
                    dataMap.putString(SyncDataKeys.STATUS, payload.getString(SyncDataKeys.STATUS))
                    dataMap.putBoolean(SyncDataKeys.PAUSED,
                        payload.optBoolean(SyncDataKeys.PAUSED, false))
                    dataMap.putLong(SyncDataKeys.UPDATED_AT, payload.getLong(SyncDataKeys.UPDATED_AT))
                    attachEnvelope(item, localNodeId)
                }.asPutDataRequest().setUrgent()
            }
            else -> error("Unsupported Wear outbox kind: ${item.kind}")
        }
        val result = Tasks.await(Wearable.getDataClient(context).putDataItem(request), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        Log.i(TAG, "DL_DATAITEM_PUT_OK kind=${item.kind} path=${request.uri.path} syncId=${item.id} uri=${result.uri}")
    }

    private fun PutDataMapRequest.attachEnvelope(item: PendingSyncItem, localNodeId: String?) {
        dataMap.putString(SyncDataKeys.SYNC_ID, item.id)
        dataMap.putString(SyncDataKeys.ORIGIN_NODE_ID, localNodeId.orEmpty())
        dataMap.putLong(SyncDataKeys.TRANSFER_REVISION, System.currentTimeMillis())
    }

    private fun resolveLocalNodeId(context: Context): String? {
        cachedLocalNodeId?.let { return it }
        return runCatching {
            Tasks.await(Wearable.getNodeClient(context).localNode, TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .id.also { cachedLocalNodeId = it }
        }.onFailure {
            Log.w(TAG, "Could not resolve local Wear node ID; receiver will use DataItem URI host.", it)
        }.getOrNull()
    }

    private fun StepSampleWindow.toPayload(): JSONObject = JSONObject()
        .put(SyncDataKeys.ID, id)
        .put(SyncDataKeys.SOURCE, deviceSource.wireValue)
        .put(SyncDataKeys.START_TIME, startTimeMillis)
        .put(SyncDataKeys.END_TIME, endTimeMillis)
        .put(SyncDataKeys.STEP_COUNT, stepCount)
        .put(SyncDataKeys.UPDATED_AT, updatedAtMillis)
        .put(SyncDataKeys.WATCH_ON_BODY_KNOWN, watchOnBody != null)
        .put(SyncDataKeys.WATCH_ON_BODY, watchOnBody == true)

    private fun SharedSettings.toPayload(): JSONObject = JSONObject()
        .put(SyncDataKeys.DAILY_GOAL, dailyGoal)
        .put(SyncDataKeys.UPDATED_AT, updatedAtMillis)
        .put(SyncDataKeys.UPDATED_BY, updatedBy.wireValue)
        .put(SyncDataKeys.AUTO_WALK_ENABLED, autoWalkEnabled)
        .put(SyncDataKeys.VOICE_COACH_ENABLED, voiceCoachEnabled)
        .put(SyncDataKeys.PROFILE_AGE, profileAge)

    private fun SharedSettings.syncId(): String = "goal:$updatedAtMillis:${updatedBy.wireValue}"

    private fun SharedWorkoutRecord.toPayload(): JSONObject = JSONObject()
        .put(SyncDataKeys.ID, id)
        .put(SyncDataKeys.SOURCE, source.wireValue)
        .put(SyncDataKeys.START_TIME, startedAtMillis)
        .put(SyncDataKeys.END_TIME, endedAtMillis ?: 0L)
        .put(SyncDataKeys.DURATION_SECONDS, durationSeconds)
        .put(SyncDataKeys.DISTANCE_METERS, distanceMeters)
        .put(SyncDataKeys.STEP_COUNT, steps)
        .put(SyncDataKeys.CALORIES, calories)
        .put(SyncDataKeys.STATUS, status)
        .put(SyncDataKeys.PAUSED, paused)
        .put(SyncDataKeys.UPDATED_AT, updatedAtMillis)

    private fun SharedWorkoutRecord.syncId(): String = "workout:$id"
}
