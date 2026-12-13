package com.xarionawashere.adimrotam.wear

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.ambient.AmbientLifecycleObserver
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text

class MainActivity : ComponentActivity() {
    private lateinit var store: WearLocalStore
    private var todaySteps by mutableIntStateOf(0)
    private var dailyGoal by mutableIntStateOf(WearLocalStore.DEFAULT_DAILY_GOAL)
    private var healthStatus by mutableStateOf(WearLocalStore.STATUS_NEEDS_PERMISSION)
    private var isAmbient by mutableStateOf(false)

    private val ambientObserver by lazy {
        AmbientLifecycleObserver(this, object : AmbientLifecycleObserver.AmbientLifecycleCallback {
            override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) {
                isAmbient = true
            }

            override fun onExitAmbient() {
                isAmbient = false
            }
        })
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                WearStepRegistration.register(this)
            } else {
                healthStatus = WearLocalStore.STATUS_NEEDS_PERMISSION
                store.setHealthStatus(healthStatus)
            }
        }

    private val stepsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshFromStore()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = WearLocalStore(applicationContext)
        lifecycle.addObserver(ambientObserver)
        refreshFromStore()
        val filter = IntentFilter(WearLocalStore.ACTION_STEPS_UPDATED)
        ContextCompat.registerReceiver(
            this,
            stepsReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        setContent {
            MaterialTheme {
                WearHomeScreen(
                    steps = todaySteps,
                    goal = dailyGoal,
                    status = healthStatus,
                    hasActivityPermission = checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) ==
                        PackageManager.PERMISSION_GRANTED,
                    ambient = isAmbient,
                    onRequestPermission = {
                        permissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                    },
                    onGoalChanged = { change ->
                        store.setDailyGoal(dailyGoal + change)
                        WearDataLayerSync.publishSettings(this, store.getSharedSettings())
                        refreshFromStore()
                    }
                )
            }
        }

        if (checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            WearStepRegistration.register(this)
        } else {
            store.setHealthStatus(WearLocalStore.STATUS_NEEDS_PERMISSION)
            healthStatus = WearLocalStore.STATUS_NEEDS_PERMISSION
        }
    }

    override fun onResume() {
        super.onResume()
        if (::store.isInitialized) {
            refreshFromStore()
            WearDataLayerSync.publishLocalState(applicationContext)
        }
    }

    override fun onDestroy() {
        unregisterReceiver(stepsReceiver)
        store.close()
        super.onDestroy()
    }

    private fun refreshFromStore() {
        if (!::store.isInitialized) return
        todaySteps = store.getTodaySteps()
        dailyGoal = store.getDailyGoal()
        healthStatus = store.getHealthStatus()
    }
}

@Composable
private fun WearHomeScreen(
    steps: Int,
    goal: Int,
    status: String,
    hasActivityPermission: Boolean,
    ambient: Boolean,
    onRequestPermission: () -> Unit,
    onGoalChanged: (Int) -> Unit
) {
    val progress = (steps.toFloat() / goal.coerceAtLeast(1)).coerceIn(0f, 1f)
    Column(
        modifier = Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("AdımRotam", style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(104.dp)) {
            CircularProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxSize(),
                strokeWidth = 7.dp
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(steps.toString(), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Text("adım", style = MaterialTheme.typography.labelSmall)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("Hedef " + goal.toString(), style = MaterialTheme.typography.bodySmall)
        if (!ambient) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(onClick = { onGoalChanged(-500) }) { Text("−500") }
                Button(onClick = { onGoalChanged(500) }) { Text("+500") }
            }
            Spacer(Modifier.height(3.dp))
            val label = when (status) {
                WearLocalStore.STATUS_NEEDS_PERMISSION -> "Etkinlik izni gerekli"
                WearLocalStore.STATUS_UNSUPPORTED -> "Health Services adım verisi desteklenmiyor"
                WearLocalStore.STATUS_ERROR -> "Adım servisi kullanılamıyor"
                WearLocalStore.STATUS_REGISTERED -> "Pasif adım takibi hazır"
                else -> "Yerel kayıt etkin"
            }
            Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
            if (!hasActivityPermission) {
                Button(onClick = onRequestPermission) { Text("İzin ver") }
            }
        }
    }
}
