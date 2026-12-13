package com.xarionawashere.adimrotam.wear

import android.content.Context
import android.content.Intent
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.PassiveListenerConfig
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Installs an OS-managed passive listener and records permission/device capability failures. */
internal object WearStepRegistration {
    private val executor: Executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "AdimRotam-Health-Registration").apply { isDaemon = true }
    }

    /** Non-blocking registration used by the activity and permission callback. */
    fun register(context: Context) {
        val appContext = context.applicationContext
        try {
            val client = HealthServices.getClient(appContext).passiveMonitoringClient
            val capabilityFuture = client.getCapabilitiesAsync()
            capabilityFuture.addListener({
                val capabilities = try {
                    capabilityFuture.get()
                } catch (failure: Exception) {
                    updateStatus(appContext, permissionOrError(failure))
                    return@addListener
                }

                if (DataType.STEPS !in capabilities.supportedDataTypesPassiveMonitoring) {
                    updateStatus(appContext, WearLocalStore.STATUS_UNSUPPORTED)
                    return@addListener
                }

                val config = PassiveListenerConfig.builder()
                    .setDataTypes(setOf(DataType.STEPS))
                    .build()
                val registrationFuture = client.setPassiveListenerServiceAsync(
                    PassiveStepService::class.java,
                    config
                )
                registrationFuture.addListener({
                    val status = try {
                        registrationFuture.get()
                        WearLocalStore.STATUS_REGISTERED
                    } catch (failure: Exception) {
                        permissionOrError(failure)
                    }
                    updateStatus(appContext, status)
                }, executor)
            }, executor)
        } catch (failure: Exception) {
            updateStatus(appContext, permissionOrError(failure))
        }
    }

    /**
     * Performs registration on a background thread and waits for Health Services to acknowledge it.
     * The boot worker uses this entry point so WorkManager can retry transient startup failures.
     */
    fun registerBlocking(context: Context): String {
        val appContext = context.applicationContext
        val status = try {
            val client = HealthServices.getClient(appContext).passiveMonitoringClient
            val capabilities = client.getCapabilitiesAsync().get()

            if (DataType.STEPS !in capabilities.supportedDataTypesPassiveMonitoring) {
                WearLocalStore.STATUS_UNSUPPORTED
            } else {
                val config = PassiveListenerConfig.builder()
                    .setDataTypes(setOf(DataType.STEPS))
                    .build()
                client.setPassiveListenerServiceAsync(PassiveStepService::class.java, config).get()
                WearLocalStore.STATUS_REGISTERED
            }
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            WearLocalStore.STATUS_ERROR
        } catch (failure: Exception) {
            permissionOrError(failure)
        }

        updateStatus(appContext, status)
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
        val store = WearLocalStore(context)
        try {
            store.setHealthStatus(status)
        } finally {
            store.close()
        }
        context.sendBroadcast(
            Intent(WearLocalStore.ACTION_STEPS_UPDATED).setPackage(context.packageName)
        )
    }
}
