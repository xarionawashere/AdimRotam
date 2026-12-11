package com.xarionawashere.adimrotam

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private lateinit var store: LocalFitnessStore
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var pendingAction: String? = null
    private var notificationPermissionPrompted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = LocalFitnessStore(applicationContext)

        var pendingGpxExportName = "AdimRotam-rota"
        var pendingGpxExportPoints = emptyList<WorkoutTrackPoint>()
        val gpxImportLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                performIoTask(
                    task = {
                        val points = contentResolver.openInputStream(uri)?.use { GpxFileCodec.read(it) }
                            ?: error("GPX dosyası okunamadı.")
                        val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')
                            ?.take(80)?.ifBlank { "İçe aktarılan rota" } ?: "İçe aktarılan rota"
                        store.saveFavoriteRoute(name, null, points)
                        Unit
                    },
                    onSuccess = { Toast.makeText(this, "GPX rotası favorilere eklendi.", Toast.LENGTH_LONG).show() },
                    onFailure = { Toast.makeText(this, it.message ?: "GPX dosyası içe aktarılamadı.", Toast.LENGTH_LONG).show() }
                )
            }
        }
        val gpxExportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
            if (uri != null) {
                val exportName = pendingGpxExportName
                val exportPoints = pendingGpxExportPoints.toList()
                performIoTask(
                    task = {
                        contentResolver.openOutputStream(uri)?.use { GpxFileCodec.write(it, exportName, exportPoints) }
                            ?: error("GPX dosyası oluşturulamadı.")
                    },
                    onSuccess = { Toast.makeText(this, "GPX dosyası kaydedildi.", Toast.LENGTH_LONG).show() },
                    onFailure = { Toast.makeText(this, it.message ?: "GPX dosyası dışa aktarılamadı.", Toast.LENGTH_LONG).show() }
                )
            }
        }
        val mapImportLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                performIoTask(
                    task = {
                        OfflineMapRepository.importPackage(applicationContext, uri)
                        Unit
                    },
                    onSuccess = { Toast.makeText(this, "Çevrimdışı harita paketi eklendi.", Toast.LENGTH_LONG).show() },
                    onFailure = { Toast.makeText(this, it.message ?: "Harita paketi içe aktarılamadı.", Toast.LENGTH_LONG).show() }
                )
            }
        }
        val backupExportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) {
                performIoTask(
                    task = {
                        val json = store.exportBackupJson()
                        contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                            it.write(json)
                        } ?: error("Yedek dosyası oluşturulamadı.")
                    },
                    onSuccess = { Toast.makeText(this, "Yerel yedek dosyası kaydedildi.", Toast.LENGTH_LONG).show() },
                    onFailure = { Toast.makeText(this, it.message ?: "Yedek dışa aktarılamadı.", Toast.LENGTH_LONG).show() }
                )
            }
        }
        val backupImportLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                performIoTask(
                    task = {
                        check(store.getActiveWorkout() == null) {
                            "Geri yüklemeden önce aktif yürüyüşü bitir."
                        }
                        check(!store.isTrackingEnabled()) {
                            "Geri yüklemeden önce adım takibini kapat."
                        }
                        val json = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                            ?: error("Yedek dosyası okunamadı.")
                        store.restoreBackupJson(json)
                        StepWidgetProvider.refreshAll(applicationContext)
                    },
                    onSuccess = { Toast.makeText(this, "Yedek geri yüklendi. Mevcut yerel verilerin yerine geçti.", Toast.LENGTH_LONG).show() },
                    onFailure = { Toast.makeText(this, it.message ?: "Yedek geri yüklenemedi.", Toast.LENGTH_LONG).show() }
                )
            }
        }

        val activeWorkoutAtLaunch = store.getActiveWorkout()
        if (store.isTrackingEnabled() && hasActivityRecognitionPermission()) {
            startTrackingService(StepTrackingService.ACTION_ENABLE_TRACKING)
        } else {
            if (store.isTrackingEnabled() && !hasActivityRecognitionPermission()) {
                store.setTrackingEnabled(false)
            }
            // Recover a non-paused walk after the user reopens the app, even if step counting
            // was declined but location-based walking is still permitted.
            if (activeWorkoutAtLaunch != null && !activeWorkoutAtLaunch.isPaused) {
                startTrackingService(StepTrackingService.ACTION_RESTORE_SERVICE)
            }
        }

        setContent {
            AdimRotamApp(
                store = store,
                onEnableTracking = { enableStepTracking() },
                onDisableTracking = {
                    store.setTrackingEnabled(false)
                    startTrackingService(StepTrackingService.ACTION_DISABLE_TRACKING)
                },
                onStartWalk = { startWalking() },
                onPauseWalk = { sendServiceAction(StepTrackingService.ACTION_PAUSE_WORKOUT) },
                onResumeWalk = { sendServiceAction(StepTrackingService.ACTION_RESUME_WORKOUT) },
                onFinishWalk = { sendServiceAction(StepTrackingService.ACTION_FINISH_WORKOUT) },
                onImportGpx = { gpxImportLauncher.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "*/*")) },
                onExportGpx = { name, points ->
                    pendingGpxExportName = name
                    pendingGpxExportPoints = points.toList()
                    val safeName = name.replace(Regex("[^A-Za-z0-9_-]"), "_").take(60).ifBlank { "AdimRotam-rota" }
                    gpxExportLauncher.launch("$safeName.gpx")
                },
                onImportMap = { mapImportLauncher.launch(arrayOf("*/*")) },
                onBackupExport = { backupExportLauncher.launch("adimrotam-yedek.json") },
                onBackupImport = {
                    when {
                        store.getActiveWorkout() != null -> Toast.makeText(
                            this, "Geri yüklemeden önce aktif yürüyüşü bitir.", Toast.LENGTH_LONG
                        ).show()
                        store.isTrackingEnabled() -> Toast.makeText(
                            this, "Geri yüklemeden önce adım takibini kapat.", Toast.LENGTH_LONG
                        ).show()
                        else -> backupImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                },
                onEnableHeartRate = { requestHeartRatePermission() },
                onShareWorkout = { workout ->
                    runCatching { ShareCardGenerator.share(this, workout) }
                        .onFailure { Toast.makeText(this, it.message ?: "Paylaşım kartı oluşturulamadı.", Toast.LENGTH_LONG).show() }
                }
            )
        }
    }

    private fun performIoTask(
        task: () -> Unit,
        onSuccess: () -> Unit,
        onFailure: (Throwable) -> Unit
    ) {
        try {
            ioExecutor.execute {
                val result = runCatching { task() }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    result.fold({ onSuccess() }, onFailure)
                }
            }
        } catch (error: RejectedExecutionException) {
            if (!isDestroyed) onFailure(error)
        }
    }

    override fun onDestroy() {
        ioExecutor.shutdown()
        super.onDestroy()
    }

    private fun enableStepTracking() {
        if (requestNotificationPermissionIfNeeded(StepTrackingService.ACTION_ENABLE_TRACKING)) return
        enableStepTrackingAfterNotificationPermission()
    }

    private fun enableStepTrackingAfterNotificationPermission() {
        if (hasActivityRecognitionPermission()) {
            startTrackingService(StepTrackingService.ACTION_ENABLE_TRACKING)
            return
        }
        pendingAction = StepTrackingService.ACTION_ENABLE_TRACKING
        requestPermissions(
            arrayOf(Manifest.permission.ACTIVITY_RECOGNITION),
            REQUEST_ACTIVITY_RECOGNITION
        )
    }

    private fun startWalking() {
        if (requestNotificationPermissionIfNeeded(StepTrackingService.ACTION_START_WORKOUT)) return
        startWalkingAfterNotificationPermission()
    }

    private fun startWalkingAfterNotificationPermission() {
        if (hasActivityRecognitionPermission()) {
            requestLocationThenStartWalk()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            pendingAction = StepTrackingService.ACTION_START_WORKOUT
            requestPermissions(
                arrayOf(Manifest.permission.ACTIVITY_RECOGNITION),
                REQUEST_ACTIVITY_RECOGNITION
            )
        } else {
            requestLocationThenStartWalk()
        }
    }

    /**
     * Android 13+ hides foreground-service notifications from the notification drawer if this
     * permission is denied. Tracking may still run, so denial must not block the selected action.
     */
    private fun requestNotificationPermissionIfNeeded(action: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED ||
            notificationPermissionPrompted
        ) {
            return false
        }
        pendingAction = action
        requestPermissions(
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            REQUEST_NOTIFICATIONS
        )
        return true
    }

    private fun requestLocationThenStartWalk() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startTrackingService(StepTrackingService.ACTION_START_WORKOUT)
            return
        }
        pendingAction = StepTrackingService.ACTION_START_WORKOUT
        requestPermissions(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ),
            REQUEST_LOCATION
        )
    }

    @Deprecated("Uses the platform permission callback to keep the project dependency-light.")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val action = pendingAction ?: return

        when (requestCode) {
            REQUEST_NOTIFICATIONS -> {
                pendingAction = null
                val notificationGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                notificationPermissionPrompted = !notificationGranted
                if (!notificationGranted) {
                    Toast.makeText(
                        this,
                        "Bildirim izni verilmedi. Takip çalışabilir ancak Android 13+ bildirim panelinde gösterilmeyebilir.",
                        Toast.LENGTH_LONG
                    ).show()
                }
                when (action) {
                    StepTrackingService.ACTION_ENABLE_TRACKING ->
                        enableStepTrackingAfterNotificationPermission()
                    StepTrackingService.ACTION_START_WORKOUT ->
                        startWalkingAfterNotificationPermission()
                }
            }

            REQUEST_ACTIVITY_RECOGNITION -> {
                pendingAction = null
                val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
                if (action == StepTrackingService.ACTION_ENABLE_TRACKING) {
                    if (granted || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        startTrackingService(StepTrackingService.ACTION_ENABLE_TRACKING)
                    } else {
                        Toast.makeText(
                            this,
                            "Adım sayımı için fiziksel aktivite izni gerekiyor.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                } else if (action == StepTrackingService.ACTION_START_WORKOUT) {
                    // Time/GPS tracking can still work if activity recognition is denied.
                    requestLocationThenStartWalk()
                }
            }

            REQUEST_LOCATION -> {
                pendingAction = null
                val hasLocation = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED
                if (hasLocation || hasActivityRecognitionPermission()) {
                    startTrackingService(StepTrackingService.ACTION_START_WORKOUT)
                } else {
                    Toast.makeText(
                        this,
                        "Yürüyüş kaydı için konum veya fiziksel aktivite izni gerekiyor.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            REQUEST_HEART_RATE -> {
                pendingAction = null
                if (checkSelfPermission(Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED) {
                    enableHeartRateForActiveWorkout()
                } else {
                    Toast.makeText(this, "Nabız sensörü izni verilmedi.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun requestHeartRatePermission() {
        if (checkSelfPermission(Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED) {
            enableHeartRateForActiveWorkout()
            return
        }
        pendingAction = StepTrackingService.ACTION_ENABLE_HEART_RATE
        requestPermissions(arrayOf(Manifest.permission.BODY_SENSORS), REQUEST_HEART_RATE)
    }

    private fun enableHeartRateForActiveWorkout() {
        val active = store.getActiveWorkout()
        if (active != null && !active.isPaused) {
            startTrackingService(StepTrackingService.ACTION_ENABLE_HEART_RATE)
        } else {
            Toast.makeText(
                this,
                "Nabız izni hazır. Sensör, aktif ve devam eden yürüyüş sırasında kullanılır.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun hasActivityRecognitionPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED

    private fun startTrackingService(action: String) {
        val intent = Intent(this, StepTrackingService::class.java).setAction(action)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
    }

    private fun sendServiceAction(action: String) = startTrackingService(action)

    companion object {
        private const val REQUEST_ACTIVITY_RECOGNITION = 4101
        private const val REQUEST_LOCATION = 4102
        private const val REQUEST_NOTIFICATIONS = 4103
        private const val REQUEST_HEART_RATE = 4104
    }
}

private val NightNavy = Color(0xFF07152E)
private val DeepNavy = Color(0xFF0B2340)
private val CardNavy = Color(0xFF102945)
private val Turquoise = Color(0xFF40E6D1)
private val SkyBlue = Color(0xFF49B8F5)
private val SoftWhite = Color(0xFFF4F8FF)
private val MutedBlue = Color(0xFFA4B5CB)
private val StepGreen = Color(0xFF55D99A)

private data class DashboardSnapshot(
    val steps: Int,
    val goal: Int,
    val trackingEnabled: Boolean,
    val activeWorkout: WorkoutSummary?,
    val recentWorkouts: List<WorkoutSummary>,
    val week: List<DailySteps>,
    val allDays: List<DailySteps>,
    val elapsedSeconds: Long
)

@Composable
private fun AdimRotamApp(
    store: LocalFitnessStore,
    onEnableTracking: () -> Unit,
    onDisableTracking: () -> Unit,
    onStartWalk: () -> Unit,
    onPauseWalk: () -> Unit,
    onResumeWalk: () -> Unit,
    onFinishWalk: () -> Unit,
    onImportGpx: () -> Unit,
    onExportGpx: (String, List<WorkoutTrackPoint>) -> Unit,
    onImportMap: () -> Unit,
    onBackupExport: () -> Unit,
    onBackupImport: () -> Unit,
    onEnableHeartRate: () -> Unit,
    onShareWorkout: (WorkoutSummary) -> Unit
) {
    val appContext = LocalContext.current
    var darkTheme by rememberSaveable { mutableStateOf(true) }
    var selectedTab by rememberSaveable { mutableStateOf(0) }
    var steps by remember { mutableStateOf(0) }
    var goal by remember { mutableStateOf(store.getDailyGoal()) }
    var trackingEnabled by remember { mutableStateOf(store.isTrackingEnabled()) }
    var activeWorkout by remember { mutableStateOf<WorkoutSummary?>(null) }
    var recentWorkouts by remember { mutableStateOf(emptyList<WorkoutSummary>()) }
    var week by remember { mutableStateOf(emptyList<DailySteps>()) }
    var allDays by remember { mutableStateOf(emptyList<DailySteps>()) }
    var elapsedSeconds by remember { mutableStateOf(0L) }
    var finishConfirmation by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(store) {
        while (true) {
            // Database reads happen away from the UI thread so sensor writes and larger histories
            // cannot block Compose rendering or touch input.
            val snapshot = withContext(Dispatchers.IO) {
                val active = store.getActiveWorkout()
                DashboardSnapshot(
                    steps = store.getStepsForDay(),
                    goal = store.getDailyGoal(),
                    trackingEnabled = store.isTrackingEnabled(),
                    activeWorkout = active,
                    recentWorkouts = store.getRecentWorkouts(200),
                    week = store.getLastSevenDays(),
                    allDays = store.getAllDailySteps(),
                    elapsedSeconds = active?.let {
                        store.getWorkoutElapsedSeconds(it.id)
                    } ?: 0L
                )
            }
            steps = snapshot.steps
            goal = snapshot.goal
            trackingEnabled = snapshot.trackingEnabled
            activeWorkout = snapshot.activeWorkout
            recentWorkouts = snapshot.recentWorkouts
            week = snapshot.week
            allDays = snapshot.allDays
            elapsedSeconds = snapshot.elapsedSeconds
            delay(1_500L)
        }
    }

    AdimRotamTheme(darkTheme = darkTheme) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp
                ) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Text("⌂", fontSize = 21.sp) },
                        label = { Text("Bugün") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Text("◷", fontSize = 21.sp) },
                        label = { Text("Geçmiş") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Text("⌖", fontSize = 21.sp) },
                        label = { Text("Rota") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        icon = { Text("⚙", fontSize = 20.sp) },
                        label = { Text("Ayarlar") }
                    )
                }
            }
        ) { scaffoldPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(scaffoldPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 24.dp)
            ) {
                Spacer(Modifier.height(16.dp))
                AppHeader(
                    darkTheme = darkTheme,
                    onThemeToggle = { darkTheme = !darkTheme }
                )
                Spacer(Modifier.height(22.dp))

                when (selectedTab) {
                    0 -> TodayScreen(
                        steps = steps,
                        goal = goal,
                        trackingEnabled = trackingEnabled,
                        activeWorkout = activeWorkout,
                        recentWorkouts = recentWorkouts.take(2),
                        week = week,
                        elapsedSeconds = elapsedSeconds,
                        onEnableTracking = onEnableTracking,
                        onDisableTracking = onDisableTracking,
                        onStartWalk = onStartWalk,
                        onPauseWalk = onPauseWalk,
                        onResumeWalk = onResumeWalk,
                        onFinishWalk = { finishConfirmation = true },
                        onOpenHistory = { selectedTab = 1 }
                    )

                    1 -> HistoryScreen(
                        workouts = recentWorkouts,
                        allDays = allDays,
                        goal = goal,
                        onStartWalk = onStartWalk
                    )

                    2 -> RouteScreen(
                        store = store,
                        workouts = recentWorkouts,
                        activeWorkout = activeWorkout,
                        onImportGpx = onImportGpx,
                        onExportGpx = onExportGpx,
                        onImportMap = onImportMap,
                        onEnableHeartRate = onEnableHeartRate,
                        onShareWorkout = onShareWorkout
                    )

                    else -> SettingsScreen(
                        goal = goal,
                        trackingEnabled = trackingEnabled,
                        onGoalChange = { newGoal ->
                            store.setDailyGoal(newGoal)
                            goal = store.getDailyGoal()
                            StepWidgetProvider.refreshAll(appContext)
                        },
                        onTrackingToggle = {
                            if (trackingEnabled) onDisableTracking() else onEnableTracking()
                        },
                        onBackupExport = onBackupExport,
                        onBackupImport = onBackupImport
                    )
                }

                Spacer(Modifier.height(22.dp))
                Text(
                    text = "ADIMROTAM  •  HER ADIMDA KENDİ ROTAN",
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.1.sp
                )
                Spacer(Modifier.height(8.dp))
            }
        }

        if (finishConfirmation) {
            AlertDialog(
                onDismissRequest = { finishConfirmation = false },
                title = { Text("Yürüyüşü bitir?", fontWeight = FontWeight.Bold) },
                text = {
                    Text("Oturum yerel geçmişine kaydedilecek. Daha sonra süre, mesafe ve adım özetini görebileceksin.")
                },
                confirmButton = {
                    TextButton(onClick = {
                        finishConfirmation = false
                        onFinishWalk()
                        selectedTab = 1
                    }) {
                        Text("Kaydet ve bitir")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { finishConfirmation = false }) {
                        Text("Devam et")
                    }
                },
                containerColor = MaterialTheme.colorScheme.surface
            )
        }
    }
}

@Composable
private fun AdimRotamTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) {
        darkColorScheme(
            primary = Turquoise,
            onPrimary = NightNavy,
            secondary = SkyBlue,
            background = NightNavy,
            surface = DeepNavy,
            surfaceVariant = CardNavy,
            onBackground = SoftWhite,
            onSurface = SoftWhite,
            onSurfaceVariant = MutedBlue,
            outline = Color(0xFF29435F)
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF087F8C),
            onPrimary = Color.White,
            secondary = Color(0xFF176FA6),
            background = Color(0xFFF2F6FB),
            surface = Color.White,
            surfaceVariant = Color(0xFFE6EEF6),
            onBackground = Color(0xFF122943),
            onSurface = Color(0xFF122943),
            onSurfaceVariant = Color(0xFF63768D),
            outline = Color(0xFFD5E0EC)
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable
private fun AppHeader(
    darkTheme: Boolean,
    onThemeToggle: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(Brush.linearGradient(listOf(Turquoise, SkyBlue))),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "AR",
                color = NightNavy,
                fontWeight = FontWeight.Black,
                fontSize = 17.sp,
                letterSpacing = (-0.5).sp
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "AdımRotam",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = "Kendi ritminde ilerle",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }
        FilledTonalButton(
            onClick = onThemeToggle,
            modifier = Modifier.size(44.dp),
            shape = CircleShape,
            contentPadding = PaddingValues(0.dp)
        ) {
            Text(text = if (darkTheme) "☀" else "☾", fontSize = 20.sp)
        }
    }
}

@Composable
private fun TodayScreen(
    steps: Int,
    goal: Int,
    trackingEnabled: Boolean,
    activeWorkout: WorkoutSummary?,
    recentWorkouts: List<WorkoutSummary>,
    week: List<DailySteps>,
    elapsedSeconds: Long,
    onEnableTracking: () -> Unit,
    onDisableTracking: () -> Unit,
    onStartWalk: () -> Unit,
    onPauseWalk: () -> Unit,
    onResumeWalk: () -> Unit,
    onFinishWalk: () -> Unit,
    onOpenHistory: () -> Unit
) {
    val locale = LocalConfiguration.current.locales[0]
    Column {
        Text(
            text = SimpleDateFormat("EEEE, d MMMM", Locale.forLanguageTag("tr-TR"))
                .format(Date()).replaceFirstChar { it.titlecase(Locale.forLanguageTag("tr-TR")) },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Bugün kendin için bir adım at.",
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 23.sp,
            lineHeight = 29.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(18.dp))

        DailyGoalCard(
            steps = steps,
            goal = goal,
            trackingEnabled = trackingEnabled,
            onTrackingClick = if (trackingEnabled) onDisableTracking else onEnableTracking
        )

        Spacer(Modifier.height(13.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StatCard(
                title = "BUGÜNÜN ADIMI",
                value = "%,d".format(locale, steps),
                caption = "Yerel sensör kaydı",
                modifier = Modifier.weight(1f)
            )
            StatCard(
                title = "KAYITLI YÜRÜYÜŞ",
                value = recentWorkouts.size.toString(),
                caption = "Son kayıtlar",
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(25.dp))
        SectionHeading(title = "YÜRÜYÜŞ", action = if (activeWorkout == null) null else "KAYITTA")
        Spacer(Modifier.height(11.dp))
        WorkoutCard(
            workout = activeWorkout,
            elapsedSeconds = elapsedSeconds,
            onStart = onStartWalk,
            onPause = onPauseWalk,
            onResume = onResumeWalk,
            onFinish = onFinishWalk
        )

        Spacer(Modifier.height(25.dp))
        SectionHeading("Son 7 gün")
        Spacer(Modifier.height(12.dp))
        WeeklyActivityCard(days = week, goal = goal)

        Spacer(Modifier.height(25.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Son yürüyüşlerin",
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onOpenHistory) { Text("Tümünü gör") }
        }
        Spacer(Modifier.height(5.dp))
        if (recentWorkouts.isEmpty()) {
            EmptyHistoryCard()
        } else {
            recentWorkouts.forEach { workout ->
                Spacer(Modifier.height(8.dp))
                CompactWorkoutCard(workout)
            }
        }
    }
}

@Composable
private fun DailyGoalCard(
    steps: Int,
    goal: Int,
    trackingEnabled: Boolean,
    onTrackingClick: () -> Unit
) {
    val locale = LocalConfiguration.current.locales[0]
    val progress = calculateStepProgress(steps, goal)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(30.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF113E5D), Color(0xFF092442), Color(0xFF0A1B36))
                )
            )
    ) {
        Column(modifier = Modifier.padding(22.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "BUGÜNÜN ÖZETİ",
                    color = Color(0xFFD0E8F7),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.7.sp,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Turquoise.copy(alpha = 0.13f))
                        .padding(horizontal = 11.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "HEDEF  %,d".format(locale, goal),
                        color = Turquoise,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "%,d".format(locale, steps),
                    color = Color.White,
                    fontSize = 54.sp,
                    lineHeight = 60.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-2.5).sp
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    text = "adım",
                    modifier = Modifier.padding(bottom = 9.dp),
                    color = Color(0xFFD3E6F4),
                    fontSize = 16.sp
                )
            }
            Spacer(Modifier.height(17.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(CircleShape),
                color = Turquoise,
                trackColor = Color.White.copy(alpha = 0.14f)
            )
            Spacer(Modifier.height(9.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "%d%% tamamlandı".format((progress * 100).toInt()),
                    color = Color(0xFFE1EDF8),
                    fontSize = 12.sp
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "%,d adım kaldı".format(locale, remainingSteps(steps, goal)),
                    color = Color(0xFFE1EDF8),
                    fontSize = 12.sp
                )
            }
            Spacer(Modifier.height(16.dp))
            Surface(
                color = Color.White.copy(alpha = 0.08f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (trackingEnabled) "●" else "○",
                        color = if (trackingEnabled) StepGreen else Color(0xFFFFC66D),
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (trackingEnabled) "Arka plan adım takibi açık" else "Adım takibi kapalı",
                            color = Color(0xFFD3E6F4),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (trackingEnabled) {
                                "Başlatılan hizmet bildirimle çalışır."
                            } else {
                                "Önceden atılan adımlar geriye dönük eklenmez."
                            },
                            color = Color(0xFFB6CDE0),
                            fontSize = 10.sp,
                            lineHeight = 14.sp
                        )
                    }
                    TextButton(
                        onClick = onTrackingClick,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = if (trackingEnabled) "Durdur" else "Etkinleştir",
                            color = Turquoise,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkoutCard(
    workout: WorkoutSummary?,
    elapsedSeconds: Long,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onFinish: () -> Unit
) {
    val locale = LocalConfiguration.current.locales[0]
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.linearGradient(listOf(Turquoise, SkyBlue))),
                    contentAlignment = Alignment.Center
                ) {
                    Text("↗", color = NightNavy, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (workout == null) "Yeni bir rota keşfet" else "Yürüyüş devam ediyor",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = if (workout == null) {
                            "Süreyi, adımlarını ve GPS uygunsa rotanı kaydet."
                        } else if (workout.isPaused) {
                            "Kayıt duraklatıldı; süre ve konum örnekleri bekliyor."
                        } else {
                            "Aktif süre ve kabul edilen GPS noktaları kaydediliyor."
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            }

            if (workout == null) {
                Spacer(Modifier.height(17.dp))
                Button(
                    onClick = onStart,
                    modifier = Modifier.fillMaxWidth().height(51.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Turquoise,
                        contentColor = NightNavy
                    )
                ) {
                    Text("Yürüyüşe başla", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(Modifier.width(8.dp))
                    Text("→", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    WorkoutMetric(
                        label = "SÜRE",
                        value = formatDuration(elapsedSeconds),
                        modifier = Modifier.weight(1f)
                    )
                    WorkoutMetric(
                        label = "MESAFE",
                        value = formatDistance(workout.distanceMeters),
                        modifier = Modifier.weight(1f)
                    )
                    WorkoutMetric(
                        label = "ADIM",
                        value = "%,d".format(locale, workout.steps),
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(15.dp))
                Text(
                    text = if (workout.distanceMeters <= 0.0) {
                        "İlk GPS konumu bekleniyor. Konum izni yoksa oturum süre/adım kaydıyla devam eder."
                    } else {
                        "Mesafe, yeterli doğruluğa sahip GPS noktalarından hesaplanır."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Button(
                        onClick = if (workout.isPaused) onResume else onPause,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(if (workout.isPaused) "Devam et" else "Duraklat")
                    }
                    FilledTonalButton(
                        onClick = onFinish,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Bitir ve kaydet")
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkoutMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(15.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp)) {
            Text(
                label,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(6.dp))
            Text(
                value,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun WeeklyActivityCard(days: List<DailySteps>, goal: Int) {
    val locale = LocalConfiguration.current.locales[0]
    val maxValue = maxOf(goal, days.maxOfOrNull { it.steps } ?: 0, 1)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Günlük adımlar",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        "Hedef çizgisi: %,d adım".format(locale, goal),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                }
                Text("7 GÜN", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(15.dp))
            days.forEach { day ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = formatDayLabel(day.dayKey),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        modifier = Modifier.width(38.dp)
                    )
                    LinearProgressIndicator(
                        progress = { (day.steps.toFloat() / maxValue).coerceIn(0f, 1f) },
                        modifier = Modifier.weight(1f).height(7.dp).clip(CircleShape),
                        color = if (day.steps >= goal) StepGreen else MaterialTheme.colorScheme.secondary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                    Text(
                        text = if (day.steps >= 1_000) "%.1fk".format(locale, day.steps / 1_000.0)
                        else day.steps.toString(),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.width(46.dp).padding(start = 8.dp)
                    )
                }
            }
            Text(
                "Takip açılmadan önceki günlere ait geçmiş adım verileri otomatik olarak doldurulmaz.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                modifier = Modifier.padding(top = 9.dp)
            )
        }
    }
}

@Composable
private fun HistoryScreen(
    workouts: List<WorkoutSummary>,
    allDays: List<DailySteps>,
    goal: Int,
    onStartWalk: () -> Unit
) {
    Column {
        Text(
            "Yürüyüş geçmişin",
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(5.dp))
        Text(
            "Tüm oturumlar yalnızca bu cihazdaki yerel veritabanında tutulur.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
        Spacer(Modifier.height(16.dp))
        StepStatisticsSection(
            allDays = allDays,
            workouts = workouts,
            goal = goal
        )
        Spacer(Modifier.height(4.dp))
        if (workouts.isEmpty()) {
            EmptyHistoryCard()
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onStartWalk,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(15.dp)
            ) {
                Text("İlk yürüyüşünü kaydet")
            }
        } else {
            Text(
                text = "${workouts.size} kayıt gösteriliyor",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(8.dp))
            workouts.forEach { workout ->
                Spacer(Modifier.height(9.dp))
                CompactWorkoutCard(workout)
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    goal: Int,
    trackingEnabled: Boolean,
    onGoalChange: (Int) -> Unit,
    onTrackingToggle: () -> Unit,
    onBackupExport: () -> Unit,
    onBackupImport: () -> Unit
 ) {
    val locale = LocalConfiguration.current.locales[0]
    var showRestoreConfirmation by rememberSaveable { mutableStateOf(false) }
    Column {
        Text(
            "Ayarlar",
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(5.dp))
        Text(
            "Hedefini ve cihazındaki takip davranışını kontrol et.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(18.dp))

        SettingsCard(title = "Günlük adım hedefi", subtitle = "Kişisel hedefin her gün için uygulanır.") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = { onGoalChange(goal - 500) },
                    enabled = goal > LocalFitnessStore.MIN_DAILY_GOAL,
                    modifier = Modifier.size(52.dp),
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text("−", fontSize = 25.sp)
                }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "%,d".format(locale, goal),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 27.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text("adım / gün", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                }
                FilledTonalButton(
                    onClick = { onGoalChange(goal + 500) },
                    enabled = goal < LocalFitnessStore.MAX_DAILY_GOAL,
                    modifier = Modifier.size(52.dp),
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text("+", fontSize = 23.sp)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        SettingsCard(
            title = "Arka plan adım takibi",
            subtitle = if (trackingEnabled) {
                "Ön plan hizmeti ve kalıcı bildirimle çalışır. Durdurduğunda yeni adımlar kaydedilmez."
            } else {
                "Uygulama kapalıyken adım kaydetmek için açık olmalıdır."
            }
        ) {
            Button(
                onClick = onTrackingToggle,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(15.dp),
                colors = if (trackingEnabled) {
                    ButtonDefaults.filledTonalButtonColors()
                } else {
                    ButtonDefaults.buttonColors(
                        containerColor = Turquoise,
                        contentColor = NightNavy
                    )
                }
            ) {
                Text(
                    if (trackingEnabled) "Adım takibini durdur" else "Adım takibini etkinleştir",
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        SettingsCard(
            title = "Yerel yedekleme ve geri yükleme",
            subtitle = "Yürüyüşleri, günlük adımları, favori rotaları ve tercihleri tek bir JSON dosyasına dışa aktar. Geri yükleme mevcut yerel kayıtların yerine geçer."
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onBackupExport,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp)
                ) { Text("Yedeği dışa aktar") }
                FilledTonalButton(
                    onClick = { showRestoreConfirmation = true },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp)
                ) { Text("Yedeği geri yükle") }
            }
        }

        Spacer(Modifier.height(12.dp))
        SettingsCard(
            title = "Gizlilik ve çevrimdışı çalışma",
            subtitle = "Hesap, bulut, reklam izleyicisi veya sunucu senkronizasyonu yoktur. Adım verileri, yürüyüş oturumları ve GPS noktaları cihazdaki SQLite veritabanında saklanır. Android sistem yedeklemesi bu uygulama için kapalıdır."
        ) { }

        Spacer(Modifier.height(12.dp))
        SettingsCard(
            title = "Sensör ve konum doğruluğu",
            subtitle = "Adım sayımı cihazın donanımsal step-counter/step-detector sensörüne bağlıdır. GPS mesafesi yalnızca yeterli doğruluktaki konum örneklerinden hesaplanır; GPS kapalıysa yürüyüş süresi ve sensör izin veriyorsa adımlar kaydedilmeye devam eder."
        ) { }
    }
    if (showRestoreConfirmation) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showRestoreConfirmation = false },
            title = { Text("Yedek geri yüklensin mi?") },
            text = {
                Text("Seçtiğin yedek mevcut yerel adımları, yürüyüşleri ve favorileri değiştirir. Geri yüklemeden önce aktif yürüyüşü bitir, adım takibini kapat ve mevcut verilerini yedekle.")
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    showRestoreConfirmation = false
                    onBackupImport()
                }) { Text("Yedek dosyası seç") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showRestoreConfirmation = false }) { Text("İptal") }
            }
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(17.dp)) {
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
            Spacer(Modifier.height(5.dp))
            Text(
                subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
            content()
        }
    }
}

@Composable
private fun CompactWorkoutCard(workout: WorkoutSummary) {
    val locale = LocalConfiguration.current.locales[0]
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    Text("↗", color = MaterialTheme.colorScheme.primary, fontSize = 22.sp)
                }
                Spacer(Modifier.width(11.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        SimpleDateFormat("d MMM yyyy · HH:mm", Locale.forLanguageTag("tr-TR"))
                            .format(Date(workout.startedAtMillis)),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    Text(
                        "Yürüyüş kaydı",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                }
                Text(
                    formatDistance(workout.distanceMeters),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HistoryMetric("Süre", formatDuration(workout.durationSeconds), Modifier.weight(1f))
                HistoryMetric("Adım", "%,d".format(locale, workout.steps), Modifier.weight(1f))
                HistoryMetric("Kalori", "~" + workout.calories, Modifier.weight(1f))
            }
            if (workout.distanceMeters <= 0.0) {
                Text(
                    "Bu oturumda geçerli GPS noktası kaydedilmedi.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
        }
    }
}

@Composable
private fun HistoryMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
        Spacer(Modifier.height(3.dp))
        Text(value, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}

@Composable
private fun StatCard(
    title: String,
    value: String,
    caption: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(15.dp)) {
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.0.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(11.dp))
            Text(
                value,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                lineHeight = 14.sp
            )
        }
    }
}

@Composable
private fun SectionHeading(title: String, action: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f)
        )
        if (action != null) {
            Text(
                action,
                color = MaterialTheme.colorScheme.primary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.9.sp
            )
        }
    }
}

@Composable
private fun EmptyHistoryCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Text("⌁", color = MaterialTheme.colorScheme.primary, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(13.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Henüz yürüyüş kaydın yok",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "İlk yürüyüşünü bitirip kaydettiğinde burada göreceksin.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }
    }
}
