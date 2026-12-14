package com.xarionawashere.adimrotam.wear

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.health.services.client.PassiveListenerService
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import java.time.Instant

/** Receives OS-batched step intervals; SQLite commit always precedes transport enqueue. */
internal class PassiveStepService : PassiveListenerService() {
    override fun onNewDataPointsReceived(dataPoints: DataPointContainer) {
        val store = WearLocalStore(applicationContext)
        val committedSamples = mutableListOf<StepSampleWindow>()
        try {
            val bootInstant = Instant.ofEpochMilli(
                System.currentTimeMillis() - SystemClock.elapsedRealtime()
            )
            dataPoints.getData(DataType.STEPS).forEach { point ->
                runCatching {
                    val count = point.value.toLong().coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                    val start = point.getStartInstant(bootInstant).toEpochMilli()
                    val end = point.getEndInstant(bootInstant).toEpochMilli()
                    if (count > 0 && end > start) {
                        val sample = StepSampleWindow.fromInterval(
                            deviceSource = DeviceSource.WATCH,
                            startTimeMillis = start,
                            endTimeMillis = end,
                            stepCount = count,
                            watchOnBody = null
                        )
                        val inserted = store.addStepSample(sample)
                        if (inserted || store.hasStepSample(sample.id)) committedSamples += sample
                    }
                }.onFailure { Log.w(TAG, "Ignoring malformed Health Services step interval.", it) }
            }
            store.setHealthStatus(WearLocalStore.STATUS_REGISTERED)
        } catch (_: SecurityException) {
            store.setHealthStatus(WearLocalStore.STATUS_NEEDS_PERMISSION)
        } catch (_: IllegalArgumentException) {
            store.setHealthStatus(WearLocalStore.STATUS_UNSUPPORTED)
        } catch (error: Exception) {
            Log.e(TAG, "Health Services step batch could not be persisted.", error)
            store.setHealthStatus(WearLocalStore.STATUS_ERROR)
        } finally {
            store.close()
        }

        // Local durable insert succeeded before any transfer attempt was scheduled.
        committedSamples.forEach { WearDataLayerSync.publishStepSample(applicationContext, it) }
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

    companion object { private const val TAG = "AdimRotamSteps" }
}
