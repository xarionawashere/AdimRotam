package com.xarionawashere.adimrotam

import android.os.Bundle
import androidx.activity.ComponentActivity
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AdimRotamApp() }
    }
}

private val NightNavy = Color(0xFF07152E)
private val DeepNavy = Color(0xFF0B2340)
private val CardNavy = Color(0xFF102945)
private val Turquoise = Color(0xFF40E6D1)
private val SkyBlue = Color(0xFF49B8F5)
private val SoftWhite = Color(0xFFF4F8FF)
private val MutedBlue = Color(0xFFA4B5CB)

@Composable
private fun AdimRotamApp() {
    var isDarkTheme by rememberSaveable { mutableStateOf(true) }
    var showWalkInfo by rememberSaveable { mutableStateOf(false) }

    AdimRotamTheme(darkTheme = isDarkTheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Spacer(Modifier.height(16.dp))
                AppHeader(
                    darkTheme = isDarkTheme,
                    onThemeToggle = { isDarkTheme = !isDarkTheme }
                )
                Spacer(Modifier.height(26.dp))
                DailyGoalCard()
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    StatCard(
                        title = "MESAFE",
                        value = "— km",
                        caption = "Yürüyüş kaydıyla",
                        modifier = Modifier.weight(1f)
                    )
                    StatCard(
                        title = "AKTİF SÜRE",
                        value = "— dk",
                        caption = "İlk rotanı bekliyor",
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(26.dp))
                Text(
                    text = "HAREKETE GEÇ",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
                Spacer(Modifier.height(10.dp))
                StartWalkingCard(onStart = { showWalkInfo = true })
                Spacer(Modifier.height(26.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Son yürüyüşlerin",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "0",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                Spacer(Modifier.height(12.dp))
                EmptyHistoryCard()
                Spacer(Modifier.height(26.dp))
                Text(
                    text = "ADIMROTAM  •  HER ADIMDA KENDİ ROTAN",
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.1.sp
                )
            }
        }

        if (showWalkInfo) {
            AlertDialog(
                onDismissRequest = { showWalkInfo = false },
                title = {
                    Text(
                        text = "GPS kaydı sıradaki adımda",
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        "Bu ilk sürümde uygulama iskeleti ve tema hazır. " +
                            "Gerçek adım sensörü, GPS rota kaydı ve yürüyüş geçmişi " +
                            "bir sonraki geliştirme adımında eklenecek."
                    )
                },
                confirmButton = {
                    TextButton(onClick = { showWalkInfo = false }) {
                        Text("Anladım")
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
private fun DailyGoalCard() {
    val goal = 8_000
    val steps = 0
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
        Column(modifier = Modifier.padding(24.dp)) {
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
                        text = "HEDEF  8.000",
                        color = Turquoise,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.3.sp
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = steps.toString(),
                    color = Color.White,
                    fontSize = 58.sp,
                    lineHeight = 62.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-2.5).sp
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "adım",
                    modifier = Modifier.padding(bottom = 9.dp),
                    color = Color(0xFFD3E6F4),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.height(21.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(CircleShape),
                color = Turquoise,
                trackColor = Color.White.copy(alpha = 0.14f)
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${(progress * 100).toInt()}% tamamlandı",
                    color = Color(0xFFE1EDF8),
                    fontSize = 12.sp
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "${remainingSteps(steps, goal)} adım kaldı",
                    color = Color(0xFFE1EDF8),
                    fontSize = 12.sp
                )
            }
            Spacer(Modifier.height(20.dp))
            Surface(
                color = Color.White.copy(alpha = 0.08f),
                shape = RoundedCornerShape(13.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("i", color = Turquoise, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Adım sensörü henüz etkinleştirilmedi.",
                        color = Color(0xFFD3E6F4),
                        fontSize = 12.sp
                    )
                }
            }
        }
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
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = value,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 23.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
private fun StartWalkingCard(onStart: () -> Unit) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.linearGradient(listOf(Turquoise, SkyBlue))),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "↗",
                        color = NightNavy,
                        fontSize = 27.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.width(13.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Yeni bir rota keşfet",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Yürüyüşlerini tek yerde topla.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().height(52.dp),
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
                Text(
                    text = "⌁",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.width(13.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Henüz yürüyüş kaydın yok",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "İlk rotan kaydedildiğinde burada görünecek.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }
    }
}
