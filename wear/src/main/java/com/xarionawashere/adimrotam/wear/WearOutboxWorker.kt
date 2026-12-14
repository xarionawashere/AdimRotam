package com.xarionawashere.adimrotam.wear

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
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
        val delivered = runCatching {
            WearDataLayerSync.flushPendingFromWorker(applicationContext)
        }.onFailure {
            Log.w(TAG, "Could not drain the watch sync outbox.", it)
        }.getOrDefault(false)

        if (delivered) Result.success() else Result.retry()
    }

    companion object {
        private const val TAG = "AdimRotamOutboxWorker"
        const val UNIQUE_WORK_NAME = "adimrotam_wear_sync_outbox"
        private const val BACKOFF_SECONDS = 30L

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<WearOutboxWorker>()
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    BACKOFF_SECONDS,
                    TimeUnit.SECONDS
                )
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}
