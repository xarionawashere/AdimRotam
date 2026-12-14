package com.xarionawashere.adimrotam.ui.navigation

import com.xarionawashere.adimrotam.domain.model.*
import com.xarionawashere.adimrotam.domain.calculation.*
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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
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
import com.xarionawashere.adimrotam.data.repository.FitnessRepository
import com.xarionawashere.adimrotam.domain.route.*
import com.xarionawashere.adimrotam.ui.theme.*
import com.xarionawashere.adimrotam.ui.home.*
import com.xarionawashere.adimrotam.ui.history.HistoryScreen
import com.xarionawashere.adimrotam.ui.settings.SettingsScreen
import com.xarionawashere.adimrotam.ui.route.RouteScreen
import com.xarionawashere.adimrotam.ui.history.StepStatisticsSection
import com.xarionawashere.adimrotam.ui.watch.PhoneWatchStatusScreen
import com.xarionawashere.adimrotam.StepWidgetProvider
import com.xarionawashere.adimrotam.shared.sync.SharedSettings

internal data class DashboardSnapshot(
    val steps: Int,
    val goal: Int,
    val sharedSettings: SharedSettings,
    val trackingEnabled: Boolean,
    val activeWorkout: WorkoutSummary?,
    val recentWorkouts: List<WorkoutSummary>,
    val week: List<DailySteps>,
    val allDays: List<DailySteps>,
    val elapsedSeconds: Long
)

@Composable
internal fun AdimRotamApp(
    store: FitnessRepository,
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
    onShareWorkout: (WorkoutSummary) -> Unit
) {
    val appContext = LocalContext.current
    var darkTheme by rememberSaveable { mutableStateOf(true) }
    var selectedTab by rememberSaveable { mutableStateOf(0) }
    var steps by remember { mutableStateOf(0) }
    var goal by remember { mutableStateOf(store.getDailyGoal()) }
    var sharedSettings by remember { mutableStateOf(store.getSharedSettings()) }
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
                    sharedSettings = store.getSharedSettings(),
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
            sharedSettings = snapshot.sharedSettings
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
                    tonalElevation = 3.dp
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
                    NavigationBarItem(
                        selected = selectedTab == 4,
                        onClick = { selectedTab = 4 },
                        icon = { Text("◉", fontSize = 20.sp) },
                        label = { Text("Saat") }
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

                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = {
                        (fadeIn(tween(360)) + slideInHorizontally(tween(360)) { it / 18 }) togetherWith
                            (fadeOut(tween(240)) + slideOutHorizontally(tween(240)) { -it / 24 })
                    },
                    label = "screen-transition"
                ) { tab ->
                when (tab) {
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
                        sharedSettings = sharedSettings,
                        workouts = recentWorkouts,
                        activeWorkout = activeWorkout,
                        onImportGpx = onImportGpx,
                        onExportGpx = onExportGpx,
                        onImportMap = onImportMap,
                        onShareWorkout = onShareWorkout
                    )

                    3 -> SettingsScreen(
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

                    else -> PhoneWatchStatusScreen()
                }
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
