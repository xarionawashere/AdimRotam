package com.xarionawashere.adimrotam.wear

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.ambient.AmbientLifecycleObserver
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.shared.sync.SyncDataKeys
import com.xarionawashere.adimrotam.shared.sync.SyncPaths
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val WearNavy = Color(0xFF050B15)
private val WearPanel = Color(0xFF101A2A)
private val WearTeal = Color(0xFF38E0D0)
private val WearBlue = Color(0xFF55B9FF)
private val WearGreen = Color(0xFF36C98F)
private val WearAmber = Color(0xFFF2BD4B)
private val WearRed = Color(0xFFFF6878)
private val WearMuted = Color(0xFF91A3B9)

class MainActivity : ComponentActivity() {
    private lateinit var store: WearLocalStore
    private lateinit var walkStore: WearWorkoutSessionStore
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activityResumed = false
    private var previousConnection: Boolean? = null

    private var todaySteps by mutableIntStateOf(0)
    private var todayWatchSteps by mutableIntStateOf(0)
    private var dailyGoal by mutableIntStateOf(WearLocalStore.DEFAULT_DAILY_GOAL)
    private var healthStatus by mutableStateOf(WearLocalStore.STATUS_NEEDS_PERMISSION)
    private var walkSession by mutableStateOf(
        WatchWalkSession(false, false, 0L, 0L, 0L, 0, 0, 0L, 0)
    )
    private var elapsedSeconds by mutableLongStateOf(0L)
    private var activeSecondsToday by mutableLongStateOf(0L)
    private var isAmbient by mutableStateOf(false)
    private var phoneConnected by mutableStateOf(false)
    private var phoneNodeName by mutableStateOf<String?>(null)
    private var batteryPercent by mutableIntStateOf(-1)
    private var lastRemoteSyncMillis by mutableLongStateOf(0L)
    private var pendingWalkStart = false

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
                store.setHealthStatus(WearLocalStore.STATUS_REGISTERED)
                healthStatus = WearLocalStore.STATUS_REGISTERED
            } else {
                healthStatus = WearLocalStore.STATUS_NEEDS_PERMISSION
                store.setHealthStatus(healthStatus)
            }
            WearDeviceStatusReporter.publish(this, store)
        }

    private val locationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            // A walk still works without GPS; permission enables the offline exploration map.
            if (pendingWalkStart) {
                pendingWalkStart = false
                startWalkSession()
            }
        }

    private fun startWalkSession() {
        walkStore.start(todayWatchSteps)
        runCatching {
            ContextCompat.startForegroundService(
                this,
                Intent(this, WearWorkoutTrackingService::class.java)
                    .setAction(WearWorkoutTrackingService.ACTION_START)
            )
        }.onFailure { error ->
            Log.e(TAG, "Could not start Health Services walking session.", error)
            walkStore.cancelActiveSession()
        }
        refreshFromStore()
    }

    private val connectionTicker = object : Runnable {
        override fun run() {
            if (!activityResumed) return
            refreshPhoneConnection()
            mainHandler.postDelayed(this, CONNECTION_POLL_MILLIS)
        }
    }

    private val stepsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshFromStore()
            refreshBattery()
            refreshRemoteSyncTime()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = WearLocalStore(applicationContext)
        walkStore = WearWorkoutSessionStore(applicationContext)
        lifecycle.addObserver(ambientObserver)
        refreshFromStore()
        refreshBattery()
        refreshRemoteSyncTime()

        ContextCompat.registerReceiver(
            this,
            stepsReceiver,
            IntentFilter(WearLocalStore.ACTION_STEPS_UPDATED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        setContent {
            MaterialTheme {
                WearAppScreen(
                    steps = todaySteps,
                    watchRawSteps = todayWatchSteps,
                    goal = dailyGoal,
                    status = healthStatus,
                    hasActivityPermission = checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) ==
                        PackageManager.PERMISSION_GRANTED,
                    ambient = isAmbient,
                    phoneConnected = phoneConnected,
                    phoneName = phoneNodeName,
                    batteryPercent = batteryPercent,
                    lastRemoteSyncMillis = lastRemoteSyncMillis,
                    walk = walkSession,
                    elapsedSeconds = elapsedSeconds,
                    activeSecondsToday = activeSecondsToday,
                    onRequestPermission = {
                        permissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                    },
                    onGoalChanged = { change ->
                        store.setDailyGoal((dailyGoal + change).coerceIn(
                            WearLocalStore.MIN_DAILY_GOAL, WearLocalStore.MAX_DAILY_GOAL
                        ))
                        WearDataLayerSync.publishSettings(this, store.getSharedSettings())
                        WearDeviceStatusReporter.publish(this, store)
                        refreshFromStore()
                    },
                    onStartWalk = {
                        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
                            PackageManager.PERMISSION_GRANTED
                        ) {
                            pendingWalkStart = true
                            locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                        } else {
                            startWalkSession()
                        }
                    },
                    onTogglePause = {
                        val remotePhoneWalk = walkSession.remoteWorkout
                            ?.takeIf { it.source == DeviceSource.PHONE && it.status == "IN_PROGRESS" }
                        if (!walkSession.active && remotePhoneWalk != null) {
                            WearDataLayerSync.sendWorkoutCommand(
                                applicationContext, remotePhoneWalk.id,
                                if (remotePhoneWalk.paused) "RESUME" else "PAUSE"
                            )
                        } else {
                            val action = if (walkSession.paused) {
                                WearWorkoutTrackingService.ACTION_RESUME
                            } else {
                                WearWorkoutTrackingService.ACTION_PAUSE
                            }
                            runCatching {
                                ContextCompat.startForegroundService(
                                    this,
                                    Intent(this, WearWorkoutTrackingService::class.java).setAction(action)
                                )
                            }.onFailure { error ->
                                Log.e(TAG, "Could not change Health Services walking state.", error)
                            }
                        }
                        refreshFromStore()
                    },
                    onFinishWalk = {
                        val remotePhoneWalk = walkSession.remoteWorkout
                            ?.takeIf { it.source == DeviceSource.PHONE && it.status == "IN_PROGRESS" }
                        if (!walkSession.active && remotePhoneWalk != null) {
                            WearDataLayerSync.sendWorkoutCommand(
                                applicationContext, remotePhoneWalk.id, "FINISH"
                            )
                        } else {
                            // Let Health Services drain the final sample before saving the watch-owned record.
                            runCatching {
                                ContextCompat.startForegroundService(
                                    this,
                                    Intent(this, WearWorkoutTrackingService::class.java)
                                        .setAction(WearWorkoutTrackingService.ACTION_FINISH)
                                )
                            }.onFailure { error ->
                                Log.e(TAG, "Could not finish Health Services walking session.", error)
                                walkStore.finish(todayWatchSteps)
                            }
                        }
                        refreshFromStore()
                    },
                    onTick = {
                        refreshFromStore()
                    },
                    onRefreshConnection = {
                        refreshPhoneConnection()
                        refreshBattery()
                        refreshRemoteSyncTime()
                    },
                    onOpenWorld = {
                        startActivity(Intent(this, OpenWorldActivity::class.java))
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
        WearDeviceStatusReporter.publish(this, store)
        refreshPhoneConnection()
    }

    override fun onResume() {
        super.onResume()
        if (!::store.isInitialized) return
        activityResumed = true

        // Re-register on each foreground entry: passive monitoring can be lost after permission
        // changes, Health Services restarts, or a process/device lifecycle transition.
        if (checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            WearStepRegistration.register(applicationContext)
        }

        mainHandler.removeCallbacks(connectionTicker)
        refreshFromStore()
        refreshBattery()
        refreshRemoteSyncTime()
        refreshPhoneConnection()
        mainHandler.postDelayed(connectionTicker, CONNECTION_POLL_MILLIS)
        replayCurrentPhoneSettings()
        WearDataLayerSync.publishLocalState(applicationContext, force = true)
        WearDeviceStatusReporter.publish(applicationContext, store)
    }

    override fun onPause() {
        activityResumed = false
        mainHandler.removeCallbacks(connectionTicker)
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(connectionTicker)
        runCatching { unregisterReceiver(stepsReceiver) }
        if (::store.isInitialized) store.close()
        super.onDestroy()
    }

    private fun replayCurrentPhoneSettings() {
        Wearable.getDataClient(this).getDataItems()
            .addOnSuccessListener { items ->
                try {
                    items.forEach { item ->
                        val path = item.uri?.path ?: return@forEach
                        when {
                            // Recover durable ACKs that arrived while the watch app/process was not active.
                            path.startsWith(SyncPaths.ACK + "/") -> {
                                val data = DataMapItem.fromDataItem(item).dataMap
                                val syncId = data.getString(SyncDataKeys.COMMAND_ID)
                                    ?.takeIf { it.isNotBlank() }
                                    ?: data.getString(SyncDataKeys.ID)?.takeIf { it.isNotBlank() }
                                if (syncId != null) {
                                    WearDataLayerSync.handleCommandAck(
                                        applicationContext, syncId, data.getBoolean("accepted", true),
                                        data.getString("message").orEmpty(), item.uri
                                    )
                                    Log.i(TAG, "DL_ACK_REPLAYED syncId=$syncId path=$path")
                                }
                            }
                            path == SyncPaths.DAILY_GOAL -> {
                                applyPhoneSettings(DataMapItem.fromDataItem(item).dataMap, "resume")
                            }
                        }
                    }
                } catch (error: Exception) {
                    android.util.Log.e("AdimRotamWearLink", "Could not replay phone settings.", error)
                } finally {
                    items.release()
                    refreshFromStore()
                    refreshRemoteSyncTime()
                }
            }
            .addOnFailureListener { error ->
                android.util.Log.e("AdimRotamWearLink", "Could not load phone DataItems.", error)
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
        if (!incoming.isValid()) return

        val changed = store.applySharedSettings(incoming)
        val current = store.getSharedSettings()
        if (changed) {
            getSharedPreferences("adimrotam_watch_status_local", MODE_PRIVATE).edit()
                .putLong("last_remote_sync", System.currentTimeMillis()).apply()
            refreshFromStore()
            WearDeviceStatusReporter.publish(applicationContext, store)
            android.util.Log.i("AdimRotamWearLink", "GOAL_APPLIED origin=$origin goal=${incoming.dailyGoal}")
        } else if (current.isValid() && current.updatedBy == DeviceSource.WATCH &&
            current.isNewerThan(incoming)
        ) {
            WearDataLayerSync.publishSettings(applicationContext, current)
        }
    }

    private fun refreshFromStore() {
        if (!::store.isInitialized) return
        todaySteps = store.getTodaySteps()
        todayWatchSteps = store.getTodayWatchRawSteps()
        dailyGoal = store.getDailyGoal()
        healthStatus = store.getHealthStatus()
        walkSession = walkStore.read()
        elapsedSeconds = walkStore.elapsedSeconds()
        activeSecondsToday = walkStore.activeSecondsToday()
    }

    private fun refreshBattery() {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        batteryPercent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else -1
    }

    private fun refreshRemoteSyncTime() {
        lastRemoteSyncMillis = getSharedPreferences("adimrotam_watch_status_local", MODE_PRIVATE)
            .getLong("last_remote_sync", 0L)
    }

    private fun refreshPhoneConnection() {
        runCatching {
            Wearable.getNodeClient(applicationContext).connectedNodes
                .addOnSuccessListener { nodes: List<Node> ->
                    val connected = nodes.isNotEmpty()
                    WearDataLayerSync.publishLinkStatus(applicationContext, connected, if (connected) "connected" else "disconnected")
                    val wasConnected = previousConnection
                    phoneConnected = connected
                    phoneNodeName = nodes.firstOrNull()?.displayName
                    previousConnection = connected
                    if (connected && wasConnected != true) {
                        // Garajım-style reconnect recovery: replay durable local state and
                        // phone settings whenever the phone becomes reachable again.
                        WearDataLayerSync.publishLocalState(applicationContext, force = true)
                        if (::store.isInitialized) {
                            WearDeviceStatusReporter.publish(applicationContext, store)
                        }
                        replayCurrentPhoneSettings()
                    } else if (connected && ::store.isInitialized) {
                        WearDeviceStatusReporter.publish(applicationContext, store)
                    }
                }
                .addOnFailureListener { error ->
                    WearDataLayerSync.publishLinkStatus(applicationContext, false, "node_query_failed")
                    phoneConnected = false
                    phoneNodeName = null
                    previousConnection = false
                    Log.w(TAG, "Could not query connected Wear nodes.", error)
                }
        }.onFailure { error ->
            WearDataLayerSync.publishLinkStatus(applicationContext, false, "node_query_failed")
            phoneConnected = false
            phoneNodeName = null
            previousConnection = false
            Log.w(TAG, "Could not start NodeClient request.", error)
        }
    }
}

@Composable
private fun WearAppScreen(
    steps: Int,
    watchRawSteps: Int,
    goal: Int,
    status: String,
    hasActivityPermission: Boolean,
    ambient: Boolean,
    phoneConnected: Boolean,
    phoneName: String?,
    batteryPercent: Int,
    lastRemoteSyncMillis: Long,
    walk: WatchWalkSession,
    elapsedSeconds: Long,
    activeSecondsToday: Long,
    onRequestPermission: () -> Unit,
    onGoalChanged: (Int) -> Unit,
    onStartWalk: () -> Unit,
    onTogglePause: () -> Unit,
    onFinishWalk: () -> Unit,
    onTick: () -> Unit,
    onRefreshConnection: () -> Unit,
    onOpenWorld: () -> Unit
) {
    var selectedPage by remember { mutableIntStateOf(0) }
    val latestPage by rememberUpdatedState(selectedPage)
    val haptics = LocalHapticFeedback.current

    LaunchedEffect(Unit) {
        var seconds = 0
        while (true) {
            delay(1_000L)
            onTick()
            seconds += 1
            if (seconds % 15 == 0) onRefreshConnection()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WearNavy)
            .pointerInput(Unit) {
                var dragTotal = 0f
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, dragAmount ->
                        dragTotal += dragAmount
                        change.consume()
                    },
                    onDragEnd = {
                        if (!ambient) {
                            if (dragTotal < -42f) selectedPage = (latestPage + 1) % 5
                            else if (dragTotal > 42f) selectedPage = (latestPage + 4) % 5
                        }
                        dragTotal = 0f
                    },
                    onDragCancel = { dragTotal = 0f }
                )
            }
    ) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(targetState = selectedPage, label = "wear-main-pages") { page ->
                when (page) {
                    0 -> StepHomePage(
                        steps = steps,
                        goal = goal,
                        phoneConnected = phoneConnected,
                        ambient = ambient,
                        onOpenGoal = { selectedPage = 4 }
                    )
                    1 -> WalkPage(
                        watchRawSteps = watchRawSteps,
                        walk = walk,
                        elapsedSeconds = elapsedSeconds,
                        ambient = ambient,
                        onStart = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onStartWalk()
                        },
                        onPause = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onTogglePause()
                        },
                        onFinish = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onFinishWalk()
                        },
                        onOpenWorld = onOpenWorld
                    )
                    2 -> TodaySummaryPage(
                        steps = steps,
                        watchRawSteps = watchRawSteps,
                        goal = goal,
                        walk = walk,
                        elapsedSeconds = elapsedSeconds,
                        activeSecondsToday = activeSecondsToday,
                        status = status
                    )
                    3 -> WatchConnectionPage(
                        connected = phoneConnected,
                        phoneName = phoneName,
                        batteryPercent = batteryPercent,
                        lastSyncMillis = lastRemoteSyncMillis,
                        status = status,
                        ambient = ambient,
                        onRefresh = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onRefreshConnection()
                        }
                    )
                    else -> GoalPage(
                        goal = goal,
                        ambient = ambient,
                        hasActivityPermission = hasActivityPermission,
                        status = status,
                        onGoalChanged = { delta ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onGoalChanged(delta)
                        },
                        onRequestPermission = onRequestPermission
                    )
                }
            }
        }
        PageIndicator(selectedPage = selectedPage, ambient = ambient)
    }
}

