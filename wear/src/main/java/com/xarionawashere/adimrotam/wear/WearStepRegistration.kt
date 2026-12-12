package com.xarionawashere.adimrotam.wear

import android.content.Context
import android.content.Intent
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.PassiveListenerConfig

/** Installs an OS-managed passive listener and records permission/device capability failures. */
internal object WearStepRegistration {
    fun register(context: Context) {
        val appContext = context.applicationContext
        try {
            val client = HealthServices.getClient(appContext).passiveMonitoringClient
            client.getCapabilitiesAsync()
                .addOnSuccessListener { capabilities ->
                    if (DataType.STEPS !in capabilities.supportedDataTypes) {
                        updateStatus(appContext, WearLocalStore.STATUS_UNSUPPORTED)
                        return@addOnSuccessListener
                    }
                    val config = PassiveListenerConfig.builder()
                        .setDataTypes(setOf(DataType.STEPS))
                        .build()
                    client.setPassiveListenerServiceAsync(PassiveStepService::class.java, config)
                        .addOnSuccessListener {
                            updateStatus(appContext, WearLocalStore.STATUS_REGISTERED)
                        }
                        .addOnFailureListener {
                            updateStatus(
                                appContext,
                                if (it is SecurityException) WearLocalStore.STATUS_NEEDS_PERMISSION
                                else WearLocalStore.STATUS_ERROR
                            )
                        }
                }
                .addOnFailureListener {
                    updateStatus(
                        appContext,
                        if (it is SecurityException) WearLocalStore.STATUS_NEEDS_PERMISSION
                        else WearLocalStore.STATUS_ERROR
                    )
                }
        } catch (_: SecurityException) {
            updateStatus(appContext, WearLocalStore.STATUS_NEEDS_PERMISSION)
        } catch (_: Exception) {
            updateStatus(appContext, WearLocalStore.STATUS_ERROR)
        }
    }

    private fun updateStatus(context: Context, status: String) {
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
