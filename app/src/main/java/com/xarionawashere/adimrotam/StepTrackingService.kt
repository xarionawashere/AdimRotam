package com.xarionawashere.adimrotam

import com.xarionawashere.adimrotam.data.local.LocalFitnessStore
import com.xarionawashere.adimrotam.domain.model.*
import com.xarionawashere.adimrotam.domain.calculation.*
import com.xarionawashere.adimrotam.shared.model.DeviceSource
import com.xarionawashere.adimrotam.shared.model.StepSampleWindow
import com.xarionawashere.adimrotam.shared.sync.SharedWorkoutRecord
import com.xarionawashere.adimrotam.shared.sync.WorkoutSessionPolicy
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import java.util.Locale
import kotlin.math.floor

/**
 * Listens for step and workout-location sensors after an explicit user action.
 * All samples are written locally; activity data is never sent to a server.
 */
internal class StepTrackingService : Service(), SensorEventListener, LocationListener {

    private lateinit var store: LocalFitnessStore
    private lateinit var sensorManager: SensorManager
    private lateinit var locationManager: LocationManager
    private lateinit var sensorThread: HandlerThread
    private lateinit var sensorHandler: Handler

    private var usingStepCounter = false
    private var usingStepDetector = false
    private var lastStepSampleEndMillis = 0L
    private var activeWorkoutId = 0L
    private var lastWorkoutRevisionMillis = 0L
    private var lastAcceptedLocation: Location? = null
    private var textToSpeech: TextToSpeech? = null
    @Volatile private var textToSpeechReady = false
    private var lastAnnouncedKilometer = 0

