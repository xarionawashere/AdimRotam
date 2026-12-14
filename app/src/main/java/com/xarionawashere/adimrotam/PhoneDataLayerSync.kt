package com.xarionawashere.adimrotam

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.xarionawashere.adimrotam.data.local.LocalFitnessStore
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Phone side of Wear Data Layer synchronization. No custom socket, server, or account code. */
internal object PhoneDataLayerSync {
    private const val TAG = "AdimRotamSync"
    private const val TASK_TIMEOUT_SECONDS = 10L
    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "AdimRotam-DataLayer").apply { isDaemon = true }
    }
    private val replayedLocalState = AtomicBoolean(false)
    private val watchReplayRequestInFlight = AtomicBoolean(false)
    private val retryDelaysMillis = longArrayOf(1_000L, 5_000L, 15_000L, 30_000L)

    fun publishStepSample(context: Context, sample: StepSampleWindow) {
        executor.execute { publishStepSampleNow(context.applicationContext, sample) }
    }

    fun publishSettings(context: Context, settings: SharedSettings) {
        if (!settings.isValid()) return
        executor.execute { publishSettingsNow(context.applicationContext, settings) }
    }

    /**
     * Ask each connected watch to replay its locally retained intervals and goal.
     * The phone still receives live DataClient updates; this is the foreground recovery path
     * for missed updates or a previous temporary Data Layer failure.
     */
    fun requestWatchReplay(context: Context) {
        if (!watchReplayRequestInFlight.compareAndSet(false, true)) return
        executor.execute { requestWatchReplayAttempt(context.applicationContext, 0) }
    }

    private fun requestWatchReplayAttempt(context: Context, attempt: Int) {
        val nodes = runCatching {
            Tasks.await(
                Wearable.getNodeClient(context).connectedNodes,
                TASK_TIMEOUT_SECONDS,
                TimeUnit.SECONDS
            )
        }.getOrElse { error ->
            scheduleWatchReplayRetry(context, attempt, error)
            return
        }

        if (nodes.isEmpty()) {
            scheduleWatchReplayRetry(context, attempt, IllegalStateException("Saat henüz bağlı değil."))
            return
        }

        val payload = System.currentTimeMillis().toString().toByteArray(Charsets.UTF_8)
        var sendFailure: Throwable? = null
        nodes.forEach { node ->
            runCatching {
                Tasks.await(
                    Wearable.getMessageClient(context).sendMessage(node.id, SyncPaths.PING, payload),
                    TASK_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
                )
            }.onFailure { error ->
                sendFailure = error
                Log.w(TAG, "Could not request retained watch samples from ${node.displayName}.", error)
            }
        }

        if (sendFailure == null) {
            watchReplayRequestInFlight.set(false)
        } else {
            scheduleWatchReplayRetry(context, attempt, sendFailure!!)
        }
    }

    private fun scheduleWatchReplayRetry(context: Context, attempt: Int, error: Throwable) {
        if (attempt >= retryDelaysMillis.size) {
            watchReplayRequestInFlight.set(false)
            PhoneWatchStatusRepository.recordSyncError(
                context,
                "Saatten veri yeniden istenemedi: ${error.message ?: "yeniden deneme sınırına ulaşıldı"}"
            )
            Log.w(TAG, "Could not request retained watch samples after retries.", error)
            return
        }
        executor.schedule({
            requestWatchReplayAttempt(context.applicationContext, attempt + 1)
        }, retryDelaysMillis[attempt], TimeUnit.MILLISECONDS)
    }

    fun publishLocalState(context: Context) {
        if (!replayedLocalState.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        executor.execute {
            val store = LocalFitnessStore(appContext)
            try {
                val since = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30)
                store.getStepSamples(DeviceSource.PHONE, since).forEach {
                    publishStepSampleNow(appContext, it)
                }
                publishSettingsNow(appContext, store.getDailyGoalSettings())
            } catch (error: Exception) {
                Log.w(TAG, "Could not replay local phone data to the paired watch.", error)
                replayedLocalState.set(false)
            } finally {
                store.close()
            }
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
            dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY_KNOWN, sample.watchOnBody != null)
            dataMap.putBoolean(SyncDataKeys.WATCH_ON_BODY, sample.watchOnBody == true)
        }.asPutDataRequest().setUrgent()

        runCatching {
            Wearable.getDataClient(context).putDataItem(request)
                .addOnFailureListener { error ->
                    scheduleStepSampleRetry(context, sample, attempt, error)
                }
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
            PhoneWatchStatusRepository.recordSyncError(
                context,
                "Adım örneği saatle paylaşılamadı: ${error.message ?: "aktarımı yeniden deneme sınırına ulaşıldı"}"
            )
            Log.w(TAG, "Step transfer failed after retries; local data is retained.", error)
            return
        }
        executor.schedule({
            publishStepSampleNow(context.applicationContext, sample, attempt + 1)
        }, retryDelaysMillis[attempt], TimeUnit.MILLISECONDS)
    }

    private fun publishSettingsNow(
        context: Context,
        settings: SharedSettings,
        attempt: Int = 0
    ) {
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
            PhoneWatchStatusRepository.recordSyncError(
                context,
                "Günlük hedef saatle paylaşılamadı: ${error.message ?: "aktarımı yeniden deneme sınırına ulaşıldı"}"
            )
            Log.w(TAG, "Goal transfer failed after retries; local setting is retained.", error)
            return
        }
        executor.schedule({
            publishSettingsNow(context.applicationContext, settings, attempt + 1)
        }, retryDelaysMillis[attempt], TimeUnit.MILLISECONDS)
    }
}
