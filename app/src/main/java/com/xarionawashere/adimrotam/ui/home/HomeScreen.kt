package com.xarionawashere.adimrotam.ui.home

import com.xarionawashere.adimrotam.data.local.LocalFitnessStore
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
import com.xarionawashere.adimrotam.ui.workout.WorkoutCard
import com.xarionawashere.adimrotam.ui.history.StatCard
import com.xarionawashere.adimrotam.ui.history.CompactWorkoutCard

@Composable
internal fun TodayScreen(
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
internal fun DailyGoalCard(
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
            .clip(RoundedCornerShape(28.dp))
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
                AnimatedMetricText(
                    text = "%,d".format(locale, steps),
                    color = Color.White,
                    fontSize = 50.sp,
                    lineHeight = 56.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-2.2).sp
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    AnimatedLinearProgress(progress = progress,
                        modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape),
                        color = Turquoise, trackColor = Color.White.copy(alpha = 0.14f))
                    Spacer(Modifier.height(9.dp))
                    Text("%d%% tamamlandı".format((progress * 100).toInt()),
                        color = Color(0xFFE1EDF8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                CircularActivityProgress(progress = progress, size = 88.dp,
                    trackColor = Color.White.copy(alpha = 0.14f), progressColor = Turquoise, textColor = Color.White)
            }
            Spacer(Modifier.height(9.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("%,d adım kaldı".format(locale, remainingSteps(steps, goal)),
                    color = Color(0xFFE1EDF8), fontSize = 12.sp)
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
internal fun WeeklyActivityCard(days: List<DailySteps>, goal: Int) {
    val locale = LocalConfiguration.current.locales[0]
    val maxValue = maxOf(goal, days.maxOfOrNull { it.steps } ?: 0, 1)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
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
                    AnimatedLinearProgress(
                        progress = (day.steps.toFloat() / maxValue).coerceIn(0f, 1f),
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
internal fun SectionHeading(title: String, action: String? = null) {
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
internal fun EmptyHistoryCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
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