    override fun onCreate() {
        super.onCreate()
        store = LocalFitnessStore(applicationContext)
        lastStepSampleEndMillis = System.currentTimeMillis() - 1L
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        sensorThread = HandlerThread(
            "AdimRotam-SensorStorage",
            Process.THREAD_PRIORITY_BACKGROUND
        ).apply { start() }
        sensorHandler = Handler(sensorThread.looper)
        createNotificationChannel()
        activeWorkoutId = store.getActiveWorkout()?.id ?: 0L
        val active = store.getActiveWorkout()
        lastAnnouncedKilometer = ((active?.distanceMeters ?: 0.0) / 1_000.0).toInt()
        textToSpeech = TextToSpeech(applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = textToSpeech
                val offlineTurkishVoice = engine?.voices?.firstOrNull {
                    it.locale.language == "tr" && !it.isNetworkConnectionRequired
                }
                if (engine != null && offlineTurkishVoice != null) {
                    engine.voice = offlineTurkishVoice
                    textToSpeechReady = true
                } else {
                    // Never silently fall back to a network-requiring voice for "offline" coaching.
                    textToSpeechReady = false
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_RESTORE_SERVICE
        val activeAtRestart = store.getActiveWorkout()

        // A watch-owned workout is controlled by the watch service, not by mutating its phone mirror.
        // Forward phone UI pause/resume/finish to the owning watch and leave the mirror untouched until ACK/state returns.
        val watchSessionId = activeAtRestart?.wearWorkoutId?.takeIf { it.isNotBlank() }
        val remoteCommand = when (action) {
            ACTION_START_WORKOUT -> if (activeAtRestart?.isPaused == true) "RESUME" else "START"
            ACTION_PAUSE_WORKOUT -> "PAUSE"
            ACTION_RESUME_WORKOUT -> "RESUME"
            ACTION_FINISH_WORKOUT -> "FINISH"
            else -> null
        }
        if (watchSessionId != null && remoteCommand != null) {
            updateForegroundNotification(isWorkout = true)
            if (store.isTrackingEnabled()) ensureStepSensorsRegistered()
            PhoneDataLayerSync.sendWorkoutCommand(applicationContext, watchSessionId, remoteCommand)
            Log.i(TAG, "WATCH_COMMAND_REQUESTED session=$watchSessionId command=$remoteCommand")
            broadcastDataChanged()
            return START_STICKY
        }

        if (intent == null && !store.isTrackingEnabled() &&
            (activeAtRestart == null || activeAtRestart.isPaused)
        ) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (action == ACTION_ENABLE_TRACKING) {
            store.setTrackingEnabled(true)
        }
        if (action == ACTION_START_WORKOUT) {
            // A GPS-only walk is allowed when activity recognition permission is denied.
            store.setTrackingEnabled(hasActivityRecognitionPermission())
        }

        activeWorkoutId = store.getActiveWorkout()?.id ?: activeWorkoutId
        val shouldShowWorkout = action == ACTION_START_WORKOUT ||
            action == ACTION_PAUSE_WORKOUT ||
            action == ACTION_RESUME_WORKOUT ||
            activeWorkoutId > 0L
        updateForegroundNotification(shouldShowWorkout)

        when (action) {
            ACTION_ENABLE_TRACKING -> {
                ensureStepSensorsRegistered()
                val active = store.getActiveWorkout()
                if (active != null && !active.isPaused) {
                    startLocationUpdatesIfPermitted()
                }
            }
            ACTION_RESTORE_SERVICE -> restoreServiceState()
            ACTION_DISABLE_TRACKING -> disableStepTracking()
            ACTION_START_WORKOUT -> startOrResumeWorkout()
            ACTION_PAUSE_WORKOUT -> pauseWorkout()
            ACTION_RESUME_WORKOUT -> resumeWorkout()
            ACTION_FINISH_WORKOUT -> finishWorkout()
        }
        publishCurrentWorkoutState()
        broadcastDataChanged()
        return START_STICKY
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.values.isEmpty()) return
        val today = store.currentDayKey()
        // SensorEvent.timestamp is monotonic time since boot. Convert it to wall time so a
        // delayed callback can be compared with the workout's active segment boundary.
        val eventTimeMillis = sensorEventWallTimeMillis(event.timestamp)

        when (event.sensor.type) {
            Sensor.TYPE_STEP_COUNTER -> {
                val previousCounterAtMillis = store.getLastRawStepCounterTimestampMillis()
                val update = calculateStepCounterUpdate(
                    rawCount = event.values[0].toLong(),
                    previousRawCount = store.getLastRawStepCounter(),
                    previousDayKey = store.getLastStepCounterDay(),
                    currentDayKey = today
                )
                store.saveRawStepCounter(update.rawCount, today, eventTimeMillis)
                if (update.delta > 0) {
                    // A cumulative delta is attributed to a workout only if its entire observed
                    // interval begins inside the current active segment. Daily totals are still
                    // recorded even when this interval crosses the workout boundary.
                    recordStepDelta(today, update.delta, previousCounterAtMillis, eventTimeMillis)
                } else if (update.resetBaseline) {
                    broadcastDataChanged()
                }
            }

            Sensor.TYPE_STEP_DETECTOR -> {
                // The detector emits one event per step and is a fallback only when the
                // cumulative sensor is unavailable. Its single-step timestamp is the interval.
                if (!usingStepCounter) recordStepDelta(today, 1, eventTimeMillis, eventTimeMillis)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onLocationChanged(location: Location) {
        if (activeWorkoutId <= 0L) return
        val workout = store.getWorkout(activeWorkoutId) ?: return
        // Ignore delayed GPS fixes from before start/resume and all fixes delivered while paused.
        if (!WorkoutSessionPolicy.canAcceptGpsPoint(
                pointTimeMillis = location.time,
                activeSinceMillis = workout.activeSinceMillis,
                isInProgress = workout.isInProgress,
                isPaused = workout.isPaused
            )
        ) return
        if (!location.hasAccuracy() || location.accuracy > MAX_GPS_ACCURACY_METERS) return
        if (!location.latitude.isFinite() || !location.longitude.isFinite()) return

        val previous = lastAcceptedLocation
        if (previous == null) {
            store.addTrackPoint(
                activeWorkoutId,
                WorkoutTrackPoint(
                    timestampMillis = location.time,
                    latitude = location.latitude,
                    longitude = location.longitude,
                    accuracyMeters = location.accuracy,
                    altitudeMeters = if (location.hasAltitude()) location.altitude else null,
                    speedMetersPerSecond = if (location.hasSpeed()) location.speed else null,
                    distanceFromPreviousMeters = 0.0
                )
            )
            lastAcceptedLocation = Location(location)
            publishCurrentWorkoutState()
            broadcastDataChanged()
            return
        }

        val distance = previous.distanceTo(location).toDouble()
        val elapsedMillis = (
            (location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos) / 1_000_000L
        ).coerceAtLeast(0L)
        if (!isPlausibleWalkingGpsDelta(distance, elapsedMillis)) return

        store.addTrackPoint(
            activeWorkoutId,
            WorkoutTrackPoint(
                timestampMillis = location.time,
                latitude = location.latitude,
                longitude = location.longitude,
                accuracyMeters = location.accuracy,
                altitudeMeters = if (location.hasAltitude()) location.altitude else null,
                speedMetersPerSecond = if (location.hasSpeed()) location.speed else null,
                distanceFromPreviousMeters = distance
            )
        )
        lastAcceptedLocation = Location(location)
        maybeAnnounceDistance()
        publishCurrentWorkoutState()
        broadcastDataChanged()
    }

    @Suppress("DEPRECATION")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) {
        broadcastDataChanged()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        unregisterStepSensors()
        stopLocationUpdates()
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        sensorThread.quitSafely()
        super.onDestroy()
    }

    private fun recordStepDelta(
        dayKey: String,
        delta: Int,
        attributionIntervalStartMillis: Long?,
        eventTimeMillis: Long
    ) {
        if (delta <= 0) return
        // Prefer the sensor's observed interval for cross-device overlap resolution. Only
        // advance the end by 1 ms when callbacks share/out-of-order a wall-clock timestamp.
        val now = maxOf(eventTimeMillis, lastStepSampleEndMillis + 1L, 1L)
        val start = attributionIntervalStartMillis
            ?.takeIf { it >= 0L && it < now }
            ?: (now - 1L).coerceAtLeast(0L)
        val sample = StepSampleWindow.fromInterval(
            deviceSource = DeviceSource.PHONE, startTimeMillis = start, endTimeMillis = now,
            stepCount = delta, updatedAtMillis = now
        )
        lastStepSampleEndMillis = now
        if (store.addStepSample(sample)) PhoneDataLayerSync.publishStepSample(applicationContext, sample)

        val workout = if (activeWorkoutId > 0L) store.getWorkout(activeWorkoutId) else null
        if (workout != null && WorkoutSessionPolicy.canCountStepInterval(
                intervalStartMillis = attributionIntervalStartMillis,
                intervalEndMillis = eventTimeMillis,
                activeSinceMillis = workout.activeSinceMillis,
                isInProgress = workout.isInProgress,
                isPaused = workout.isPaused
            )
        ) {
            store.addWorkoutSteps(workout.id, delta)
        } else if (workout == null && store.shouldAutoStartWalk(System.currentTimeMillis(), delta)) {
            activeWorkoutId = store.beginWorkout()
            lastAcceptedLocation = null
            lastAnnouncedKilometer = 0
            startLocationUpdatesIfPermitted()
            updateForegroundNotification(isWorkout = true)
            speak("Yürüyüş otomatik olarak algılandı.")
        }
        publishCurrentWorkoutState()
        broadcastDataChanged()
    }

    private fun sensorEventWallTimeMillis(eventTimestampNanos: Long): Long {
        val eventAgeMillis = (
            SystemClock.elapsedRealtimeNanos() - eventTimestampNanos
        ).coerceAtLeast(0L) / 1_000_000L
        return (System.currentTimeMillis() - eventAgeMillis).coerceAtLeast(0L)
    }

    private fun maybeAnnounceDistance() {
        val workout = store.getWorkout(activeWorkoutId) ?: return
        if (!store.isVoiceCoachEnabled()) return
        val kilometers = floor(workout.distanceMeters / 1_000.0).toInt()
        if (kilometers > lastAnnouncedKilometer) {
            lastAnnouncedKilometer = kilometers
            speak("$kilometers kilometre tamamlandı. Yürüyüşün devam ediyor.")
        }
    }

    private fun speak(message: String) {
        if (!store.isVoiceCoachEnabled() || !textToSpeechReady) return
        textToSpeech?.speak(message, TextToSpeech.QUEUE_ADD, null, "adimrotam-coach-${System.currentTimeMillis()}")
    }

    private fun ensureStepSensorsRegistered() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            broadcastDataChanged()
            return
        }

        val counter = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        if (counter != null && !usingStepCounter) {
            usingStepCounter = sensorManager.registerListener(
                this,
                counter,
                SensorManager.SENSOR_DELAY_NORMAL,
                sensorHandler
            )
        }

        if (!usingStepCounter) {
            val detector = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
            if (detector != null && !usingStepDetector) {
                usingStepDetector = sensorManager.registerListener(
                    this,
                    detector,
                    SensorManager.SENSOR_DELAY_NORMAL,
                    sensorHandler
                )
            }
        }
    }

    private fun unregisterStepSensors() {
        // Release both step-counter and step-detector registrations.
        sensorManager.unregisterListener(this)
        usingStepCounter = false
        usingStepDetector = false
    }

    private fun restoreServiceState() {
        val active = store.getActiveWorkout()
        activeWorkoutId = active?.id ?: 0L
        if (store.isTrackingEnabled()) ensureStepSensorsRegistered()
        if (active != null && !active.isPaused) {
            lastAcceptedLocation = null
            startLocationUpdatesIfPermitted()
        } else {
        }
    }

    private fun startOrResumeWorkout() {
        ensureStepSensorsRegistered()
        val active = store.getActiveWorkout()
        activeWorkoutId = if (active == null) {
            store.beginWorkout()
        } else {
            if (active.isPaused) store.resumeWorkout(active.id)
            active.id
        }
        lastAcceptedLocation = null
        updateForegroundNotification(isWorkout = true)
        startLocationUpdatesIfPermitted()
    }

    private fun pauseWorkout() {
        if (activeWorkoutId <= 0L) return
        store.pauseWorkout(activeWorkoutId)
        stopLocationUpdates()
        lastAcceptedLocation = null
        updateForegroundNotification(isWorkout = true)
    }

    private fun resumeWorkout() {
        if (activeWorkoutId <= 0L) activeWorkoutId = store.getActiveWorkout()?.id ?: 0L
        if (activeWorkoutId <= 0L) return
        store.resumeWorkout(activeWorkoutId)
        lastAcceptedLocation = null
        updateForegroundNotification(isWorkout = true)
        startLocationUpdatesIfPermitted()
    }

    private fun finishWorkout() {
        if (activeWorkoutId > 0L) {
            store.finishWorkout(activeWorkoutId)?.let { publishWorkoutSnapshot(it) }
        }
        activeWorkoutId = 0L
        lastAcceptedLocation = null
        stopLocationUpdates()

        if (store.isTrackingEnabled()) {
            ensureStepSensorsRegistered()
            updateForegroundNotification(isWorkout = false)
        } else {
            unregisterStepSensors()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun publishCurrentWorkoutState() {
        val workout = (if (activeWorkoutId > 0L) store.getWorkout(activeWorkoutId) else null)
            ?: store.getActiveWorkout()
            ?: return
        publishWorkoutSnapshot(workout)
    }

    private fun publishWorkoutSnapshot(workout: com.xarionawashere.adimrotam.domain.model.WorkoutSummary) {
        val elapsed = if (workout.isInProgress) store.getWorkoutElapsedSeconds(workout.id)
            else workout.durationSeconds
        val watchSessionId = workout.wearWorkoutId
        if (!watchSessionId.isNullOrBlank()) {
            PhoneDataLayerSync.publishWorkoutMetrics(
                applicationContext,
                watchSessionId,
                workout.steps.coerceAtLeast(0),
                workout.distanceMeters.coerceAtLeast(0.0),
                elapsed.coerceAtLeast(0L),
                workout.isInProgress && workout.isPaused
            )
            return
        }
        val revision = maxOf(System.currentTimeMillis(), lastWorkoutRevisionMillis + 1L)
        lastWorkoutRevisionMillis = revision
        val record = SharedWorkoutRecord(
            id = "phone:${workout.id}",
            source = DeviceSource.PHONE,
            startedAtMillis = workout.startedAtMillis,
            endedAtMillis = workout.endedAtMillis,
            durationSeconds = elapsed.coerceAtLeast(0L),
            distanceMeters = workout.distanceMeters.coerceAtLeast(0.0),
            steps = workout.steps.coerceAtLeast(0),
            calories = workout.calories.coerceAtLeast(0),
            status = workout.status,
            updatedAtMillis = revision,
            paused = workout.isInProgress && workout.isPaused
        )
        if (record.isValid()) PhoneDataLayerSync.publishLiveWorkoutRecord(applicationContext, record)
    }

    private fun disableStepTracking() {
        store.setTrackingEnabled(false)
        store.clearRawStepCounterBaseline()
        unregisterStepSensors()
        val active = store.getActiveWorkout()
        if (active != null) {
            activeWorkoutId = active.id
            updateForegroundNotification(isWorkout = true)
            if (!active.isPaused) startLocationUpdatesIfPermitted()
        } else {
            stopLocationUpdates()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startLocationUpdatesIfPermitted() {
        if (activeWorkoutId <= 0L) return
        val hasFineLocation = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFineLocation) {
            broadcastDataChanged()
            return
        }

        try {
            if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                broadcastDataChanged()
                return
            }
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                GPS_UPDATE_INTERVAL_MILLIS,
                0f,
                this,
                sensorThread.looper
            )
        } catch (_: SecurityException) {
            // Permission may have been revoked while the service was running.
        } catch (_: IllegalArgumentException) {
            // Some devices temporarily do not expose the GPS provider.
        }
    }

    private fun stopLocationUpdates() {
        runCatching { locationManager.removeUpdates(this) }
    }

    private fun updateForegroundNotification(isWorkout: Boolean) {
        val notification = buildNotification(isWorkout)
        val hasFineLocation = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

        if (Build.VERSION.SDK_INT >= 34) {
            // Android 14+ validates each foreground-service type against its permission.
            var type = if (hasActivityRecognitionPermission()) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
            } else {
                0
            }
            if (isWorkout && hasFineLocation) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            if (type != 0) {
                startForeground(NOTIFICATION_ID, notification, type)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } else if (Build.VERSION.SDK_INT >= 29 && isWorkout && hasFineLocation) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(isWorkout: Boolean): Notification {
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_OPEN_APP,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("AdımRotam")
            .setContentText(
                if (isWorkout) "Yürüyüş kaydı sürüyor · Veriler cihazında saklanıyor"
                else if (store.isTrackingEnabled()) "Günlük adım sayımı etkin"
                else "Yürüyüş oturumu etkin"
            )
            .setContentIntent(openAppPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (isWorkout && activeWorkoutId > 0L) {
            val workout = store.getWorkout(activeWorkoutId)
            if (workout?.isPaused == true) {
                builder.addAction(
                    0, "Devam et",
                    servicePendingIntent(ACTION_RESUME_WORKOUT, REQUEST_RESUME)
                )
            } else {
                builder.addAction(
                    0, "Duraklat",
                    servicePendingIntent(ACTION_PAUSE_WORKOUT, REQUEST_PAUSE)
                )
            }
            builder.addAction(
                0, "Bitir",
                servicePendingIntent(ACTION_FINISH_WORKOUT, REQUEST_FINISH)
            )
        }
        return builder.build()
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            Intent(this, StepTrackingService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun hasActivityRecognitionPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            "Yürüyüş ve adım takibi",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Kullanıcının başlattığı adım ve yürüyüş kaydının durumunu gösterir."
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun broadcastDataChanged() {
        sendBroadcast(Intent(ACTION_DATA_CHANGED).setPackage(packageName))
        sendBroadcast(Intent(this, StepWidgetProvider::class.java).setAction(StepWidgetProvider.ACTION_REFRESH))
    }

    companion object {
        private const val TAG = "StepTrackingService"
        const val ACTION_ENABLE_TRACKING = "com.xarionawashere.adimrotam.ENABLE_TRACKING"
        const val ACTION_RESTORE_SERVICE = "com.xarionawashere.adimrotam.RESTORE_SERVICE"
        const val ACTION_DISABLE_TRACKING = "com.xarionawashere.adimrotam.DISABLE_TRACKING"
        const val ACTION_START_WORKOUT = "com.xarionawashere.adimrotam.START_WORKOUT"
        const val ACTION_PAUSE_WORKOUT = "com.xarionawashere.adimrotam.PAUSE_WORKOUT"
        const val ACTION_RESUME_WORKOUT = "com.xarionawashere.adimrotam.RESUME_WORKOUT"
        const val ACTION_FINISH_WORKOUT = "com.xarionawashere.adimrotam.FINISH_WORKOUT"
        const val ACTION_DATA_CHANGED = "com.xarionawashere.adimrotam.DATA_CHANGED"

        private const val NOTIFICATION_CHANNEL_ID = "adimrotam_activity_tracking"
        private const val NOTIFICATION_ID = 7001
        private const val GPS_UPDATE_INTERVAL_MILLIS = 2_000L
        private const val MAX_GPS_ACCURACY_METERS = 35f
        private const val REQUEST_OPEN_APP = 7002
        private const val REQUEST_PAUSE = 7003
        private const val REQUEST_RESUME = 7004
        private const val REQUEST_FINISH = 7005
    }
}
