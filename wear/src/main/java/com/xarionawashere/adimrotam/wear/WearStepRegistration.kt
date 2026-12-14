package com.xarionawashere.adimrotam.wear

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.PassiveListenerConfig
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One serialized owner for Health Services passive registration.
 * Never report "registered" before Health Services has actually acknowledged registration.
 */
internal object WearStepRegistration {
    private const val TAG = "AdimRotamHealthRegistration"
    private const val TIMEOUT_SECONDS = 15L
    private val registrationInFlight = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "AdimRotam-Health-Registration").apply { isDaemon = true }
    }

    /** Non-blocking entry point used by Activity and permission callback. */
    fun register(context: Context) {
        val app = context.applicationContext
        if (!registrationInFlight.compareAndSet(false, true)) return
        executor.execute {
            try {
                registerBlocking(app)
            } finally {
                registrationInFlight.set(false)
            }
        }
    }

    /** Blocking entry point for WorkManager; waits only on its worker thread. */
    fun registerBlocking(context: Context): String {
        val app = context.applicationContext
        val status = try {
            if (ContextCompat.checkSelfPermission(
                    app,
                    Manifest.permission.ACTIVITY_RECOGNITION
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                WearLocalStore.STATUS_NEEDS_PERMISSION
            } else {
                val client = HealthServices.getClient(app).passiveMonitoringClient
                val capabilities = client.getCapabilitiesAsync().get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                if (DataType.STEPS !in capabilities.supportedDataTypesPassiveMonitoring) {
                    WearLocalStore.STATUS_UNSUPPORTED
                } else {
                    val config = PassiveListenerConfig.builder()
                        .setDataTypes(setOf(DataType.STEPS))
                        .build()
                    client.setPassiveListenerServiceAsync(
                        PassiveStepService::class.java,
                        config
                    ).get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    WearLocalStore.STATUS_REGISTERED
                }
            }
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            Log.w(TAG, "Health Services registration was interrupted.", failure)
            WearLocalStore.STATUS_ERROR
        } catch (failure: Exception) {
            val resolved = permissionOrError(failure)
            Log.w(TAG, "Health Services passive step registration failed: $resolved", failure)
            resolved
        }

        updateStatus(app, status)
        return status
    }

    private fun permissionOrError(failure: Throwable): String {
        var cause: Throwable? = failure
        while (cause != null) {
            if (cause is SecurityException) return WearLocalStore.STATUS_NEEDS_PERMISSION
            cause = cause.cause
        }
        return WearLocalStore.STATUS_ERROR
    }

    internal fun updateStatus(context: Context, status: String) {
        val app = context.applicationContext
        val store = WearLocalStore(app)
        try {
            store.setHealthStatus(status)
        } finally {
            store.close()
        }
        app.sendBroadcast(
            Intent(WearLocalStore.ACTION_STEPS_UPDATED).setPackage(app.packageName)
        )
    }
}
