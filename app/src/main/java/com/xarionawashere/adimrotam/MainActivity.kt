package com.xarionawashere.adimrotam

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.xarionawashere.adimrotam.data.local.LocalFitnessStore
import com.xarionawashere.adimrotam.data.repository.FitnessRepository
import com.xarionawashere.adimrotam.domain.model.WorkoutTrackPoint
import com.xarionawashere.adimrotam.ui.navigation.AdimRotamApp
import com.google.android.gms.wearable.Wearable
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

class MainActivity : ComponentActivity() {

    private lateinit var store: FitnessRepository
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val syncMonitorHandler = Handler(Looper.getMainLooper())
    @Volatile private var syncMonitorActive = false
    private var syncMonitorGeneration = 0
    private var previouslyConnectedToWatch: Boolean? = null
    private var pendingAction: String? = null
    private var notificationPermissionPrompted = false

    /** Mirrors Garajim: while the phone app is foregrounded, detect watch reconnection and request catch-up. */
    private val watchConnectionPoller = object : Runnable {
        override fun run() {
            if (!syncMonitorActive || !::store.isInitialized) return
            val generation = syncMonitorGeneration
            runCatching {
                Wearable.getNodeClient(applicationContext).connectedNodes.addOnCompleteListener { task ->
                    if (!syncMonitorActive || generation != syncMonitorGeneration) return@addOnCompleteListener
                    if (task.isSuccessful) {
                        val connected = !task.result.isNullOrEmpty()
                        if (connected && previouslyConnectedToWatch == false) {
                            PhoneDataLayerSync.requestWatchReplay(applicationContext)
                        }
                        previouslyConnectedToWatch = connected
                    }
                    if (syncMonitorActive && generation == syncMonitorGeneration) {
                        syncMonitorHandler.postDelayed(this, 15_000L)
                    }
                }
            }.onFailure {
                if (syncMonitorActive && generation == syncMonitorGeneration) {
                    syncMonitorHandler.postDelayed(this, 15_000L)
                }
            }
        }
    }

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
                        val json = contentResolver.openInputStream(uri)?.use { input ->
                            LocalBackupFileReader.readUtf8(input)
                        } ?: error("Yedek dosyası okunamadı.")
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
                onPauseWalk = { controlActiveWorkout("PAUSE", StepTrackingService.ACTION_PAUSE_WORKOUT) },
                onResumeWalk = { controlActiveWorkout("RESUME", StepTrackingService.ACTION_RESUME_WORKOUT) },
                onFinishWalk = { controlActiveWorkout("FINISH", StepTrackingService.ACTION_FINISH_WORKOUT) },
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
                onShareWorkout = { workout ->
                    runCatching { ShareCardGenerator.share(this, workout) }
                        .onFailure { Toast.makeText(this, it.message ?: "Paylaşım kartı oluşturulamadı.", Toast.LENGTH_LONG).show() }
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        if (::store.isInitialized) {
            // Prioritize watch catch-up before queueing the phone's potentially large local replay.
            PhoneDataLayerSync.requestWatchReplay(applicationContext)
            PhoneDataLayerSync.publishLocalState(applicationContext)
            syncMonitorGeneration += 1
            syncMonitorActive = true
            syncMonitorHandler.removeCallbacks(watchConnectionPoller)
            syncMonitorHandler.post(watchConnectionPoller)
        }
    }

    override fun onPause() {
        syncMonitorActive = false
        syncMonitorGeneration += 1
        syncMonitorHandler.removeCallbacks(watchConnectionPoller)
        super.onPause()
    }

    private fun controlActiveWorkout(command: String, localAction: String) {
        val active = store.getActiveWorkout()
        val watchSessionId = active?.wearWorkoutId
        if (!watchSessionId.isNullOrBlank()) {
            PhoneDataLayerSync.sendWorkoutCommand(applicationContext, watchSessionId, command)
        } else {
            sendServiceAction(localAction)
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
        syncMonitorActive = false
        syncMonitorGeneration += 1
        syncMonitorHandler.removeCallbacks(watchConnectionPoller)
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
    }
}
