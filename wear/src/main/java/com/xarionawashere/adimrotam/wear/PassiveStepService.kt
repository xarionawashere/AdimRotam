package com.xarionawashere.adimrotam.wear

import android.content.Intent
import androidx.health.services.client.PassiveListenerService
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow

/** Receives batched, low-power step deltas from Health Services instead of polling SensorManager. */
internal class PassiveStepService : PassiveListenerService() {
    override fun onNewDataPointsReceived(dataPoints: DataPointContainer) {
        val store = WearLocalStore(applicationContext)
        try {
            dataPoints.getData(DataType.STEPS).forEach { point ->
                val count = point.value.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                val start = point.startTime.toEpochMilli()
                val end = point.endTime.toEpochMilli()
                if (count > 0 && end > start) {
                    store.addStepSample(
                        StepSampleWindow.fromInterval(
                            deviceSource = DeviceSource.WATCH,
                            startTimeMillis = start,
                            endTimeMillis = end,
                            stepCount = count,
                            // Health Services has no cross-device universal on-body boolean here.
                            // The optional sensor-based refinement belongs to a later compatibility stage.
                            watchOnBody = null
                        )
                    )
                }
            }
            store.setHealthStatus(WearLocalStore.STATUS_REGISTERED)
        } catch (_: SecurityException) {
            store.setHealthStatus(WearLocalStore.STATUS_NEEDS_PERMISSION)
        } catch (_: IllegalArgumentException) {
            store.setHealthStatus(WearLocalStore.STATUS_UNSUPPORTED)
        } catch (_: Exception) {
            store.setHealthStatus(WearLocalStore.STATUS_ERROR)
        } finally {
            store.close()
        }
        sendBroadcast(Intent(WearLocalStore.ACTION_STEPS_UPDATED).setPackage(packageName))
    }

    override fun onPermissionLost() {
        val store = WearLocalStore(applicationContext)
        try {
            store.setHealthStatus(WearLocalStore.STATUS_NEEDS_PERMISSION)
        } finally {
            store.close()
        }
        sendBroadcast(Intent(WearLocalStore.ACTION_STEPS_UPDATED).setPackage(packageName))
    }
}
