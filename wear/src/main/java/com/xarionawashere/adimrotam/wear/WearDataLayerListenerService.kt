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
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths

/** Applies phone-originated step intervals and goal revisions to the local watch database. */
internal class WearDataLayerListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        try {
            dataEvents.forEach { event ->
                if (event.type == DataEvent.TYPE_CHANGED) {
                    // A bad or stale DataItem must not prevent valid later samples from being applied.
                    runCatching { handleChangedItem(event.dataItem) }
                        .onFailure { Log.w(TAG, "Could not apply one Wear Data Layer item.", it) }
                }
            }
        } catch (error: Exception) {
            Log.w(TAG, "Could not iterate Wear Data Layer updates.", error)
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
                // Only phone-originated intervals are applied here; the watch owns its own samples.
                if (source != DeviceSource.PHONE) return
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
                val store = WearLocalStore(applicationContext)
                val inserted = try {
                    store.addStepSample(sample).also {
                        if (it) WearDeviceStatusReporter.publish(applicationContext, store)
                    }
                } finally { store.close() }
                if (inserted) {
                    recordPhoneSync(source)
                    broadcastRefresh()
                }
            }
            path.startsWith(SyncPaths.DAILY_GOAL_PREFIX) -> {
                val source = DeviceSource.fromWireValue(data.getString(SyncDataKeys.UPDATED_BY)) ?: return
                if (source != DeviceSource.PHONE) return
                val settings = SharedSettings(
                    dailyGoal = data.getInt(SyncDataKeys.DAILY_GOAL),
                    updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT),
                    updatedBy = source
                )
                val store = WearLocalStore(applicationContext)
                val changed = try {
                    store.applySharedSettings(settings).also {
                        if (it) WearDeviceStatusReporter.publish(applicationContext, store)
                    }
                } finally { store.close() }
                if (changed) {
                    recordPhoneSync(source)
                    broadcastRefresh()
                }
            }
        }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path == SyncPaths.PING) {
            // A phone refresh also retries locally retained watch intervals. The receiver is
            // idempotent by stable sample ID; this recovers from earlier rejected/missed events.
            WearDataLayerSync.publishLocalState(applicationContext, force = true)
            // PING verifies transport reachability; it is not a processed data sync.
            broadcastRefresh()
            // A phone refresh is also a request for a new snapshot, not just a latency probe.
            runCatching {
                val store = WearLocalStore(applicationContext)
                try {
                    WearDeviceStatusReporter.publish(applicationContext, store)
                } finally {
                    store.close()
                }
            }.onFailure { Log.w(TAG, "Could not refresh the local watch status snapshot.", it) }

            runCatching {
                Wearable.getMessageClient(applicationContext).sendMessage(
                    messageEvent.sourceNodeId,
                    SyncPaths.PONG,
                    messageEvent.data
                ).addOnFailureListener {
                    Log.w(TAG, "Could not send watch ping response.", it)
                }
            }.onFailure { Log.w(TAG, "Could not create watch ping response.", it) }
        }
        super.onMessageReceived(messageEvent)
    }

    private fun recordPhoneSync(source: DeviceSource) {
        if (source != DeviceSource.PHONE) return
        applicationContext.getSharedPreferences("adimrotam_watch_status_local", MODE_PRIVATE).edit()
            .putLong("last_remote_sync", System.currentTimeMillis())
            .apply()
    }

    private fun broadcastRefresh() {
        sendBroadcast(Intent(WearLocalStore.ACTION_STEPS_UPDATED).setPackage(packageName))
    }

    companion object { private const val TAG = "AdimRotamSync" }
}
