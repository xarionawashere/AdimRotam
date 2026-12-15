package com.xarionawashere.adimrotam.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.health.services.client.ExerciseClient
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.CumulativeDataPoint
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.ExerciseConfig
import androidx.health.services.client.data.ExerciseType
import androidx.health.services.client.data.ExerciseUpdate
import androidx.health.services.client.data.Availability
import androidx.core.app.NotificationCompat
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Owns an active Health Services walk so steps and distance continue while the UI is off. */
internal class WearWorkoutTrackingService : Service() {
    private lateinit var exerciseClient: ExerciseClient
    private lateinit var workoutStore: WearWorkoutSessionStore
    private val worker = Executors.newSingleThreadExecutor()
    private val commandWorker = Executors.newSingleThreadExecutor()
    private var latestSteps = 0
    private var latestDistance = 0.0
    private var latestCalories = 0
    private var lastStepSampleEndMillis = 0L

    private val updateCallback = object : ExerciseUpdateCallback {
        override fun onRegistered() = Unit

        override fun onRegistrationFailed(throwable: Throwable) {
            Log.e(TAG, "Health Services exercise callback registration failed.", throwable)
            broadcastError(throwable.message ?: "Saat egzersiz bağlantısı kurulamadı.")
        }

        override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
            handleExerciseUpdate(update)
        }

        override fun onLapSummaryReceived(lapSummary: androidx.health.services.client.data.ExerciseLapSummary) = Unit