@Composable
private fun StepHomePage(
    steps: Int,
    goal: Int,
    phoneConnected: Boolean,
    ambient: Boolean,
    onOpenGoal: () -> Unit
) {
    val rawProgress = (steps.toFloat() / goal.coerceAtLeast(1)).coerceIn(0f, 1f)
    val progress by animateFloatAsState(
        targetValue = rawProgress,
        animationSpec = tween(if (ambient) 0 else 480),
        label = "goal-progress"
    )
    val animatedSteps by animateIntAsState(
        targetValue = steps,
        animationSpec = tween(if (ambient) 0 else 420),
        label = "steps-count"
    )
    val remaining = (goal - steps).coerceAtLeast(0)
    val estimatedDistanceKm = steps * 0.75 / 1_000.0
    val calories = (steps * 0.04).toInt()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 11.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Image(
                painter = painterResource(id = R.drawable.adimrotam_logo),
                contentDescription = "AdımRotam logosu",
                modifier = Modifier.size(25.dp).clip(RoundedCornerShape(8.dp))
            )
            Spacer(Modifier.width(6.dp))
            Text("AdımRotam", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier.size(7.dp).background(
                    if (phoneConnected) WearGreen else WearRed, CircleShape
                )
            )
        }
        Spacer(Modifier.height(4.dp))
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(124.dp)) {
            CircularProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxSize(),
                strokeWidth = 8.dp
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(formatCount(animatedSteps), fontSize = 27.sp, fontWeight = FontWeight.ExtraBold, color = WearTeal)
                Text("ADIM", fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp, color = WearMuted)
                Spacer(Modifier.height(2.dp))
                Text("${(progress * 100).toInt()}%", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            if (remaining == 0) "Hedef tamamlandı ✦" else "${formatCount(remaining)} adım kaldı",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (remaining == 0) WearGreen else Color.White
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TinyMetric("MESAFE", formatDistance(estimatedDistanceKm), WearBlue, Modifier.weight(1f))
            TinyMetric("KALORİ", "~$calories", WearAmber, Modifier.weight(1f))
            TinyMetric("HEDEF", "${(progress * 100).toInt()}%", WearTeal, Modifier.weight(1f))
        }
        Spacer(Modifier.height(6.dp))
        if (!ambient) {
            Button(onClick = onOpenGoal, modifier = Modifier.fillMaxWidth().height(36.dp)) {
                Text("Günlük hedef  ·  ›", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun WalkPage(
    watchRawSteps: Int,
    walk: WatchWalkSession,
    elapsedSeconds: Long,
    ambient: Boolean,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onFinish: () -> Unit,
    onOpenWorld: () -> Unit
) {
    val remotePhoneWalk = walk.remoteWorkout?.takeIf { it.source == DeviceSource.PHONE }
    val remoteActive = remotePhoneWalk?.status == "IN_PROGRESS"
    val displayedActive = walk.active || remoteActive
    val displayedPaused = if (walk.active) walk.paused else remotePhoneWalk?.paused == true
    val workoutSteps = when {
        walk.active -> (watchRawSteps - walk.startSteps).coerceAtLeast(0)
        remotePhoneWalk != null -> remotePhoneWalk.steps
        else -> walk.lastSteps
    }
    val seconds = when {
        walk.active -> elapsedSeconds
        remotePhoneWalk != null -> remotePhoneWalk.durationSeconds
        else -> walk.lastDurationSeconds
    }
    val distanceKm = when {
        remotePhoneWalk != null -> remotePhoneWalk.distanceMeters / 1_000.0
        else -> workoutSteps * 0.75 / 1_000.0
    }
    val pace = if (distanceKm >= 0.05) seconds / distanceKm / 60.0 else null

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("AKTİF YÜRÜYÜŞ", fontSize = 10.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold, color = WearTeal)
        Spacer(Modifier.height(5.dp))
        Text(
            if (displayedActive && displayedPaused) "Duraklatıldı" else if (displayedActive) "Yürüyüş sürüyor" else "Harekete hazır mısın?",
            fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White
        )
        Spacer(Modifier.height(5.dp))
        Text(formatDuration(seconds), fontSize = 33.sp, fontWeight = FontWeight.ExtraBold, color = WearBlue)
        Text("süre", fontSize = 10.sp, color = WearMuted)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
            TinyMetric("ADIM", formatCount(workoutSteps), WearTeal, Modifier.weight(1f))
            TinyMetric("MESAFE", formatDistance(distanceKm), WearBlue, Modifier.weight(1f))
        }
        Spacer(Modifier.height(7.dp))
        TinyMetric(
            "TAHMİNİ TEMPO",
            pace?.let { "${String.format(Locale.forLanguageTag("tr-TR"), "%.1f", it)} dk/km" } ?: "—",
            WearAmber,
            Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
        if (!displayedActive) {
            if (!ambient) {
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth().height(44.dp)) {
                    Text("▶  Yürüyüşe başla", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            val lastSteps = remotePhoneWalk?.steps ?: walk.lastSteps
            val lastDuration = remotePhoneWalk?.durationSeconds ?: walk.lastDurationSeconds
            if (lastDuration > 0L) {
                Spacer(Modifier.height(5.dp))
                Text("Son yürüyüş: ${formatCount(lastSteps)} adım", fontSize = 10.sp, color = WearMuted)
            }
        } else if (!ambient) {
            Button(onClick = onPause, modifier = Modifier.fillMaxWidth().height(41.dp)) {
                Text(if (displayedPaused) "▶  Devam et" else "Ⅱ  Duraklat", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(5.dp))
            Button(onClick = onFinish, modifier = Modifier.fillMaxWidth().height(39.dp)) {
                Text("■  Yürüyüşü bitir", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(8.dp))
        if (!ambient) {
            Button(onClick = onOpenWorld, modifier = Modifier.fillMaxWidth().height(44.dp)) {
                Text("Açık Dünya haritasını aç", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text("Gerçek harita · canlı GPS · yürüyüş rotası", fontSize = 9.sp, color = WearMuted, textAlign = TextAlign.Center)
    }
}

@Composable
private fun TodaySummaryPage(
    steps: Int,
    watchRawSteps: Int,
    goal: Int,
    walk: WatchWalkSession,
    elapsedSeconds: Long,
    activeSecondsToday: Long,
    status: String
) {
    val calories = (steps * 0.04).toInt()
    val workoutSteps = if (walk.active) (watchRawSteps - walk.startSteps).coerceAtLeast(0) else walk.lastSteps
    val distanceKm = steps * 0.75 / 1_000.0

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("BUGÜN", fontSize = 10.sp, letterSpacing = 1.6.sp, color = WearTeal, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(formatCount(steps), fontSize = 31.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
        Text("toplam adım", fontSize = 11.sp, color = WearMuted)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            TinyMetric("AKTİF SÜRE", formatDuration(activeSecondsToday), WearBlue, Modifier.weight(1f))
            TinyMetric("KALORİ", "~$calories", WearAmber, Modifier.weight(1f))
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            TinyMetric("MESAFE", formatDistance(distanceKm), WearTeal, Modifier.weight(1f))
            TinyMetric("HEDEF", "${(steps * 100L / goal.coerceAtLeast(1)).coerceAtMost(999)}%", WearBlue, Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Panel {
            Text("Son yürüyüş", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(3.dp))
            Text(
                if (walk.active) "Devam ediyor · ${formatCount(workoutSteps)} adım"
                else if (walk.lastDurationSeconds > 0L) "${formatDuration(walk.lastDurationSeconds)} · ${formatCount(walk.lastSteps)} adım"
                else "Henüz tamamlanmış yürüyüş yok",
                fontSize = 10.sp, color = WearMuted
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(healthStatusLabel(status), fontSize = 10.sp, color = if (status == WearLocalStore.STATUS_REGISTERED) WearGreen else WearAmber)
    }
}

@Composable
private fun WatchConnectionPage(
    connected: Boolean,
    phoneName: String?,
    batteryPercent: Int,
    lastSyncMillis: Long,
    status: String,
    ambient: Boolean,
    onRefresh: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("SAAT DURUMU", fontSize = 10.sp, letterSpacing = 1.5.sp, color = WearTeal, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Box(modifier = Modifier.size(10.dp).background(if (connected) WearGreen else WearRed, CircleShape))
        Spacer(Modifier.height(5.dp))
        Text(if (connected) "Telefon bağlı" else "Telefon bağlı değil", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = if (connected) WearGreen else WearRed)
        Text(phoneName ?: "Yerel kayıt açık", fontSize = 10.sp, color = WearMuted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            TinyMetric("SAAT PİLİ", if (batteryPercent >= 0) "$batteryPercent%" else "—", if (batteryPercent in 0..15) WearAmber else WearGreen, Modifier.weight(1f))
            TinyMetric("HEDEF", "Yerel", WearBlue, Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Panel {
            Text("Son telefon iletişimi", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(3.dp))
            Text(formatDateTime(lastSyncMillis), fontSize = 10.sp, color = WearMuted)
            Spacer(Modifier.height(7.dp))
            Text(healthStatusLabel(status), fontSize = 10.sp, color = if (status == WearLocalStore.STATUS_REGISTERED) WearGreen else WearAmber)
        }
        Spacer(Modifier.height(8.dp))
        Text("Veriler bu saatte yerel olarak korunur. Bağlantı geri gelince Data Layer eşitlemesi devam eder.", fontSize = 9.sp, lineHeight = 12.sp, color = WearMuted, textAlign = TextAlign.Center)
        if (!ambient) {
            Spacer(Modifier.height(7.dp))
            Button(onClick = onRefresh, modifier = Modifier.fillMaxWidth().height(36.dp)) {
                Text("↻  Durumu yenile", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun GoalPage(
    goal: Int,
    ambient: Boolean,
    hasActivityPermission: Boolean,
    status: String,
    onGoalChanged: (Int) -> Unit,
    onRequestPermission: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("GÜNLÜK HEDEF", fontSize = 10.sp, letterSpacing = 1.5.sp, color = WearTeal, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(9.dp))
        Text(formatCount(goal), fontSize = 29.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
        Text("adım / gün", fontSize = 11.sp, color = WearMuted)
        Spacer(Modifier.height(10.dp))
        if (!ambient) {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { onGoalChanged(-500) },
                    enabled = goal > WearLocalStore.MIN_DAILY_GOAL,
                    modifier = Modifier.weight(1f).height(41.dp)
                ) { Text("−500", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                Button(
                    onClick = { onGoalChanged(500) },
                    enabled = goal < WearLocalStore.MAX_DAILY_GOAL,
                    modifier = Modifier.weight(1f).height(41.dp)
                ) { Text("+500", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.height(6.dp))
            Text("Hedef değişikliği telefona senkronize edilir.", fontSize = 9.sp, color = WearMuted, textAlign = TextAlign.Center)
            if (!hasActivityPermission) {
                Spacer(Modifier.height(6.dp))
                Button(onClick = onRequestPermission, modifier = Modifier.fillMaxWidth().height(38.dp)) {
                    Text("Etkinlik iznini ver", fontSize = 10.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(healthStatusLabel(status), fontSize = 10.sp, color = if (status == WearLocalStore.STATUS_REGISTERED) WearGreen else WearAmber)
    }
}

@Composable
private fun TinyMetric(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.clip(RoundedCornerShape(15.dp)).background(WearPanel).padding(horizontal = 7.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, fontSize = 8.sp, letterSpacing = 0.35.sp, fontWeight = FontWeight.Bold, color = WearMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(3.dp))
        Text(value, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(WearPanel).padding(11.dp)
    ) { content() }
}

@Composable
private fun PageIndicator(selectedPage: Int, ambient: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().height(15.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(5) { index ->
            Box(
                modifier = Modifier
                    .padding(horizontal = 3.dp)
                    .size(if (index == selectedPage) 6.dp else 4.dp)
                    .background(
                        when {
                            index == selectedPage -> WearTeal
                            ambient -> Color.DarkGray
                            else -> WearMuted.copy(alpha = 0.55f)
                        },
                        CircleShape
                    )
            )
        }
    }
}

private fun formatCount(value: Int): String = "%,d".format(Locale.forLanguageTag("tr-TR"), value.coerceAtLeast(0))

private fun formatDuration(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val hours = safe / 3_600L
    val minutes = (safe % 3_600L) / 60L
    val secs = safe % 60L
    return if (hours > 0L) String.format(Locale.forLanguageTag("tr-TR"), "%d:%02d:%02d", hours, minutes, secs)
    else String.format(Locale.forLanguageTag("tr-TR"), "%02d:%02d", minutes, secs)
}

private fun formatDistance(kilometers: Double): String =
    if (kilometers >= 1.0) "${String.format(Locale.forLanguageTag("tr-TR"), "%.1f", kilometers)} km"
    else "${String.format(Locale.forLanguageTag("tr-TR"), "%.0f", kilometers * 1_000.0)} m"

private fun formatDateTime(value: Long): String {
    if (value <= 0L) return "Henüz yok"
    return runCatching { SimpleDateFormat("d MMM, HH:mm", Locale.forLanguageTag("tr-TR")).format(Date(value)) }
        .getOrDefault("—")
}

private fun healthStatusLabel(value: String): String = when (value) {
    WearLocalStore.STATUS_NEEDS_PERMISSION -> "Etkinlik izni gerekli"
    WearLocalStore.STATUS_UNSUPPORTED -> "Adım verisi desteklenmiyor"
    WearLocalStore.STATUS_ERROR -> "Health Services hatası"
    WearLocalStore.STATUS_REGISTERED -> "Pasif adım takibi hazır"
    else -> "Yerel kayıt etkin"
}

private const val TAG = "AdimRotamWearLink"
private const val CONNECTION_POLL_MILLIS = 8_000L
