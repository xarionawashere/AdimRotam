package com.xarionawashere.adimrotam

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import com.xarionawashere.adimrotam.data.local.LocalFitnessStore
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import java.util.UUID
import org.json.JSONObject

/** Phone-side view model/data source for the paired watch. It reads only Wear Data Layer + local SQLite. */
internal object PhoneWatchStatusRepository {
    private const val TAG = "AdimRotamWatchStatus"
    private const val PREFS = "adimrotam_watch_status"
    private const val KEY_CONNECTED_SINCE = "connected_since"
    private const val KEY_LAST_SYNC = "last_successful_data_sync"
    private const val KEY_LAST_ERROR = "last_error"
    private const val KEY_LAST_ERROR_AT = "last_error_at"
    private const val KEY_PING_MILLIS = "ping_millis"
    private const val KEY_PING_AT = "ping_at"
    private const val TIMEOUT_SECONDS = 4L
    private val STALE_PING_AFTER_MILLIS = TimeUnit.MINUTES.toMillis(10)
    private const val WEAK_RTT_MILLIS = 1_500L

    data class Snapshot(
        val connected: Boolean = false,
        val weakConnection: Boolean = false,
        val connectedSinceMillis: Long? = null,
        val lastSyncMillis: Long? = null,
        val pingMillis: Long? = null,
        val pingAtMillis: Long? = null,
        val batteryPercent: Int? = null,
        val charging: Boolean? = null,
        val modelName: String? = null,
        val appVersion: String? = null,
        val rawWatchSteps: Int? = null,
        val watchMergedSteps: Int? = null,
        val phoneMergedSteps: Int = 0,
        val lastSampleMillis: Long? = null,
        val watchGoal: Int? = null,
        val phoneGoal: Int = 8_000,
        val lastActiveMillis: Long? = null,
        val onBody: Boolean? = null,
        val healthStatus: String? = null,
        val lastError: String? = null,
        val refreshedAtMillis: Long = System.currentTimeMillis(),
        val nodeName: String? = null
    ) {
        val goalMatches: Boolean? get() = watchGoal?.let { it == phoneGoal }

        /** The latest watch snapshot is data, not proof of a currently healthy transport. */
        val statusAgeMillis: Long? get() = lastActiveMillis?.let { refreshedAtMillis - it }

        /** A missing, future-dated, or older-than-five-minute snapshot must be shown as stale. */
        val statusStale: Boolean
            get() = WatchStatusFreshness.isStale(lastActiveMillis, refreshedAtMillis)
    }

    suspend fun refresh(context: Context, probePing: Boolean = false): Snapshot =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val connectedNodes = runCatching {
                Tasks.await(Wearable.getNodeClient(appContext).connectedNodes, TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }.getOrElse {
                Log.w(TAG, "Could not read connected Wear OS nodes.", it)
                emptyList<Node>()
            }
            val connected = connectedNodes.isNotEmpty()
            val connectedSince = if (connected) {
                val existing = prefs.getLong(KEY_CONNECTED_SINCE, 0L)
                (if (existing > 0L) existing else now.also {
                    prefs.edit().putLong(KEY_CONNECTED_SINCE, it).apply()
                }).takeIf { it > 0L }
            } else {
                prefs.edit().remove(KEY_CONNECTED_SINCE).apply()
                null
            }

            if (probePing && connectedNodes.isNotEmpty()) {
                val sentAt = System.currentTimeMillis()
                runCatching {
                    Tasks.await(
                        Wearable.getMessageClient(appContext).sendMessage(
                            connectedNodes.first().id,
                            SyncPaths.PING,
                            JSONObject()
                        .put(SyncDataKeys.ID, UUID.randomUUID().toString())
                        .put(SyncDataKeys.SOURCE, DeviceSource.PHONE.wireValue)
                        .put("sent_at", sentAt)
                        .put(SyncDataKeys.TS, sentAt)
                        .put(SyncDataKeys.REVISION, sentAt)
                        .toString().toByteArray(Charsets.UTF_8)
                        ),
                        TIMEOUT_SECONDS,
                        TimeUnit.SECONDS
                    )
                }.onFailure { recordSyncError(appContext, "Saat yanıt testi gönderilemedi: ${it.message}") }
            }

            var batteryPercent: Int? = null
            var charging: Boolean? = null
            var modelName: String? = null
            var appVersion: String? = null
            var rawSteps: Int? = null
            var mergedSteps: Int? = null
            var lastSample: Long? = null
            var watchGoal: Int? = null
            var lastActive: Long? = null
            var onBody: Boolean? = null
            var healthStatus: String? = null
            val statusItems = runCatching {
                Tasks.await(
                    Wearable.getDataClient(appContext).getDataItems(
                        Uri.parse("wear://*/" + SyncPaths.WATCH_STATUS.trimStart('/')),
                        com.google.android.gms.wearable.DataClient.FILTER_LITERAL
                    ),
                    TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
                )
            }.onFailure { Log.w(TAG, "Could not read the latest watch status DataItem.", it) }.getOrNull()

            if (statusItems != null) {
                try {
                    val item = statusItems.firstOrNull { it.uri.path == SyncPaths.WATCH_STATUS }
                    if (item != null) {
                        val map = DataMapItem.fromDataItem(item).dataMap
                        val publishedAt = map.getLong(SyncDataKeys.WATCH_STATUS_PUBLISHED_AT, 0L)
                        lastActive = publishedAt.takeIf { it > 0L }
                        batteryPercent = map.getInt(SyncDataKeys.WATCH_BATTERY_PERCENT, -1).takeIf { it in 0..100 }
                        charging = if (map.getBoolean(SyncDataKeys.WATCH_CHARGING_KNOWN, false)) {
                            map.getBoolean(SyncDataKeys.WATCH_IS_CHARGING)
                        } else null
                        modelName = map.getString(SyncDataKeys.WATCH_MODEL)?.takeIf { it.isNotBlank() }
                        appVersion = map.getString(SyncDataKeys.WATCH_APP_VERSION)?.takeIf { it.isNotBlank() }
                        rawSteps = map.getInt(SyncDataKeys.WATCH_RAW_STEPS_TODAY, -1).takeIf { it >= 0 }
                        mergedSteps = map.getInt(SyncDataKeys.WATCH_MERGED_STEPS_TODAY, -1).takeIf { it >= 0 }
                        lastSample = map.getLong(SyncDataKeys.WATCH_LAST_SAMPLE_AT, 0L).takeIf { it > 0L }
                        watchGoal = map.getInt(SyncDataKeys.WATCH_DAILY_GOAL, -1).takeIf { it > 0 }
                        onBody = if (map.getBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, false)) {
                            map.getBoolean(SyncDataKeys.WATCH_ON_BODY)
                        } else null
                        healthStatus = map.getString(SyncDataKeys.WATCH_HEALTH_STATUS)
                    }
                } finally {
                    statusItems.release()
                }
            }

