package com.xarionawashere.adimrotam.wear

import android.content.Context
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.CoroutineWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Persistent retry trigger for the watch's durable Data Layer outbox.
 * Data remains in SQLite until the phone confirms application with an ACK.
 */
internal class WearOutboxWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val nextDelay = runCatching {
            WearDataLayerSync.flushPendingFromWorker(applicationContext)
        }.onFailure {
            Log.w(TAG, "Could not drain the watch sync outbox.", it)
        }.getOrElse { 30_000L }

        if (nextDelay == null) {
            Result.success()
        } else {
            enqueue(applicationContext, nextDelay)
            Result.success()
        }
    }

    companion object {
        private const val TAG = "AdimRotamOutboxWorker"
        const val UNIQUE_WORK_NAME = "adimrotam_wear_sync_outbox"

        fun enqueue(context: Context) = enqueue(context, 0L)

        private fun enqueue(context: Context, delayMillis: Long) {
            val builder = OneTimeWorkRequestBuilder<WearOutboxWorker>()
            if (delayMillis > 0L) builder.setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            val request = builder.build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request
            )
        }
    }
}
