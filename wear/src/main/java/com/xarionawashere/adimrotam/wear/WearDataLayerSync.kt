package com.xarionawashere.adimrotam.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Watch side of Wear Data Layer synchronization. Samples remain in local SQLite if disconnected. */
internal object WearDataLayerSync {
    private const val TAG = "AdimRotamSync"
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "AdimRotam-DataLayer").apply { isDaemon = true }
    }
    private val replayedLocalState = AtomicBoolean(false)
    private val lastForcedReplayAt = AtomicLong(0L)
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
                val since = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30)
                store.getStepSamples(DeviceSource.WATCH, since).forEach { publishStepSampleNow(appContext, it) }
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

    private fun publishStepSampleNow(context: Context, sample: StepSampleWindow) {
        val request = PutDataMapRequest.create(SyncPaths.STEP_SAMPLE_PREFIX + sample.id).apply {
            dataMap.putString(SyncDataKeys.ID, sample.id)
            dataMap.putString(SyncDataKeys.SOURCE, sample.deviceSource.wireValue)
            dataMap.putLong(SyncDataKeys.START_TIME, sample.startTimeMillis)
            dataMap.putLong(SyncDataKeys.END_TIME, sample.endTimeMillis)
            dataMap.putInt(SyncDataKeys.STEP_COUNT, sample.stepCount)
            dataMap.putLong(SyncDataKeys.UPDATED_AT, sample.updatedAtMillis)
            // A replay changes this transport-only revision so the receiver gets another event
            // even if it previously rejected the same stable sample ID.
            dataMap.putLong("transfer_revision", System.currentTimeMillis())
            dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, sample.watchOnBody != null)
            dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY, sample.watchOnBody == true)
        }.asPutDataRequest().setUrgent()
        runCatching {
            Wearable.getDataClient(context).putDataItem(request)
                .addOnFailureListener {
                    replayedLocalState.set(false)
                    Log.w(TAG, "Step transfer failed; local interval retained.", it)
                }
        }.onFailure {
            replayedLocalState.set(false)
            Log.w(TAG, "Wear Data Layer is unavailable.", it)
        }
    }

    private fun publishSettingsNow(context: Context, settings: SharedSettings) {
        if (!settings.isValid()) return
        val path = SyncPaths.DAILY_GOAL_PREFIX + settings.updatedAtMillis + "-" + settings.updatedBy.wireValue
        val request = PutDataMapRequest.create(path).apply {
            dataMap.putInt(SyncDataKeys.DAILY_GOAL, settings.dailyGoal)
            dataMap.putLong(SyncDataKeys.UPDATED_AT, settings.updatedAtMillis)
            dataMap.putString(SyncDataKeys.UPDATED_BY, settings.updatedBy.wireValue)
        }.asPutDataRequest().setUrgent()
        runCatching {
            Wearable.getDataClient(context).putDataItem(request)
                .addOnFailureListener {
                    replayedLocalState.set(false)
                    Log.w(TAG, "Goal transfer failed; local goal retained.", it)
                }
        }.onFailure {
            replayedLocalState.set(false)
            Log.w(TAG, "Wear Data Layer is unavailable.", it)
        }
    }
}
