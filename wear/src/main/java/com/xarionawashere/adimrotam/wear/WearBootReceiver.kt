package com.xarionawashere.adimrotam.wear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Re-queues passive Health Services registration after a watch reboot. */
internal class WearBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return

        // Health Services can take several seconds to become ready after boot.
        // Keep receiver work short and let WorkManager wait/retry off the main thread.
        val request = OneTimeWorkRequestBuilder<PassiveRegistrationWorker>()
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                30L,
                TimeUnit.SECONDS
            )
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            PassiveRegistrationWorker.UNIQUE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
        // A reboot kills in-memory ScheduledExecutor retries; resume the durable sync outbox too.
        WearOutboxWorker.enqueue(context)
    }
}
