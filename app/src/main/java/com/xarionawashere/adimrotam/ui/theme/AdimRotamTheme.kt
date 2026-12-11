package com.xarionawashere.adimrotam.ui.theme

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// AdımRotam's own palette: lagoon teal, mist blue and warm coral.
internal val NightNavy = Color(0xFF101B2B)
internal val DeepNavy = Color(0xFF18263A)
internal val CardNavy = Color(0xFF202F45)
internal val Turquoise = Color(0xFF63DCCB)
internal val SkyBlue = Color(0xFF8ABEF5)
internal val SoftWhite = Color(0xFFF4F7FB)
internal val MutedBlue = Color(0xFFB0BDCD)
internal val StepGreen = Color(0xFF8ED9AC)
internal val WarmCoral = Color(0xFFFF9F8B)
internal val Peach = Color(0xFFFFC9A9)
internal val MistBackground = Color(0xFFF1F5F8)
internal val InkNavy = Color(0xFF17283B)
internal val MutedInk = Color(0xFF64788B)
internal val PaleSurface = Color(0xFFFCFDFE)
internal val PaleBlue = Color(0xFFE6EFF5)

@Composable
internal fun AdimRotamTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val colors = if (darkTheme) {
        darkColorScheme(
            primary = Turquoise, onPrimary = NightNavy,
            secondary = SkyBlue, onSecondary = NightNavy,
            tertiary = WarmCoral, background = NightNavy,
            surface = DeepNavy, surfaceVariant = CardNavy,
            onBackground = SoftWhite, onSurface = SoftWhite,
            onSurfaceVariant = MutedBlue, outline = Color(0xFF35465B),
            error = WarmCoral
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF087F79), onPrimary = Color.White,
            secondary = Color(0xFF477EB8), onSecondary = Color.White,
            tertiary = Color(0xFFBD6253), background = MistBackground,
            surface = PaleSurface, surfaceVariant = PaleBlue,
            onBackground = InkNavy, onSurface = InkNavy,
            onSurfaceVariant = MutedInk, outline = Color(0xFFD9E3EA),
            error = Color(0xFFB84C42)
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable
internal fun AppHeader(darkTheme: Boolean, onThemeToggle: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(17.dp))
                .background(Brush.linearGradient(listOf(Turquoise, SkyBlue))),
            contentAlignment = Alignment.Center
        ) {
            Text("a.", color = NightNavy, fontWeight = FontWeight.Black, fontSize = 24.sp, letterSpacing = (-1.5).sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("AdımRotam", color = MaterialTheme.colorScheme.onBackground, fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.4).sp)
            Text("Kendi ritminde ilerle", color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
        FilledTonalButton(
            onClick = onThemeToggle, modifier = Modifier.size(48.dp), shape = CircleShape,
            contentPadding = PaddingValues(0.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.primary
            )
        ) { Text(if (darkTheme) "☼" else "☾", fontSize = 21.sp) }
    }
}

@Composable
internal fun AnimatedMetricText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    fontSize: androidx.compose.ui.unit.TextUnit = 22.sp,
    fontWeight: FontWeight = FontWeight.Bold,
    lineHeight: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    letterSpacing: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    textAlign: TextAlign? = null
) {
    AnimatedContent(
        targetState = text,
        transitionSpec = { fadeIn(tween(320)) togetherWith fadeOut(tween(220)) },
        label = "metric-change"
    ) { displayed ->
        Text(text = displayed, modifier = modifier, color = color, fontSize = fontSize,
            fontWeight = fontWeight, lineHeight = lineHeight, letterSpacing = letterSpacing,
            textAlign = textAlign, maxLines = 1)
    }
}

@Composable
internal fun AnimatedLinearProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant
) {
    val animatedProgress by animateFloatAsState(progress.coerceIn(0f, 1f), tween(420), label = "progress-fill")
    androidx.compose.material3.LinearProgressIndicator(
        progress = { animatedProgress }, modifier = modifier, color = color,
        trackColor = trackColor, strokeCap = StrokeCap.Round
    )
}

@Composable
internal fun CircularActivityProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 94.dp,
    trackColor: Color = Color.White.copy(alpha = 0.15f),
    progressColor: Color = Turquoise,
    textColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val animatedProgress by animateFloatAsState(progress.coerceIn(0f, 1f), tween(420), label = "circular-progress")
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val strokeWidth = 8.dp.toPx()
            drawArc(color = trackColor, startAngle = -90f, sweepAngle = 360f, useCenter = false,
                style = Stroke(strokeWidth, cap = StrokeCap.Round))
            drawArc(brush = Brush.sweepGradient(listOf(progressColor, SkyBlue, progressColor)),
                startAngle = -90f, sweepAngle = 360f * animatedProgress, useCenter = false,
                style = Stroke(strokeWidth, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${(animatedProgress * 100).toInt()}%", color = textColor,
                fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            Text("hedef", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
        }
    }
}
