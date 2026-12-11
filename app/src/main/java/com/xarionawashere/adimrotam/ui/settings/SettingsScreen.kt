package com.xarionawashere.adimrotam.ui.settings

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

@Composable
internal fun SettingsScreen(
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
                shape = RoundedCornerShape(18.dp),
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
internal fun SettingsCard(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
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
