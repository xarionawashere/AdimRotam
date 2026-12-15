package com.xarionawashere.adimrotam.wear

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.util.Log
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import java.time.LocalDate
import java.time.ZoneId

/**
 * Publishes a lightweight, latest-value watch snapshot through the Wear Data Layer.
 * All source values remain in the watch's local store; no network endpoint is involved.
 */
internal object WearDeviceStatusReporter {
    private const val TAG = "AdimRotamWatchStatus"

    fun publish(context: Context, store: WearLocalStore) {
        val appContext = context.applicationContext
        runCatching {
            val zone = ZoneId.systemDefault()
            val startOfToday = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
            val watchSamples = store.getStepSamples(DeviceSource.WATCH, startOfToday)
            val lastSample = watchSamples.maxByOrNull { it.endTimeMillis }
            val batteryIntent = appContext.registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            )
            val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val batteryPercent = if (level >= 0 && scale > 0) {
                (level * 100 / scale).coerceIn(0, 100)
            } else -1
            val batteryStatus = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            val charging = batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING ||
                batteryStatus == BatteryManager.BATTERY_STATUS_FULL || plugged != 0
            val appVersion = appVersionName(appContext)
            val goal = store.getDailyGoal()
            val rawSteps = store.getTodayWatchRawSteps()
            val now = System.currentTimeMillis()

            val request = PutDataMapRequest.create(SyncPaths.WATCH_STATUS).apply {
                dataMap.putString(SyncDataKeys.ID, "watch-status")
                dataMap.putString(SyncDataKeys.SOURCE, DeviceSource.WATCH.wireValue)
                dataMap.putBoolean(SyncDataKeys.CONNECTED, true)
                dataMap.putLong(SyncDataKeys.TS, now)
                dataMap.putLong(SyncDataKeys.REVISION, now)
                dataMap.putLong(SyncDataKeys.WATCH_STATUS_PUBLISHED_AT, now)
                dataMap.putInt(SyncDataKeys.WATCH_BATTERY_PERCENT, batteryPercent)
                dataMap.putBoolean(SyncDataKeys.WATCH_IS_CHARGING, charging)
                dataMap.putBoolean(SyncDataKeys.WATCH_CHARGING_KNOWN, batteryIntent != null && batteryStatus >= 0)
                dataMap.putString(SyncDataKeys.WATCH_MODEL, Build.MODEL.orEmpty())
                dataMap.putString(SyncDataKeys.WATCH_APP_VERSION, appVersion)
                dataMap.putInt(SyncDataKeys.WATCH_RAW_STEPS_TODAY, rawSteps)
                dataMap.putInt(SyncDataKeys.WATCH_MERGED_STEPS_TODAY, store.getTodaySteps())
                dataMap.putInt(SyncDataKeys.WATCH_DAILY_GOAL, goal)
                dataMap.putLong(SyncDataKeys.WATCH_LAST_SAMPLE_AT, lastSample?.endTimeMillis ?: 0L)
                dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, lastSample?.watchOnBody != null)
                dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY, lastSample?.watchOnBody == true)
                dataMap.putString(SyncDataKeys.WATCH_HEALTH_STATUS, store.getHealthStatus())
            }.asPutDataRequest().setUrgent()

            Wearable.getDataClient(appContext).putDataItem(request)
                .addOnFailureListener { Log.w(TAG, "Watch status remains local; Data Layer update failed.", it) }
        }.onFailure {
            Log.w(TAG, "Could not assemble the local watch status snapshot.", it)
        }
    }

    @Suppress("DEPRECATION")
    private fun appVersionName(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
            .getOrDefault("")
}