            val phoneStore = LocalFitnessStore(appContext)
            val phoneGoal: Int
            val phoneMergedSteps: Int
            try {
                phoneGoal = phoneStore.getDailyGoal()
                phoneMergedSteps = phoneStore.getStepsForDay()
            } finally {
                phoneStore.close()
            }
            // A watch status snapshot proves contact, not that step samples or settings were applied.
            val lastSync = prefs.getLong(KEY_LAST_SYNC, 0L).takeIf { it > 0L }
            val errorAt = prefs.getLong(KEY_LAST_ERROR_AT, 0L)
            val error = prefs.getString(KEY_LAST_ERROR, null)
                ?.takeIf { it.isNotBlank() && (errorAt == 0L || now - errorAt < TimeUnit.DAYS.toMillis(1)) }
            val ping = prefs.getLong(KEY_PING_MILLIS, -1L).takeIf { it >= 0L }
            val pingAt = prefs.getLong(KEY_PING_AT, 0L).takeIf { it > 0L }
            // DataItem age indicates stale status, not necessarily a weak radio link.
            // Only label the link weak when a recent request/response measurement is actually slow.
            val weak = connected && ping != null && pingAt != null &&
                now - pingAt <= STALE_PING_AFTER_MILLIS && ping > WEAK_RTT_MILLIS

            Snapshot(
                connected = connected,
                weakConnection = weak,
                connectedSinceMillis = connectedSince,
                lastSyncMillis = lastSync,
                pingMillis = ping,
                pingAtMillis = pingAt,
                batteryPercent = batteryPercent,
                charging = charging,
                modelName = modelName,
                appVersion = appVersion,
                rawWatchSteps = rawSteps,
                watchMergedSteps = mergedSteps,
                phoneMergedSteps = phoneMergedSteps,
                lastSampleMillis = lastSample,
                watchGoal = watchGoal,
                phoneGoal = phoneGoal,
                lastActiveMillis = lastActive,
                onBody = onBody,
                healthStatus = healthStatus,
                lastError = error,
                refreshedAtMillis = now,
                nodeName = connectedNodes.firstOrNull()?.displayName
            )
        }

    fun recordSyncSuccess(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_SYNC, System.currentTimeMillis())
            .remove(KEY_LAST_ERROR)
            .remove(KEY_LAST_ERROR_AT)
            .apply()
    }

    fun recordSyncError(context: Context, message: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_ERROR, message.take(240))
            .putLong(KEY_LAST_ERROR_AT, System.currentTimeMillis())
            .apply()
    }

    fun recordPingReply(context: Context, payload: ByteArray) {
        val raw = payload.toString(Charsets.UTF_8)
        val sentAt = raw.toLongOrNull() ?: runCatching { JSONObject(raw).optLong("sent_at", 0L) }.getOrDefault(0L)
        val now = System.currentTimeMillis()
        val elapsed = now - sentAt
        if (sentAt <= 0L || elapsed !in 0L..60_000L) return
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_PING_MILLIS, elapsed)
            .putLong(KEY_PING_AT, now)
            .apply()
        Log.i(TAG, "LINK_PONG rtt_ms=$elapsed")
    }
}
