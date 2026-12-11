package com.xarionawashere.adimrotam.ui.theme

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

internal val NightNavy = Color(0xFF07152E)
internal val DeepNavy = Color(0xFF0B2340)
internal val CardNavy = Color(0xFF102945)
internal val Turquoise = Color(0xFF40E6D1)
internal val SkyBlue = Color(0xFF49B8F5)
internal val SoftWhite = Color(0xFFF4F8FF)
internal val MutedBlue = Color(0xFFA4B5CB)
internal val StepGreen = Color(0xFF55D99A)
@Composable
internal fun AdimRotamTheme(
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
internal fun AppHeader(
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
