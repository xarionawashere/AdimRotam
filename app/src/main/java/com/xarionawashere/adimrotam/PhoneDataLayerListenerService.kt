package com.xarionawashere.adimrotam

import android.content.Intent
import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.xarionawashere.adimrotam.data.local.LocalFitnessStore
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths

/** Applies phone/watch DataItems idempotently to phone-local SQLite. */
internal class PhoneDataLayerListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        try {
            dataEvents.forEach { event ->
                if (event.type == DataEvent.TYPE_CHANGED) {
                    // Isolate each DataItem: one malformed/stale item must not block later samples.
                    runCatching { handleChangedItem(event.dataItem) }.onFailure { error ->
                        Log.w(TAG, "Could not apply one Wear Data Layer item.", error)
                        PhoneWatchStatusRepository.recordSyncError(
                            applicationContext,
                            "Senkronizasyon verisi uygulanamadı: ${error.message ?: "bilinmeyen hata"}"
                        )
                    }
                }
            }
        } catch (error: Exception) {
            Log.w(TAG, "Could not iterate Wear Data Layer updates.", error)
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
            path.startsWith(SyncPaths.STEP_SAMPLE_PREFIX) -> {
                val id = data.getString(SyncDataKeys.ID) ?: return
                val source = DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) ?: return
                // Only watch-originated intervals belong in the phone receiver; ignore local echoes.
                if (source != DeviceSource.WATCH) return
                val known = data.getBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, false)
                val sample = StepSampleWindow(
                    id = id,
                    deviceSource = source,
                    startTimeMillis = data.getLong(SyncDataKeys.START_TIME),
                    endTimeMillis = data.getLong(SyncDataKeys.END_TIME),
                    stepCount = data.getInt(SyncDataKeys.STEP_COUNT),
                    watchOnBody = if (known) data.getBoolean(SyncDataKeys.WATCH_ON_BODY, false) else null,
                    updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT)
                )
                val store = LocalFitnessStore(applicationContext)
                val (normalized, inserted) = try {
                    val normalized = store.normalizeIncomingStepSample(sample)
                    normalized to (normalized != null && store.addStepSample(normalized))
                } finally {
                    store.close()
                }
                // A duplicate/rejected replay is idempotent, but it is not a newly applied sync.
                if (inserted) {
                    PhoneWatchStatusRepository.recordSyncSuccess(applicationContext)
                    notifyPhoneDataChanged()
                }
            }
            path.startsWith(SyncPaths.WORKOUT_PREFIX) -> {
                val id = data.getString(SyncDataKeys.ID) ?: return
                val source = DeviceSource.fromWireValue(data.getString(SyncDataKeys.SOURCE)) ?: return
                if (source != DeviceSource.WATCH) return
                val record = SharedWorkoutRecord(
                    id = id,
                    source = source,
                    startedAtMillis = data.getLong(SyncDataKeys.START_TIME),
                    endedAtMillis = data.getLong(SyncDataKeys.END_TIME),
                    durationSeconds = data.getLong(SyncDataKeys.DURATION_SECONDS),
                    distanceMeters = data.getDouble(SyncDataKeys.DISTANCE_METERS),
                    steps = data.getInt(SyncDataKeys.STEP_COUNT),
                    calories = data.getInt(SyncDataKeys.CALORIES),
                    status = data.getString(SyncDataKeys.STATUS) ?: return,
                    updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT)
                )
                if (!record.isValid() || record.status != "COMPLETED") return
                val store = LocalFitnessStore(applicationContext)
                val inserted = try { store.addSyncedWorkout(record) } finally { store.close() }
                // The UUID is unique across devices, so replaying this DataItem cannot duplicate history.
                if (inserted) {
                    PhoneWatchStatusRepository.recordSyncSuccess(applicationContext)
                    notifyPhoneDataChanged()
                }
            }
            path.startsWith(SyncPaths.DAILY_GOAL_PREFIX) -> {
                val source = DeviceSource.fromWireValue(data.getString(SyncDataKeys.UPDATED_BY)) ?: return
                if (source != DeviceSource.WATCH) return
                val settings = SharedSettings(
                    dailyGoal = data.getInt(SyncDataKeys.DAILY_GOAL),
                    updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT),
                    updatedBy = source
                )
                val store = LocalFitnessStore(applicationContext)
                val changed = try { store.applySyncedDailyGoal(settings) } finally { store.close() }
                if (changed) {
                    PhoneWatchStatusRepository.recordSyncSuccess(applicationContext)
                    notifyPhoneDataChanged()
                }
            }
        }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path == SyncPaths.PONG) {
            PhoneWatchStatusRepository.recordPingReply(applicationContext, messageEvent.data)
        }
        super.onMessageReceived(messageEvent)
    }

    private fun notifyPhoneDataChanged() {
        sendBroadcast(Intent(StepTrackingService.ACTION_DATA_CHANGED).setPackage(packageName))
        StepWidgetProvider.refreshAll(applicationContext)
    }

    companion object { private const val TAG = "AdimRotamSync" }
}
