package com.xarionawashere.adimrotam.ui.watch

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xarionawashere.adimrotam.PhoneWatchStatusRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val StatusGood = Color(0xFF36C98F)
private val StatusWarning = Color(0xFFF2BD4B)
private val StatusBad = Color(0xFFFF6878)
private val StatusAccent = Color(0xFF45D6C5)

@Composable
internal fun PhoneWatchStatusScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<PhoneWatchStatusRepository.Snapshot?>(null) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshError by remember { mutableStateOf<String?>(null) }

    fun refresh(probePing: Boolean) {
        scope.launch {
            refreshing = true
            refreshError = null
            try {
                val firstAttempt = runCatching {
                    PhoneWatchStatusRepository.refresh(context, probePing)
                }
                firstAttempt.onSuccess { snapshot = it }
                    .onFailure { refreshError = it.message ?: "Saat durumu okunamadı." }

                // PING only requests work from the watch. Give its new DataItem a brief window
                // to arrive, then re-read it so a manual refresh can clear a stale warning promptly.
                val firstSnapshot = firstAttempt.getOrNull()
                if (probePing && firstSnapshot != null && firstSnapshot.connected && firstSnapshot.statusStale) {
                    for (attempt in 0 until 3) {
                        delay(650L)
                        val followUp = runCatching {
                            PhoneWatchStatusRepository.refresh(context, probePing = false)
                        }
                        val updated = followUp.getOrNull()
                        if (updated != null) {
                            snapshot = updated
                            if (!updated.statusStale) break
                        } else {
                            refreshError = followUp.exceptionOrNull()?.message ?: "Saat durumu yeniden okunamadı."
                            break
                        }
                    }
                }
            } finally {
                loading = false
                refreshing = false
            }
        }
    }

    LaunchedEffect(Unit) {
        refresh(probePing = true)
        while (true) {
            delay(15_000L)
            // If a paired watch reconnects while this screen stays open, request a new
            // snapshot instead of waiting for the next step or goal change to publish one.
            if (!refreshing) refresh(probePing = snapshot?.statusStale != false)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Saat durumu", fontSize = 25.sp, fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(3.dp))
                Text("Bağlantı, pil ve adım verisi aktarımı", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(
                onClick = { refresh(probePing = true) },
                enabled = !refreshing,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = StatusAccent,
                    contentColor = Color(0xFF062A2A)
                )
            ) {
                if (refreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text("↻", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(5.dp))
                    Text("Yenile", fontWeight = FontWeight.Bold)
                }
            }
        }

        if (loading && snapshot == null) {
            StatusCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), color = StatusAccent, strokeWidth = 3.dp)
                    Column {
                        Text("Saat aranıyor…", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        Text("Yerel Data Layer durumu kontrol ediliyor.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
            }
        } else {
            val s = snapshot ?: PhoneWatchStatusRepository.Snapshot()
            val tone = when {
                !s.connected -> StatusBad
                s.statusStale || s.weakConnection -> StatusWarning
                else -> StatusGood
            }
            val stateLabel = when {
                !s.connected -> "Bağlı değil"
                s.statusStale -> "Bağlı · son durum eski"
                s.weakConnection -> "Bağlı · yanıt yavaş"
                else -> "Bağlı"
            }

            StatusCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(12.dp).background(tone, CircleShape)
                    )
                    Spacer(Modifier.width(9.dp))
                    Text(stateLabel, color = tone, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text("●", color = tone, fontSize = 10.sp)
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    if (s.connected) s.nodeName ?: s.modelName ?: "Eşleşmiş Wear OS cihazı"
                    else "Saat Data Layer üzerinden şu anda erişilebilir değil",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    if (s.connected) "Yaklaşık bağlı kalma süresi: ${formatDuration(s.connectedSinceMillis)}"
                    else "Saat çevrimdışı olsa da yerel adım ve hedef verileri saatte korunur.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(13.dp))
                DividerLine()
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("SON ADIM/HEDEF AKTARIMI", fontSize = 9.sp, letterSpacing = 0.5.sp,
                            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(3.dp))
                        Text(formatDateTime(s.lastSyncMillis), fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text("YANIT SÜRESİ", fontSize = 9.sp, letterSpacing = 0.5.sp,
                            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            s.pingMillis?.let { value ->
                                "${value} ms" + (s.pingAtMillis?.let { " · ${formatDateTime(it)}" } ?: "")
                            } ?: "Ölçülmedi",
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 13.sp
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Bağlantı altyapısı: Wear OS Data Layer. Android, eşleştirmeye göre Bluetooth veya başka uygun taşıma yolunu seçebilir; uygulama kesin fiziksel taşıma türünü güvenilir biçimde okuyamaz.",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (s.connected && s.statusStale) {
                StatusCard {
                    Text(
                        if (s.lastActiveMillis == null) "Saatten henüz durum raporu alınmadı"
                        else "Saatin son durum raporu eski",
                        color = StatusWarning,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        "Son rapor: ${s.lastActiveMillis?.let(::formatDateTime) ?: "Henüz yok"}. Pil, adım kaynağı ve Health Services bilgileri güncel olmayabilir.",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        "Yenile düğmesi saatten yeni bir durum raporu ister; saat çevrimdışıysa son rapor eski kalır.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }

            SectionHeading("Saat donanımı")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                MetricCard(
                    title = "Pil",
                    value = s.batteryPercent?.let { "${it}%" } ?: "—",
                    detail = when (s.charging) { true -> "Şarj oluyor"; false -> "Şarj olmuyor"; null -> "Durum yok" },
                    accent = when {
                        (s.batteryPercent ?: 100) <= 15 -> StatusWarning
                        else -> StatusGood
                    },
                    modifier = Modifier.weight(1f)
                )
                MetricCard(
                    title = "Model",
                    value = s.modelName ?: "Bilinmiyor",
                    detail = "Wear OS cihazı",
                    accent = StatusAccent,
                    modifier = Modifier.weight(1f)
                )
            }
            StatusCard {
                InfoRow("Saat uygulaması", s.appVersion?.let { "v$it" } ?: "Sürüm bilgisi yok")
                InfoRow("Son aktif sinyali", formatDateTime(s.lastActiveMillis))
                InfoRow("Son örnek zamanı", formatDateTime(s.lastSampleMillis))
                InfoRow(
                    "Son adım örneğinde bilek durumu",
                    when (s.onBody) { true -> "Bilekte"; false -> "Bilekte değil"; null -> "Veri yok" }
                )
                InfoRow("Adım servisi", healthStatusLabel(s.healthStatus))
            }

            SectionHeading("Adım ve eşitleme")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                MetricCard(
                    title = "Saat kaynaklı",
                    value = s.rawWatchSteps?.let(::formatCount) ?: "—",
                    detail = "Bugünkü ham örnekler",
                    accent = StatusAccent,
                    modifier = Modifier.weight(1f)
                )
                MetricCard(
                    title = "Birleştirilmiş",
                    value = formatCount(s.phoneMergedSteps),
                    detail = "Telefondaki günlük toplam",
                    accent = StatusGood,
                    modifier = Modifier.weight(1f)
                )
            }
            if ((s.rawWatchSteps ?: 0) > 0 && s.phoneMergedSteps == 0) {
                StatusCard {
                    Text(
                        "Saatte adım var; telefona yansımamış",
                        color = StatusWarning,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        "Son saat raporu ${formatCount(s.rawWatchSteps ?: 0)} ham adım gösteriyor, ancak telefonun günlük toplamı 0. Yenile düğmesi saatte saklanan adım örneklerini yeniden göndermeyi dener.",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            }
            StatusCard {
                InfoRow("Telefonda günlük toplam", formatCount(s.phoneMergedSteps) + " adım")
                InfoRow("Saatin günlük toplamı", s.watchMergedSteps?.let { formatCount(it) + " adım" } ?: "Veri bekleniyor")
                InfoRow("Saatten alınan hedef", s.watchGoal?.let { formatCount(it) + " adım" } ?: "Veri bekleniyor")
                InfoRow("Telefondaki hedef", formatCount(s.phoneGoal) + " adım")
                val goalMatches = s.goalMatches
                InfoRow(
                    "Hedefler",
                    when (goalMatches) { true -> "Eşit"; false -> "Farklı"; null -> "Henüz doğrulanmadı" },
                    valueColor = when (goalMatches) { true -> StatusGood; false -> StatusWarning; null -> MaterialTheme.colorScheme.onSurfaceVariant }
                )
            }

            if (s.lastError != null || refreshError != null) {
                StatusCard {
                    Text("Son uyarı", color = StatusWarning, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(refreshError ?: s.lastError.orEmpty(), color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("Yerel veriler silinmez; bağlantı geri geldiğinde senkronizasyon yeniden denenebilir.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Son yenileme: ${formatDateTime(s.refreshedAtMillis)}", fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { refresh(probePing = true) }, enabled = !refreshing) {
                    Text("Yanıtı ölç")
                }
            }
        }

        Text(
            "Bazı alanlar saat uygulaması son durum raporunu gönderdiğinde güncellenir. Saat çevrimdışıyken son alınan bilgiler gösterilir; canlı bağlantı ve ping bilgisi yeniden erişim kurulunca yenilenir.",
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun StatusCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(18.dp)) { content() }
    }
}

@Composable
private fun MetricCard(
    title: String,
    value: String,
    detail: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f))
    ) {
        Column(modifier = Modifier.padding(15.dp)) {
            Text(title, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text(value, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Text(detail, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SectionHeading(value: String) {
    Text(value, fontSize = 17.sp, fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(top = 4.dp, bottom = 1.dp))
}

@Composable
private fun InfoRow(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
            modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Text(value, color = valueColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
private fun DividerLine() {
    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)))
}

private fun formatCount(value: Int): String = "%,d".format(Locale.forLanguageTag("tr-TR"), value)

private fun formatDateTime(value: Long?): String {
    if (value == null || value <= 0L) return "Henüz yok"
    return runCatching {
        SimpleDateFormat("d MMM, HH:mm", Locale.forLanguageTag("tr-TR")).format(Date(value))
    }.getOrDefault("—")
}

private fun formatDuration(startMillis: Long?): String {
    if (startMillis == null || startMillis <= 0L) return "Yeni bağlantı gözlenmedi"
    val minutes = ((System.currentTimeMillis() - startMillis).coerceAtLeast(0L) / 60_000L)
    val hours = minutes / 60L
    val remainingMinutes = minutes % 60L
    return when {
        hours > 0L -> "${hours} sa ${remainingMinutes} dk"
        else -> "${remainingMinutes} dk"
    }
}

private fun healthStatusLabel(value: String?): String = when (value) {
    "permission_required" -> "Etkinlik izni gerekli"
    "unsupported" -> "Adım verisi desteklenmiyor"
    "health_services_error" -> "Health Services hatası"
    "passive_monitoring_registered" -> "Pasif adım takibi hazır"
    null -> "Veri bekleniyor"
    else -> value.replace('_', ' ')
}
