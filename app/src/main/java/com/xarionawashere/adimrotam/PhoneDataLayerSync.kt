package com.xarionawashere.adimrotam

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.xarionawashere.adimrotam.data.local.LocalFitnessStore
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Phone side of Wear Data Layer synchronization. No custom socket, server, or account code. */
internal object PhoneDataLayerSync {
    private const val TAG = "AdimRotamSync"
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "AdimRotam-DataLayer").apply { isDaemon = true }
    }
    private val replayedLocalState = AtomicBoolean(false)

    fun publishStepSample(context: Context, sample: StepSampleWindow) {
        executor.execute { publishStepSampleNow(context.applicationContext, sample) }
    }

    fun publishSettings(context: Context, settings: SharedSettings) {
        if (!settings.isValid()) return
        executor.execute { publishSettingsNow(context.applicationContext, settings) }
    }

    fun publishLocalState(context: Context) {
        if (!replayedLocalState.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        executor.execute {
            val store = LocalFitnessStore(appContext)
            try {
                val since = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30)
                store.getStepSamples(DeviceSource.PHONE, since).forEach { publishStepSampleNow(appContext, it) }
                publishSettingsNow(appContext, store.getDailyGoalSettings())
            } catch (error: Exception) {
                Log.w(TAG, "Could not replay local phone data to the paired watch.", error)
                replayedLocalState.set(false)
            } finally {
                store.close()
            }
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
            dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, sample.watchOnBody != null)
            dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY, sample.watchOnBody == true)
        }.asPutDataRequest().setUrgent()
        runCatching {
            Wearable.getDataClient(context).putDataItem(request)
                .addOnFailureListener {
                    PhoneWatchStatusRepository.recordSyncError(context, "Adım örneği aktarımı başarısız: ${it.message}")
                    Log.w(TAG, "Step transfer failed; local data is retained.", it)
                }
        }.onFailure {
            PhoneWatchStatusRepository.recordSyncError(context, "Wear Data Layer kullanılamıyor: ${it.message}")
            Log.w(TAG, "Wear Data Layer is not currently available.", it)
        }
    }

    private fun publishSettingsNow(context: Context, settings: SharedSettings) {
        if (!settings.isValid()) return
        // A unique revision path prevents a stale offline setting from overwriting a newer revision.
        val path = SyncPaths.DAILY_GOAL_PREFIX + settings.updatedAtMillis + "-" + settings.updatedBy.wireValue
        val request = PutDataMapRequest.create(path).apply {
            dataMap.putInt(SyncDataKeys.DAILY_GOAL, settings.dailyGoal)
            dataMap.putLong(SyncDataKeys.UPDATED_AT, settings.updatedAtMillis)
            dataMap.putString(SyncDataKeys.UPDATED_BY, settings.updatedBy.wireValue)
        }.asPutDataRequest().setUrgent()
        runCatching {
            Wearable.getDataClient(context).putDataItem(request)
                .addOnFailureListener {
                    PhoneWatchStatusRepository.recordSyncError(context, "Hedef aktarımı başarısız: ${it.message}")
                    Log.w(TAG, "Goal transfer failed; local setting is retained.", it)
                }
        }.onFailure {
            PhoneWatchStatusRepository.recordSyncError(context, "Wear Data Layer kullanılamıyor: ${it.message}")
            Log.w(TAG, "Wear Data Layer is not currently available.", it)
        }
    }
}
