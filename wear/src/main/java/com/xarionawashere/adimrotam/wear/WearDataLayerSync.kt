package com.xarionawashere.adimrotam.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Watch side of Wear Data Layer synchronization. Samples remain in local SQLite if disconnected. */
internal object WearDataLayerSync {
    private const val TAG = "AdimRotamSync"
    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "AdimRotam-DataLayer").apply { isDaemon = true }
    }
    private val replayedLocalState = AtomicBoolean(false)
    private val lastForcedReplayAt = AtomicLong(0L)
    private val retryDelaysMillis = longArrayOf(1_000L, 5_000L, 15_000L, 30_000L)
    private const val FORCED_REPLAY_COOLDOWN_MILLIS = 60_000L

    fun publishStepSample(context: Context, sample: StepSampleWindow) {
        val appContext = context.applicationContext
        executor.execute {
            publishStepSampleNow(appContext, sample)
            runCatching {
                val store = WearLocalStore(appContext)
                try { WearDeviceStatusReporter.publish(appContext, store) } finally { store.close() }
            }.onFailure { Log.w(TAG, "Could not publish the watch health snapshot.", it) }
        }
    }

    fun publishSettings(context: Context, settings: SharedSettings) {
        if (!settings.isValid()) return
        executor.execute { publishSettingsNow(context.applicationContext, settings) }
    }

    fun publishWorkoutRecord(context: Context, record: SharedWorkoutRecord) {
        if (!record.isValid() || record.source != DeviceSource.WATCH ||
            record.status != "COMPLETED" || record.endedAtMillis == null
        ) return
        executor.execute { publishWorkoutRecordNow(context.applicationContext, record) }
    }

    fun publishLocalState(context: Context, force: Boolean = false) {
        if (force) {
            if (!shouldStartForcedReplay()) return
            replayedLocalState.set(true)
        } else if (!replayedLocalState.compareAndSet(false, true)) {
            return
        }
        val appContext = context.applicationContext
        executor.execute {
            val store = WearLocalStore(appContext)
            try {
                // The receiver ignores exact duplicate IDs, so replaying retained samples is idempotent.
                val since = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30)
                store.getStepSamples(DeviceSource.WATCH, since).forEach {
                    publishStepSampleNow(appContext, it)
                }
                store.getWorkoutRecords().forEach {
                    publishWorkoutRecordNow(appContext, it)
                }
                publishSettingsNow(appContext, store.getSharedSettings())
            } catch (error: Exception) {
                Log.w(TAG, "Could not replay watch data to the paired phone.", error)
                replayedLocalState.set(false)
            } finally {
                store.close()
            }
        }
    }

    private fun shouldStartForcedReplay(): Boolean {
        while (true) {
            val now = System.currentTimeMillis()
            val previous = lastForcedReplayAt.get()
            if (now - previous < FORCED_REPLAY_COOLDOWN_MILLIS) return false
            if (lastForcedReplayAt.compareAndSet(previous, now)) return true
        }
    }

    private fun publishStepSampleNow(
        context: Context,
        sample: StepSampleWindow,
        attempt: Int = 0
    ) {
        val request = PutDataMapRequest.create(SyncPaths.STEP_SAMPLE_PREFIX + sample.id).apply {
            dataMap.putString(SyncDataKeys.ID, sample.id)
            dataMap.putString(SyncDataKeys.SOURCE, sample.deviceSource.wireValue)
            dataMap.putLong(SyncDataKeys.START_TIME, sample.startTimeMillis)
            dataMap.putLong(SyncDataKeys.END_TIME, sample.endTimeMillis)
            dataMap.putInt(SyncDataKeys.STEP_COUNT, sample.stepCount)
            dataMap.putLong(SyncDataKeys.UPDATED_AT, sample.updatedAtMillis)
            // Force a DataItem change on replay even if the receiver previously ignored this sample.
            dataMap.putLong("transfer_revision", System.currentTimeMillis())
            dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, sample.watchOnBody != null)
            dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY, sample.watchOnBody == true)
        }.asPutDataRequest().setUrgent()

        runCatching {
            Wearable.getDataClient(context).putDataItem(request)
                .addOnFailureListener { error -> scheduleStepSampleRetry(context, sample, attempt, error) }
        }.onFailure { error ->
            scheduleStepSampleRetry(context, sample, attempt, error)
        }
    }

    private fun scheduleStepSampleRetry(
        context: Context,
        sample: StepSampleWindow,
        attempt: Int,
        error: Throwable
    ) {
        if (attempt >= retryDelaysMillis.size) {
            replayedLocalState.set(false)
            Log.w(TAG, "Step transfer failed after retries; local interval remains in SQLite.", error)
            return
        }
        executor.schedule({
            publishStepSampleNow(context.applicationContext, sample, attempt + 1)
        }, retryDelaysMillis[attempt], TimeUnit.MILLISECONDS)
    }

    private fun publishWorkoutRecordNow(
        context: Context,
        record: SharedWorkoutRecord,
        attempt: Int = 0
    ) {
        val endedAt = record.endedAtMillis ?: return
        val request = PutDataMapRequest.create(SyncPaths.WORKOUT_PREFIX + record.id).apply {
            dataMap.putString(SyncDataKeys.ID, record.id)
            dataMap.putString(SyncDataKeys.SOURCE, record.source.wireValue)
            dataMap.putLong(SyncDataKeys.START_TIME, record.startedAtMillis)
            dataMap.putLong(SyncDataKeys.END_TIME, endedAt)
            dataMap.putLong(SyncDataKeys.DURATION_SECONDS, record.durationSeconds)
            dataMap.putDouble(SyncDataKeys.DISTANCE_METERS, record.distanceMeters)
            dataMap.putInt(SyncDataKeys.STEP_COUNT, record.steps)
            dataMap.putInt(SyncDataKeys.CALORIES, record.calories)
            dataMap.putString(SyncDataKeys.STATUS, record.status)
            dataMap.putLong(SyncDataKeys.UPDATED_AT, record.updatedAtMillis)
            // Force a new DataItem revision on replay if the first delivery was not processed.
            dataMap.putLong("transfer_revision", System.currentTimeMillis())
        }.asPutDataRequest().setUrgent()

        runCatching {
            Wearable.getDataClient(context).putDataItem(request)
                .addOnFailureListener { error -> scheduleWorkoutRecordRetry(context, record, attempt, error) }
        }.onFailure { error ->
            scheduleWorkoutRecordRetry(context, record, attempt, error)
        }
    }

    private fun scheduleWorkoutRecordRetry(
        context: Context,
        record: SharedWorkoutRecord,
        attempt: Int,
        error: Throwable
    ) {
        if (attempt >= retryDelaysMillis.size) {
            replayedLocalState.set(false)
            Log.w(TAG, "Workout summary transfer failed; the record remains in the local outbox.", error)
            return
        }
        executor.schedule({
            publishWorkoutRecordNow(context.applicationContext, record, attempt + 1)
        }, retryDelaysMillis[attempt], TimeUnit.MILLISECONDS)
    }

    private fun publishSettingsNow(
        context: Context,
        settings: SharedSettings,
        attempt: Int = 0
    ) {
        if (!settings.isValid()) return
        val path = SyncPaths.DAILY_GOAL_PREFIX + settings.updatedAtMillis + "-" + settings.updatedBy.wireValue
        val request = PutDataMapRequest.create(path).apply {
            dataMap.putInt(SyncDataKeys.DAILY_GOAL, settings.dailyGoal)
            dataMap.putLong(SyncDataKeys.UPDATED_AT, settings.updatedAtMillis)
            dataMap.putString(SyncDataKeys.UPDATED_BY, settings.updatedBy.wireValue)
        }.asPutDataRequest().setUrgent()

        runCatching {
            Wearable.getDataClient(context).putDataItem(request)
                .addOnFailureListener { error -> scheduleSettingsRetry(context, settings, attempt, error) }
        }.onFailure { error ->
            scheduleSettingsRetry(context, settings, attempt, error)
        }
    }

    private fun scheduleSettingsRetry(
        context: Context,
        settings: SharedSettings,
        attempt: Int,
        error: Throwable
    ) {
        if (attempt >= retryDelaysMillis.size) {
            replayedLocalState.set(false)
            Log.w(TAG, "Goal transfer failed after retries; local setting remains in SQLite.", error)
            return
        }
        executor.schedule({
            publishSettingsNow(context.applicationContext, settings, attempt + 1)
        }, retryDelaysMillis[attempt], TimeUnit.MILLISECONDS)
    }
}
