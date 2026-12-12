package com.xarionawashere.adimrotam.wear

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * Restores Health Services passive step registration away from the boot receiver's time limit.
 * Transient Health Services errors are retried with WorkManager's exponential backoff.
 */
internal class PassiveRegistrationWorker(
    context: Context,
    params: WorkerParameters
) : Worker(context, params) {

    override fun doWork(): Result {
        if (
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.ACTIVITY_RECOGNITION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            WearStepRegistration.updateStatus(
                applicationContext,
                WearLocalStore.STATUS_NEEDS_PERMISSION
            )
            return Result.success()
        }

        val status = WearStepRegistration.registerBlocking(applicationContext)
        return when (status) {
            WearLocalStore.STATUS_ERROR ->
                if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()

            // Unsupported devices and missing permissions are stable states, not retryable errors.
            else -> Result.success()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "wear_passive_step_registration_after_boot"
        private const val MAX_RETRIES = 5
    }
}
