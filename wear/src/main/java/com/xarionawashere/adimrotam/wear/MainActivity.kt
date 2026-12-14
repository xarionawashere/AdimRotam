package com.xarionawashere.adimrotam.wear

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Minimal watch-first home screen.
 *
 * The transport lifecycle follows Garajım's known-good pattern:
 * register DataClient + MessageClient listeners while visible, replay the current
 * DataItems on resume, and poll NodeClient for the paired phone.
 * Step intervals remain durable in WearLocalStore and are delivered by WearDataLayerSync.
 */
class MainActivity : ComponentActivity(),
    DataClient.OnDataChangedListener,
    MessageClient.OnMessageReceivedListener {

    private lateinit var store: WearLocalStore
    private val mainHandler = Handler(Looper.getMainLooper())

    private var todaySteps by mutableIntStateOf(0)
    private var watchSteps by mutableIntStateOf(0)
    private var dailyGoal by mutableIntStateOf(WearLocalStore.DEFAULT_DAILY_GOAL)
    private var healthStatus by mutableStateOf(WearLocalStore.STATUS_NEEDS_PERMISSION)
    private var hasActivityPermission by mutableStateOf(false)
    private var phoneConnected by mutableStateOf(false)
    private var phoneNodeName by mutableStateOf<String?>(null)
    private var lastRemoteSyncMillis by mutableLongStateOf(0L)
    private var activityResumed = false
    private var previousConnection: Boolean? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            hasActivityPermission = granted
            if (granted) {
                WearStepRegistration.register(this)
            } else {
                store.setHealthStatus(WearLocalStore.STATUS_NEEDS_PERMISSION)
            }
            refreshFromStore()
            publishWatchStatus()
        }

    private val stepsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshFromStore()
            refreshRemoteSyncTime()
        }
    }

    private val connectionTicker = object : Runnable {
        override fun run() {
            if (!activityResumed) return
            refreshPhoneConnection()
            mainHandler.postDelayed(this, CONNECTION_POLL_MILLIS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = WearLocalStore(applicationContext)
        hasActivityPermission = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACTIVITY_RECOGNITION
        ) == PackageManager.PERMISSION_GRANTED

        ContextCompat.registerReceiver(
            this,
            stepsReceiver,
            IntentFilter(WearLocalStore.ACTION_STEPS_UPDATED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        setContent {
            MaterialTheme {
                WearHomeScreen(
                    totalSteps = todaySteps,
                    watchSteps = watchSteps,
                    dailyGoal = dailyGoal,
                    healthStatus = healthStatusLabel(healthStatus),
                    hasActivityPermission = hasActivityPermission,
                    phoneConnected = phoneConnected,
                    phoneName = phoneNodeName,
                    lastRemoteSyncMillis = lastRemoteSyncMillis,
                    onGoalChange = ::changeGoal,
                    onRequestPermission = {
                        permissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                    },
                    onSyncNow = ::requestSync
                )
            }
        }

        refreshFromStore()
        refreshRemoteSyncTime()
        if (hasActivityPermission) {
            WearStepRegistration.register(this)
        } else {
            store.setHealthStatus(WearLocalStore.STATUS_NEEDS_PERMISSION)
        }
        publishWatchStatus()
        refreshPhoneConnection()
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true

        // Same listener lifecycle as Garajım: both data and message channels are observed.
        Wearable.getDataClient(this).addListener(this)
        Wearable.getMessageClient(this).addListener(this)
        mainHandler.removeCallbacks(connectionTicker)
        refreshPhoneConnection()
        mainHandler.postDelayed(connectionTicker, CONNECTION_POLL_MILLIS)

        // A listener may have been inactive while the watch app was closed. Replay the latest
        // durable phone settings, then ask the sender to drain its retained local outbox.
        replayCurrentPhoneSettings()
        refreshFromStore()
        refreshRemoteSyncTime()
        WearDataLayerSync.publishLocalState(applicationContext, force = true)
        publishWatchStatus()
    }

    override fun onPause() {
        activityResumed = false
        mainHandler.removeCallbacks(connectionTicker)
        Wearable.getDataClient(this).removeListener(this)
        Wearable.getMessageClient(this).removeListener(this)
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(stepsReceiver) }
        if (::store.isInitialized) store.close()
        super.onDestroy()
    }

    override fun onDataChanged(events: DataEventBuffer) {
        try {
            events.forEach { event ->
                if (event.type != DataEvent.TYPE_CHANGED) return@forEach
                val item = event.dataItem ?: return@forEach
                val path = item.uri?.path ?: return@forEach
                Log.i(TAG, "DL_RECEIVE_EVENT type=CHANGED path=$path")
                if (path.startsWith(SyncPaths.DAILY_GOAL_PREFIX)) {
                    applyPhoneSettings(DataMapItem.fromDataItem(item).dataMap, "live")
                }
            }
        } catch (error: Exception) {
            Log.e(TAG, "Could not process a Data Layer update on the watch.", error)
        } finally {
            events.release()
        }
    }

    override fun onMessageReceived(event: MessageEvent) {
        Log.i(TAG, "DL_MESSAGE_RECEIVED path=${event.path} source=${event.sourceNodeId}")
        when (event.path) {
            SyncPaths.PONG -> {
                lastRemoteSyncMillis = System.currentTimeMillis()
                saveRemoteSyncTime(lastRemoteSyncMillis)
            }
            SyncPaths.PING -> {
                // The background listener service also answers PING; this branch only refreshes UI.
                refreshFromStore()
                refreshRemoteSyncTime()
            }
        }
    }

    private fun replayCurrentPhoneSettings() {
        Wearable.getDataClient(this).getDataItems()
            .addOnSuccessListener { items ->
                try {
                    items.forEach { item ->
                        val path = item.uri?.path ?: return@forEach
                        if (path.startsWith(SyncPaths.DAILY_GOAL_PREFIX)) {
                            applyPhoneSettings(DataMapItem.fromDataItem(item).dataMap, "resume")
                        }
                    }
                } catch (error: Exception) {
                    Log.e(TAG, "Could not replay current phone settings.", error)
                } finally {
                    items.release()
                    refreshFromStore()
                    refreshRemoteSyncTime()
                }
            }
            .addOnFailureListener { error ->
                Log.e(TAG, "Could not load current DataItems from the phone.", error)
            }
    }

    private fun applyPhoneSettings(data: DataMap, origin: String) {
        val source = DeviceSource.fromWireValue(data.getString(SyncDataKeys.UPDATED_BY))
        if (source != DeviceSource.PHONE) return

        val local = store.getSharedSettings()
        val incoming = SharedSettings(
            dailyGoal = data.getInt(SyncDataKeys.DAILY_GOAL),
            updatedAtMillis = data.getLong(SyncDataKeys.UPDATED_AT),
            updatedBy = source,
            autoWalkEnabled = if (data.containsKey(SyncDataKeys.AUTO_WALK_ENABLED))
                data.getBoolean(SyncDataKeys.AUTO_WALK_ENABLED) else local.autoWalkEnabled,
            voiceCoachEnabled = if (data.containsKey(SyncDataKeys.VOICE_COACH_ENABLED))
                data.getBoolean(SyncDataKeys.VOICE_COACH_ENABLED) else local.voiceCoachEnabled,
            profileAge = if (data.containsKey(SyncDataKeys.PROFILE_AGE))
                data.getInt(SyncDataKeys.PROFILE_AGE) else local.profileAge
        )
        if (!incoming.isValid()) {
            Log.w(TAG, "GOAL_REJECT_INVALID origin=$origin goal=${incoming.dailyGoal} revision=${incoming.updatedAtMillis}")
            return
        }

        val changed = store.applySharedSettings(incoming)
        val current = store.getSharedSettings()
        if (changed) {
            Log.i(TAG, "GOAL_APPLIED origin=$origin goal=${incoming.dailyGoal} revision=${incoming.updatedAtMillis}")
            saveRemoteSyncTime(System.currentTimeMillis())
            refreshFromStore()
            publishWatchStatus()
        } else if (current.isValid() && current.updatedBy == DeviceSource.WATCH &&
            current.isNewerThan(incoming)
        ) {
            // If the watch has the newer offline edit, return it to the phone.
            WearDataLayerSync.publishSettings(applicationContext, current)
            Log.i(TAG, "GOAL_LOCAL_NEWER resent goal=${current.dailyGoal} revision=${current.updatedAtMillis}")
        } else {
            Log.i(TAG, "GOAL_ALREADY_CURRENT origin=$origin goal=${current.dailyGoal} revision=${current.updatedAtMillis}")
        }
    }

    private fun changeGoal(delta: Int) {
        val goal = (store.getDailyGoal() + delta).coerceIn(
            WearLocalStore.MIN_DAILY_GOAL,
            WearLocalStore.MAX_DAILY_GOAL
        )
        if (goal == store.getDailyGoal()) return
        store.setDailyGoal(goal)
        val settings = store.getSharedSettings()
        Log.i(TAG, "GOAL_LOCAL_EDIT goal=${settings.dailyGoal} revision=${settings.updatedAtMillis}")
        WearDataLayerSync.publishSettings(applicationContext, settings)
        refreshFromStore()
        publishWatchStatus()
    }

    private fun requestSync() {
        refreshPhoneConnection()
        WearDataLayerSync.publishLocalState(applicationContext, force = true)
        publishWatchStatus()
        refreshFromStore()
        Log.i(TAG, "SYNC_MANUAL_REQUEST connected=$phoneConnected pending outbox retained")
    }

    private fun refreshPhoneConnection() {
        runCatching {
            Wearable.getNodeClient(applicationContext).connectedNodes
                .addOnSuccessListener { nodes: List<Node> ->
                    val connected = nodes.isNotEmpty()
                    val wasConnected = previousConnection
                    phoneConnected = connected
                    phoneNodeName = nodes.firstOrNull()?.displayName
                    previousConnection = connected
                    Log.i(TAG, "DL_NODE_STATE connected=$connected nodes=${nodes.size} name=${phoneNodeName.orEmpty()}")
                    if (connected && wasConnected != true) {
                        WearDataLayerSync.publishLocalState(applicationContext, force = true)
                        publishWatchStatus()
                        replayCurrentPhoneSettings()
                    }
                }
                .addOnFailureListener { error ->
                    phoneConnected = false
                    phoneNodeName = null
                    previousConnection = false
                    Log.e(TAG, "Could not query connected Wear nodes.", error)
                }
        }.onFailure { error ->
            phoneConnected = false
            phoneNodeName = null
            previousConnection = false
            Log.e(TAG, "NodeClient request could not be started.", error)
        }
    }

    private fun refreshFromStore() {
        if (!::store.isInitialized) return
        todaySteps = store.getTodaySteps()
        watchSteps = store.getTodayWatchRawSteps()
        dailyGoal = store.getDailyGoal()
        healthStatus = store.getHealthStatus()
        hasActivityPermission = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACTIVITY_RECOGNITION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun refreshRemoteSyncTime() {
        lastRemoteSyncMillis = getSharedPreferences(STATUS_PREFS, MODE_PRIVATE)
            .getLong(KEY_LAST_REMOTE_SYNC, 0L)
    }

    private fun saveRemoteSyncTime(value: Long) {
        getSharedPreferences(STATUS_PREFS, MODE_PRIVATE).edit()
            .putLong(KEY_LAST_REMOTE_SYNC, value)
            .apply()
        lastRemoteSyncMillis = value
    }

    private fun publishWatchStatus() {
        if (!::store.isInitialized) return
        WearDeviceStatusReporter.publish(applicationContext, store)
    }

    private fun healthStatusLabel(value: String): String = when (value) {
        WearLocalStore.STATUS_REGISTERED -> "Adım takibi aktif"
        WearLocalStore.STATUS_NEEDS_PERMISSION -> "Adım izni gerekli"
        WearLocalStore.STATUS_UNSUPPORTED -> "Saat adım servisini desteklemiyor"
        WearLocalStore.STATUS_ERROR -> "Adım servisi hata verdi"
        else -> "Adım servisi başlatılıyor"
    }

    companion object {
        private const val TAG = "AdimRotamWearLink"
        private const val CONNECTION_POLL_MILLIS = 8_000L
        private const val STATUS_PREFS = "adimrotam_watch_status_local"
        private const val KEY_LAST_REMOTE_SYNC = "last_remote_sync"
    }
}

@Composable
private fun WearHomeScreen(
    totalSteps: Int,
    watchSteps: Int,
    dailyGoal: Int,
    healthStatus: String,
    hasActivityPermission: Boolean,
    phoneConnected: Boolean,
    phoneName: String?,
    lastRemoteSyncMillis: Long,
    onGoalChange: (Int) -> Unit,
    onRequestPermission: () -> Unit,
    onSyncNow: () -> Unit
) {
    val accent = Color(0xFF38E0D0)
    val panel = Color(0xFF101A2A)
    val muted = Color(0xFF91A3B9)
    val progress = (totalSteps.toFloat() / dailyGoal.coerceAtLeast(1)).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF050B15))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "ADIMROTAM",
            color = accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.8.sp
        )
        Text(
            text = if (phoneConnected) "TELEFON BAĞLI" else "TELEFON BAĞLI DEĞİL",
            color = if (phoneConnected) Color(0xFF36C98F) else Color(0xFFFF6878),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold
        )
        if (!phoneName.isNullOrBlank()) {
            Text(text = phoneName, color = muted, fontSize = 10.sp, textAlign = TextAlign.Center)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(panel)
                .padding(vertical = 14.dp, horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("BUGÜN TOPLAM", color = muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = formatCount(totalSteps),
                color = Color.White,
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF26364B))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(accent)
                )
            }
            Text(
                text = "${(progress * 100).toInt()}% · hedef ${formatCount(dailyGoal)}",
                color = muted,
                fontSize = 11.sp
            )
            Text(
                text = "Saat örnekleri: ${formatCount(watchSteps)}",
                color = accent,
                fontSize = 10.sp
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(panel)
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("GÜNLÜK HEDEF", color = muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            Text(formatCount(dailyGoal), color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { onGoalChange(-500) }, modifier = Modifier.weight(1f)) {
                    Text("−500", fontSize = 13.sp)
                }
                Button(onClick = { onGoalChange(500) }, modifier = Modifier.weight(1f)) {
                    Text("+500", fontSize = 13.sp)
                }
            }
        }

        Button(onClick = onSyncNow, modifier = Modifier.fillMaxWidth()) {
            Text("EŞİTLEMEYİ DENE", fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }

        if (!hasActivityPermission) {
            Button(onClick = onRequestPermission, modifier = Modifier.fillMaxWidth()) {
                Text("ADIM İZNİ VER", fontSize = 12.sp)
            }
        }

        Text(healthStatus, color = muted, fontSize = 10.sp, textAlign = TextAlign.Center)
        Text(
            text = "Son telefon verisi: ${formatDateTime(lastRemoteSyncMillis)}",
            color = muted,
            fontSize = 10.sp,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(4.dp))
    }
}

private fun formatCount(value: Int): String =
    String.format(Locale.forLanguageTag("tr-TR"), "%,d", value.coerceAtLeast(0))

private fun formatDateTime(value: Long): String =
    if (value <= 0L) "henüz alınmadı"
    else SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(value))