        override fun onAvailabilityChanged(dataType: DataType<*, *>, availability: Availability) {
            broadcastRefresh()
        }
    }

    override fun onCreate() {
        super.onCreate()
        workoutStore = WearWorkoutSessionStore(applicationContext)
        val savedSession = workoutStore.read()
        latestSteps = savedSession.currentExerciseSteps
        latestDistance = savedSession.currentDistanceMeters
        lastEmittedSteps = latestSteps
        // New sessions use Health Services' actual first interval; recovered sessions resume at now.
        lastStepSampleEndMillis =
            if (savedSession.active && latestSteps > 0) System.currentTimeMillis() else 0L
        exerciseClient = HealthServices.getClient(this).exerciseClient
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_RESTORE
        if (action in setOf(ACTION_START, ACTION_PAUSE, ACTION_RESUME, ACTION_FINISH, ACTION_RESTORE)) {
            startAsForeground()
        }
        commandWorker.execute {
            runCatching {
                when (action) {
                    ACTION_START -> startExercise()
                    ACTION_RESTORE -> restoreExercise()
                    ACTION_PAUSE -> {
                        OpenWorldRouteStore.stop(applicationContext)
                        exerciseClient.setUpdateCallback(worker, updateCallback)
                        exerciseClient.pauseExerciseAsync().get(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        worker.submit { }.get(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        workoutStore.setPaused(true, latestSteps)
                        lastStepSampleEndMillis = System.currentTimeMillis()
                        broadcastRefresh()
                    }
                    ACTION_RESUME -> {
                        OpenWorldRouteStore.start(applicationContext, reset = false)
                        exerciseClient.setUpdateCallback(worker, updateCallback)
                        exerciseClient.resumeExerciseAsync().get(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        worker.submit { }.get(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        workoutStore.setPaused(false, latestSteps)
                        lastStepSampleEndMillis = System.currentTimeMillis()
                        broadcastRefresh()
                    }
                    ACTION_FINISH -> {
                        OpenWorldRouteStore.stop(applicationContext)
                        exerciseClient.setUpdateCallback(worker, updateCallback)
                        finishExercise()
                    }
                }
            }.onFailure { error ->
                Log.e(TAG, "Health Services walk operation failed: $action", error)
                broadcastError(error.message ?: "Saat yürüyüş servisi başlatılamadı.")
                if (action == ACTION_START) {
                    workoutStore.cancelActiveSession()
                    broadcastRefresh()
                    stopSelf()
                } else if (action == ACTION_RESTORE) {
                    finishStoredWorkout()
                    stopSelf()
                }
            }
        }
        return START_STICKY
    }

    private fun startExercise() {
        OpenWorldRouteStore.start(applicationContext, reset = true)
        exerciseClient.setUpdateCallback(worker, updateCallback)
        val capabilities = exerciseClient.getCapabilitiesAsync().get(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        check(ExerciseType.WALKING in capabilities.supportedExerciseTypes) {
            "Bu saat Health Services yürüyüş kaydını desteklemiyor."
        }
        val supported = capabilities.getExerciseTypeCapabilities(ExerciseType.WALKING).supportedDataTypes
        check(DataType.STEPS_TOTAL in supported && DataType.DISTANCE_TOTAL in supported) {
            "Bu saat yürüyüş adımı veya mesafe verisini desteklemiyor."
        }
        val requestedDataTypes = setOf(DataType.STEPS_TOTAL, DataType.DISTANCE_TOTAL, DataType.CALORIES_TOTAL)
            .filter { it in supported }
            .toSet()
        val config = ExerciseConfig(
            exerciseType = ExerciseType.WALKING,
            dataTypes = requestedDataTypes,
            isAutoPauseAndResumeEnabled = false,
            isGpsEnabled = android.content.pm.PackageManager.PERMISSION_GRANTED ==
                checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
        )
        exerciseClient.startExerciseAsync(config).get(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    private fun restoreExercise() {
        if (!workoutStore.read().active) {
            OpenWorldRouteStore.stop(applicationContext)
            stopSelf()
            return
        }
        exerciseClient.getCurrentExerciseInfoAsync().get(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        OpenWorldRouteStore.start(applicationContext, reset = false)
        // The current session belongs to this app if the query succeeds. Re-registering the
        // callback makes Health Services resume delivery after process recreation.
        exerciseClient.setUpdateCallback(worker, updateCallback)
    }

    private fun handleExerciseUpdate(update: ExerciseUpdate) {
        val state = update.exerciseStateInfo.state
        val cumulativePoints = update.latestMetrics.cumulativeDataPoints
        val stepPoint = cumulativePoints.lastOrNull { it.dataType == DataType.STEPS_TOTAL }
        val distancePoint = cumulativePoints.lastOrNull { it.dataType == DataType.DISTANCE_TOTAL }
        val caloriePoint = cumulativePoints.lastOrNull { it.dataType == DataType.CALORIES_TOTAL }

        stepPoint?.total?.toLong()?.coerceAtLeast(0L)?.let {
            latestSteps = it.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        distancePoint?.total?.toDouble()?.takeIf { it.isFinite() && it >= 0.0 }?.let {
            latestDistance = maxOf(latestDistance, it)
        }
        caloriePoint?.total?.toDouble()?.takeIf { it.isFinite() && it >= 0.0 }?.let {
            latestCalories = it.toInt().coerceAtLeast(0)
        }
        workoutStore.updateExerciseMetrics(latestSteps, latestDistance)

        // Health Services already exposes wall-clock Instants. Adding the device boot time
        // again shifts samples into the future and can make the store reject their intervals.
        val rawEnd = stepPoint?.end?.toEpochMilli() ?: System.currentTimeMillis()
        val start = lastStepSampleEndMillis.takeIf { it > 0L }
            ?: stepPoint?.start?.toEpochMilli()?.takeIf { it < rawEnd }
            ?: rawEnd - 1L
        val end = maxOf(rawEnd, start + 1L)
        val previousSteps = lastEmittedSteps
        val stepDelta = (latestSteps - previousSteps).coerceAtLeast(0)
        if (stepDelta > 0 && end > start) {
            val sample = StepSampleWindow(
                id = "exercise:${workoutStore.currentSessionId()}:$latestSteps",
                deviceSource = DeviceSource.WATCH,
                startTimeMillis = start,
                endTimeMillis = end,
                stepCount = stepDelta,
                watchOnBody = null,
                updatedAtMillis = end
            )
            val store = WearLocalStore(applicationContext)
            val persisted = try {
                val inserted = store.addStepSample(sample)
                inserted || store.hasStepSample(sample.id)
            } finally {
                store.close()
            }
            if (persisted) {
                WearDataLayerSync.publishStepSample(applicationContext, sample)
                lastEmittedSteps = latestSteps
                lastStepSampleEndMillis = end
            }
        }

        workoutStore.getCurrentRecord(latestSteps, latestDistance, latestCalories)?.let {
            WearDataLayerSync.publishLiveWorkoutRecord(applicationContext, it)
        }
        broadcastRefresh()
        if (state.isEnded) {
            finishStoredWorkout()
            stopSelf()
        }
    }

    private var lastEmittedSteps = 0

    private fun finishExercise() {
        runCatching {
            exerciseClient.endExerciseAsync().get(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }.onFailure { Log.w(TAG, "Health Services did not confirm walk end; saving latest metrics.", it) }
        runCatching { worker.submit { }.get(TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS) }
            .onFailure { Log.w(TAG, "Final Health Services metrics did not drain before save.", it) }
        finishStoredWorkout()
        stopSelf()
    }

    @Synchronized
    private fun finishStoredWorkout() {
        OpenWorldRouteStore.stop(applicationContext)
        val state = workoutStore.read()
        if (!state.active) return
        workoutStore.updateExerciseMetrics(latestSteps, latestDistance)
        workoutStore.finish(latestSteps, calories = latestCalories)
        workoutStore.getLastCompletedRecord()?.let { record ->
            WearLocalStore(applicationContext).use { store -> store.addWorkoutRecord(record) }
            WearDataLayerSync.publishWorkoutRecord(applicationContext, record)
        }
        broadcastRefresh()
    }

    private fun startAsForeground() {
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentTitle("AdımRotam yürüyüşü")
            .setContentText("Saat adımları ve mesafeyi kaydediyor")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            val locationGranted = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            val foregroundTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH or
                if (locationGranted) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
            startForeground(NOTIFICATION_ID, notification, foregroundTypes)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Yürüyüş takibi", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun broadcastRefresh() = sendBroadcast(Intent(WearLocalStore.ACTION_STEPS_UPDATED).setPackage(packageName))

    private fun broadcastError(message: String) = sendBroadcast(
        Intent(ACTION_ERROR).setPackage(packageName).putExtra(EXTRA_ERROR, message)
    )

    override fun onDestroy() {
        runCatching { exerciseClient.clearUpdateCallbackAsync(updateCallback) }
        worker.shutdown()
        commandWorker.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "AdimRotamExercise"
        private const val CHANNEL_ID = "adimrotam_watch_workout"
        private const val NOTIFICATION_ID = 7315
        private const val TASK_TIMEOUT_SECONDS = 20L
        const val ACTION_START = "com.xarionawashere.adimrotam.wear.START_WALK"
        const val ACTION_PAUSE = "com.xarionawashere.adimrotam.wear.PAUSE_WALK"
        const val ACTION_RESUME = "com.xarionawashere.adimrotam.wear.RESUME_WALK"
        const val ACTION_FINISH = "com.xarionawashere.adimrotam.wear.FINISH_WALK"
        const val ACTION_RESTORE = "com.xarionawashere.adimrotam.wear.RESTORE_WALK"
        const val ACTION_ERROR = "com.xarionawashere.adimrotam.wear.WALK_ERROR"
        const val EXTRA_ERROR = "error"
    }
}
