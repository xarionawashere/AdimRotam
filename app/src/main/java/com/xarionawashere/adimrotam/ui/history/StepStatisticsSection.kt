package com.xarionawashere.adimrotam.ui.history

import com.xarionawashere.adimrotam.data.repository.FitnessRepository
import com.xarionawashere.adimrotam.ui.theme.*
import com.xarionawashere.adimrotam.domain.model.*
import com.xarionawashere.adimrotam.domain.calculation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@Composable
internal fun StepStatisticsSection(
    allDays: List<DailySteps>,
    workouts: List<WorkoutSummary>,
    goal: Int
) {
    var periodDays by rememberSaveable { mutableStateOf(30) }
    val today = LocalDate.now()
    val dayLookup = allDays.associateBy { it.dayKey }
    val rows = (periodDays - 1 downTo 0).map { daysAgo ->
        val date = today.minusDays(daysAgo.toLong())
        DailySteps(date.toString(), dayLookup[date.toString()]?.steps ?: 0)
    }
    val startMillis = today.minusDays((periodDays - 1).toLong())
        .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val periodWorkouts = workouts.filter { it.startedAtMillis >= startMillis }
    val totalSteps = rows.sumOf { it.steps.toLong() }
    val targetDays = rows.count { it.steps >= goal }
    val bestDay = allDays.maxByOrNull { it.steps }
    val bestSteps = bestDay?.steps ?: 0
    val averageSteps = (totalSteps / periodDays).toInt()
    val totalDistance = periodWorkouts.sumOf { it.distanceMeters }
    val totalSeconds = periodWorkouts.sumOf { it.durationSeconds }
    val totalCalories = periodWorkouts.sumOf { it.calories.toLong() }.toInt()
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
    val textColor = MaterialTheme.colorScheme.onSurface
    val subtitle = MaterialTheme.colorScheme.onSurfaceVariant

    Column {
        Text("İstatistiklerin", color = MaterialTheme.colorScheme.onBackground, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(5.dp))
        Text("Günlük hareketini karşılaştır, hedef başarını ve yürüyüş toplamlarını izle.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Spacer(Modifier.height(13.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(7 to "7 gün", 30 to "30 gün", 90 to "90 gün").forEach { (days, label) ->
                if (periodDays == days) {
                    Button(
                        onClick = { periodDays = days },
                        modifier = Modifier.weight(1f),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp, vertical = 8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                    ) { Text(label, fontSize = 12.sp) }
                } else {
                    OutlinedButton(
                        onClick = { periodDays = days },
                        modifier = Modifier.weight(1f),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp, vertical = 8.dp)
                    ) { Text(label, fontSize = 12.sp) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(19.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
        ) {
            Column(modifier = Modifier.padding(15.dp)) {
                Text(if (periodDays == 7) "Son 7 gün" else if (periodDays == 30) "Son 30 gün" else "Son 90 gün", color = textColor, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(9.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("%,d".format(Locale.forLanguageTag("tr-TR"), totalSteps), color = textColor, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                    Spacer(Modifier.padding(3.dp))
                    Text("adım toplamı", color = subtitle, fontSize = 11.sp, modifier = Modifier.padding(bottom = 5.dp))
                }
                Text("Günlük ortalama: " + "%,d".format(Locale.forLanguageTag("tr-TR"), averageSteps) + " adım", color = subtitle, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))
                Canvas(modifier = Modifier.fillMaxWidth().height(108.dp)) {
                    if (rows.isEmpty()) return@Canvas
                    val maximum = maxOf(goal.toFloat(), rows.maxOf { it.steps }.toFloat(), 1f)
                    val gap = if (periodDays <= 7) 8.dp.toPx() else 2.dp.toPx()
                    val barWidth = ((size.width - gap * (rows.size - 1)) / rows.size).coerceAtLeast(1f)
                    val goalY = size.height * (1f - goal / maximum)
                    drawLine(track, androidx.compose.ui.geometry.Offset(0f, goalY), androidx.compose.ui.geometry.Offset(size.width, goalY), strokeWidth = 1.dp.toPx())
                    rows.forEachIndexed { index, row ->
                        val barHeight = (row.steps / maximum * size.height).coerceAtLeast(2f)
                        val left = index * (barWidth + gap)
                        drawRoundRect(
                            color = if (row.steps >= goal) primary else primary.copy(alpha = 0.48f),
                            topLeft = androidx.compose.ui.geometry.Offset(left, size.height - barHeight),
                            size = androidx.compose.ui.geometry.Size(barWidth, barHeight),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx(), 3.dp.toPx())
                        )
                    }
                }
                Spacer(Modifier.height(5.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    rows.forEachIndexed { index, row ->
                        val showLabel = periodDays <= 7 || index == 0 || index == rows.lastIndex ||
                            index % (if (periodDays == 30) 5 else 15) == 0
                        Text(if (showLabel) row.dayKey.substring(8, 10) else "", modifier = Modifier.weight(1f), color = subtitle, fontSize = 8.sp, maxLines = 1)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    targetDays.toString() + " / " + periodDays + " gün hedefe ulaştın (" +
                        (targetDays * 100 / periodDays) + "%).",
                    color = textColor,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.fillMaxWidth()) {
            StatSummaryCard("Mesafe", formatDistance(totalDistance), "seçili dönem", Modifier.weight(1f))
            StatSummaryCard("Yürüyüş", periodWorkouts.size.toString(), "kayıt", Modifier.weight(1f))
        }
        Spacer(Modifier.height(9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.fillMaxWidth()) {
            StatSummaryCard("Süre", formatDuration(totalSeconds), "toplam", Modifier.weight(1f))
            StatSummaryCard("Kalori", "~" + totalCalories, "yaklaşık kcal", Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(17.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("Kişisel adım rekoru", color = textColor, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (bestDay == null) "Henüz günlük adım kaydın yok."
                    else "%,d adım · %s".format(Locale.forLanguageTag("tr-TR"), bestSteps, bestDay.dayKey),
                    color = primary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }
        }
        Spacer(Modifier.height(13.dp))
    }
}

@Composable
private fun StatSummaryCard(
    title: String,
    value: String,
    caption: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
            Spacer(Modifier.height(4.dp))
            Text(value, color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(caption, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
        }
    }
}
