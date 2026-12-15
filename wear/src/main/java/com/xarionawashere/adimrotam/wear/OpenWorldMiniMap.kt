package com.xarionawashere.adimrotam.wear

import org.json.JSONArray
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.wear.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max

private data class TrailPoint(val latitude: Double, val longitude: Double)

@Composable
internal fun OpenWorldMiniMap(
    routePointsJson: String,
    active: Boolean,
    paused: Boolean,
    modifier: Modifier = Modifier
) {
    val points = remember(routePointsJson) {
        runCatching {
            val source = JSONArray(routePointsJson)
            buildList {
                for (i in 0 until source.length()) {
                    val point = source.optJSONArray(i) ?: continue
                    if (point.length() < 2) continue
                    val lat = point.optDouble(0, Double.NaN)
                    val lon = point.optDouble(1, Double.NaN)
                    if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) {
                        add(TrailPoint(lat, lon))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }
    Box(modifier = modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF081521))) {
        Canvas(Modifier.fillMaxSize()) {
            val pad = 12.dp.toPx()
            val w = size.width
            val h = size.height
            val roads = listOf(
                listOf(Offset(-.05f, .72f), Offset(.18f, .60f), Offset(.34f, .35f), Offset(.57f, .28f), Offset(.79f, .43f), Offset(1.05f, .20f)),
                listOf(Offset(.12f, -.05f), Offset(.23f, .22f), Offset(.48f, .43f), Offset(.58f, .70f), Offset(.90f, .86f)),
                listOf(Offset(-.04f, .40f), Offset(.23f, .48f), Offset(.49f, .58f), Offset(.77f, .51f), Offset(1.04f, .43f))
            )
            roads.forEach { road ->
                val path = Path()
                road.forEachIndexed { index, p ->
                    val point = Offset(p.x * w, p.y * h)
                    if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                }
                drawPath(path, Color(0xFF1A2A39), style = Stroke(width = 5.dp.toPx()))
                drawPath(path, Color(0xFF243A4B), style = Stroke(width = 1.dp.toPx()))
            }
            if (points.isNotEmpty()) {
                val minLat = points.minOf { it.latitude }
                val maxLat = points.maxOf { it.latitude }
                val minLon = points.minOf { it.longitude }
                val maxLon = points.maxOf { it.longitude }
                val latSpan = max(maxLat - minLat, 0.00008)
                val lonSpan = max(maxLon - minLon, 0.00008)
                val usableW = (w - pad * 2).coerceAtLeast(1f)
                val usableH = (h - pad * 2).coerceAtLeast(1f)
                val projected = points.map {
                    Offset(
                        pad + (((it.longitude - minLon) / lonSpan).toFloat() * usableW),
                        h - pad - (((it.latitude - minLat) / latSpan).toFloat() * usableH)
                    )
                }
                if (projected.size >= 2) {
                    val trail = Path()
                    projected.forEachIndexed { index, p ->
                        if (index == 0) trail.moveTo(p.x, p.y) else trail.lineTo(p.x, p.y)
                    }
                    drawPath(trail, Color(0xFF39E2D0), style = Stroke(width = 3.dp.toPx()))
                }
                drawCircle(Color(0xFF58D68D), radius = 4.dp.toPx(), center = projected.first())
                drawCircle(Color(0xFFFFC857), radius = 4.dp.toPx(), center = projected.last())
            }
            drawRoundRect(
                color = Color(0x334F728A),
                topLeft = Offset.Zero,
                size = Size(w, h),
                cornerRadius = CornerRadius(14.dp.toPx()),
                style = Stroke(width = 1.dp.toPx())
            )
        }
        Column(
            modifier = Modifier.align(Alignment.TopStart).padding(7.dp)
                .clip(RoundedCornerShape(7.dp)).background(Color(0xCC06101A))
                .padding(horizontal = 6.dp, vertical = 3.dp)
        ) {
            Text("AÇIK DÜNYA · ROTA", color = Color(0xFF39E2D0), fontSize = 8.sp, fontWeight = FontWeight.ExtraBold)
            Text(
                when {
                    !active -> if (points.isEmpty()) "Yürüyüşte GPS rotası kaydet" else "${points.size} konum noktası"
                    paused -> "Duraklatıldı · rota korundu"
                    points.isEmpty() -> "GPS konumu bekleniyor…"
                    else -> "Canlı keşif rotası"
                },
                color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Medium
            )
        }
    }
}
