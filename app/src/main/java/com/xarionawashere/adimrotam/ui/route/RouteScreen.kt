package com.xarionawashere.adimrotam.ui.route

import com.xarionawashere.adimrotam.GpxFileCodec
import com.xarionawashere.adimrotam.OfflineMapRepository
import com.xarionawashere.adimrotam.OfflineMapPackage
import com.xarionawashere.adimrotam.OfflineMapTile
import com.xarionawashere.adimrotam.ui.theme.*
import com.xarionawashere.adimrotam.data.repository.FitnessRepository
import com.xarionawashere.adimrotam.shared.sync.SharedSettings
import com.xarionawashere.adimrotam.domain.model.*
import com.xarionawashere.adimrotam.domain.calculation.*
import com.xarionawashere.adimrotam.domain.route.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.tan

@Composable
internal fun RouteScreen(
    store: FitnessRepository,
    sharedSettings: SharedSettings,
    workouts: List<WorkoutSummary>,
    activeWorkout: WorkoutSummary?,
    onImportGpx: () -> Unit,
    onExportGpx: (String, List<WorkoutTrackPoint>) -> Unit,
    onImportMap: () -> Unit,
    onShareWorkout: (WorkoutSummary) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var favorites by remember { mutableStateOf(emptyList<FavoriteRoute>()) }
    var mapPackages by remember { mutableStateOf(emptyList<OfflineMapPackage>()) }
    var currentMap by remember { mutableStateOf<OfflineMapPackage?>(null) }
    var selectedFavoriteId by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedWorkoutId by rememberSaveable {
        mutableStateOf(activeWorkout?.id ?: workouts.firstOrNull()?.id ?: 0L)
    }
    var originalPoints by remember { mutableStateOf(emptyList<WorkoutTrackPoint>()) }
    var heartSamples by remember { mutableStateOf(emptyList<HeartRateSample>()) }
    var reverse by rememberSaveable { mutableStateOf(false) }
    var autoWalk by remember(sharedSettings.updatedAtMillis) {
        mutableStateOf(sharedSettings.autoWalkEnabled)
    }
    var voiceCoach by remember(sharedSettings.updatedAtMillis) {
        mutableStateOf(sharedSettings.voiceCoachEnabled)
    }
    var profileAge by remember(sharedSettings.updatedAtMillis) {
        mutableStateOf(sharedSettings.profileAge)
    }
    var manualHeartRate by rememberSaveable { mutableStateOf("") }
    var showSaveDialog by remember { mutableStateOf(false) }
    var routeName by remember { mutableStateOf("") }

    LaunchedEffect(store, selectedFavoriteId, selectedWorkoutId, activeWorkout?.id) {
        while (true) {
            val data = withContext(Dispatchers.IO) {
                val selectedFavorite = selectedFavoriteId?.let { store.getFavoriteRoute(it) }
                val chosenWorkout = if (selectedWorkoutId > 0L) store.getWorkout(selectedWorkoutId) else null
                listOf(
                    store.getFavoriteRoutes(),
                    selectedFavorite?.points ?: chosenWorkout?.let { store.getTrackPoints(it.id) }.orEmpty(),
                    chosenWorkout?.let { store.getHeartRateSamples(it.id) }.orEmpty()
                )
            }
            @Suppress("UNCHECKED_CAST")
            favorites = data[0] as List<FavoriteRoute>
            @Suppress("UNCHECKED_CAST")
            originalPoints = data[1] as List<WorkoutTrackPoint>
            @Suppress("UNCHECKED_CAST")
            heartSamples = data[2] as List<HeartRateSample>
            mapPackages = withContext(Dispatchers.IO) { OfflineMapRepository.list(context) }
            currentMap = withContext(Dispatchers.IO) { OfflineMapRepository.current(context) }
            delay(1_800L)
        }
    }

    val displayPoints = if (reverse) reverseTrackPoints(originalPoints) else originalPoints
    val selectedWorkout = workouts.firstOrNull { it.id == selectedWorkoutId }
        ?: activeWorkout?.takeIf { it.id == selectedWorkoutId }
    val selectedFavorite = favorites.firstOrNull { it.id == selectedFavoriteId }
    val selectedName = selectedFavorite?.name
        ?: selectedWorkout?.let {
            "Yürüyüş " + SimpleDateFormat("d MMM yyyy HH:mm", Locale.forLanguageTag("tr-TR"))
                .format(Date(it.startedAtMillis))
        } ?: "AdımRotam rotası"

    Column {
        Text(
            "Harita ve rotalar",
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(5.dp))
        Text(
            "Rotanı incele, GPX dosyasıyla taşı ve tekrar yürümek için kaydet.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(14.dp))

        InteractiveRouteMap(
            points = displayPoints,
            routeKey = selectedFavoriteId?.let { "favorite:$it" } ?: "workout:$selectedWorkoutId",
            offlineMapPath = currentMap?.path,
            modifier = Modifier.fillMaxWidth().height(280.dp)
        )
        Spacer(Modifier.height(7.dp))
        Text(
            if (currentMap != null) "Çevrimdışı paket: ${currentMap?.name}" else
                "Rota çizimi çevrimdışı çalışır. Sokak haritası için raster .mbtiles paketi ekle.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp
        )
        LaunchedEffect(originalPoints.size) {
            if (originalPoints.size < 2) reverse = false
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = reverse,
                onCheckedChange = { reverse = it },
                enabled = originalPoints.size >= 2
            )
            Column(modifier = Modifier.weight(1f)) {
                Text("Track Back", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    if (originalPoints.size >= 2) "Kaydedilen rotayı ters sırada göster · canlı yönlendirme değil"
                    else "Önce en az iki GPS noktası olan bir rota seç",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = onImportGpx, modifier = Modifier.weight(1f)) { Text("GPX içe aktar") }
            OutlinedButton(
                onClick = { if (originalPoints.size >= 2) onExportGpx(selectedName, originalPoints) },
                enabled = originalPoints.size >= 2,
                modifier = Modifier.weight(1f)
            ) { Text("GPX dışa aktar") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            FilledTonalButton(
                onClick = { routeName = selectedName; showSaveDialog = true },
                enabled = originalPoints.size >= 2,
                modifier = Modifier.weight(1f)
            ) { Text("Favorilere ekle") }
            FilledTonalButton(
                onClick = { selectedWorkout?.let(onShareWorkout) },
                enabled = selectedWorkout != null && !selectedWorkout.isInProgress,
                modifier = Modifier.weight(1f)
            ) { Text("Paylaşım kartı") }
        }

        Spacer(Modifier.height(14.dp))
        FeatureCard(title = "Çevrimdışı harita paketi", subtitle = "Raster MBTiles dosyaları cihazın özel alanına kopyalanır; uygulama internetten harita indirmez.") {
            Button(onClick = onImportMap, modifier = Modifier.fillMaxWidth()) {
                Text("MBTiles paketini içe aktar")
            }
            if (mapPackages.isEmpty()) {
                Text("Henüz harita paketi eklenmedi.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                mapPackages.forEach { pack ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(pack.name, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                            Text(formatFileSize(pack.sizeBytes), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                        }
                        TextButton(onClick = {
                            runCatching { OfflineMapRepository.select(context, pack.path) }
                            currentMap = OfflineMapRepository.current(context)
                        }) { Text(if (currentMap?.path == pack.path) "Seçili" else "Seç") }
                        TextButton(onClick = {
                            runCatching { OfflineMapRepository.remove(context, pack.path) }
                            mapPackages = OfflineMapRepository.list(context)
                            currentMap = OfflineMapRepository.current(context)
                        }) { Text("Sil") }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        FeatureCard(title = "Favori rotalar", subtitle = "GPX ile içe aktardığın veya yürüyüşlerinden kaydettiğin rotalar.") {
            if (favorites.isEmpty()) {
                Text("Henüz favori rota yok. Bir yürüyüş kaydını favorilere ekleyebilir ya da GPX içe aktarabilirsin.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                favorites.forEach { fav ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(fav.name, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                            Text("${formatDistance(fav.distanceMeters)} · ${fav.points.size} nokta", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                        }
                        TextButton(onClick = {
                            selectedFavoriteId = fav.id
                            selectedWorkoutId = 0L
                            reverse = false
                        }) { Text("Aç") }
                        TextButton(onClick = {
                            runCatching { store.deleteFavoriteRoute(fav.id) }
                            favorites = store.getFavoriteRoutes()
                            if (selectedFavoriteId == fav.id) selectedFavoriteId = null
                        }) { Text("Sil") }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        FeatureCard(title = "Yürüyüş geçmişinden rota seç", subtitle = "Son kayıtların rota çizgisine, tempo ve irtifa analizine eriş.") {
            val candidates = (listOfNotNull(activeWorkout) + workouts).distinctBy { it.id }.take(8)
            if (candidates.isEmpty()) {
                Text("Rota analizi için önce GPS izniyle bir yürüyüş kaydet.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                candidates.forEach { workout ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(SimpleDateFormat("d MMM · HH:mm", Locale.forLanguageTag("tr-TR")).format(Date(workout.startedAtMillis)), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                            Text("${formatDistance(workout.distanceMeters)} · ${formatDuration(workout.durationSeconds)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                        }
                        TextButton(onClick = {
                            selectedFavoriteId = null
                            selectedWorkoutId = workout.id
                            reverse = false
                        }) { Text(if (selectedWorkoutId == workout.id && selectedFavoriteId == null) "Seçili" else "Aç") }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        FeatureCard(title = "Tempo analizi", subtitle = "Tempo, kabul edilen GPS noktaları arasındaki süre/mesafeden hesaplanır; GPS boşlukları grafiği seyrekleştirebilir.") {
            val pace = buildPaceSeries(originalPoints)
            if (pace.isEmpty()) {
                Text("Tempo grafiği için yeterli GPS örneği yok.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("${formatPace(pace.map { it.secondsPerKilometer }.average())} ortalama örnek tempo", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                MiniLineChart(values = pace.map { it.secondsPerKilometer }, invert = true, modifier = Modifier.fillMaxWidth().height(120.dp))
                Text("Her nokta yaklaşık bir GPS aralığını temsil eder; anlık yarış temposu değildir.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Spacer(Modifier.height(14.dp))
        FeatureCard(title = "İrtifa profili", subtitle = "GPS cihazının sağladığı altimetre değerleri kullanılır; bazı telefonlar irtifa verisi vermeyebilir.") {
            val elevation = buildElevationSeries(originalPoints)
            if (elevation.size < 2) {
                Text("Bu rotada yeterli irtifa örneği kaydedilmedi.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val ascent = elevation.zipWithNext().sumOf { (a, b) -> (b.altitudeMeters - a.altitudeMeters).coerceAtLeast(0.0) }
                Text("Pozitif irtifa kazanımı yaklaşık ${ascent.roundToInt()} m", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                MiniLineChart(values = elevation.map { it.altitudeMeters }, modifier = Modifier.fillMaxWidth().height(110.dp))
            }
        }

        Spacer(Modifier.height(14.dp))
        FeatureCard(title = "Nabız ve antrenman bölgeleri", subtitle = "Yalnızca gerçekten ölçtüğün nabız değerini elle ekle. Donanımsal nabız sensörü bu sürümde devre dışı; tıbbi ölçüm değildir.") {
            if (heartSamples.isEmpty()) {
                Text("Bu yürüyüşte henüz nabız örneği yok. Telefonunda uyumlu sensör olmayabilir.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("Son ölçüm: ${heartSamples.last().bpm} bpm · ${heartSamples.size} örnek", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                MiniLineChart(values = heartSamples.map { it.bpm.toDouble() }, modifier = Modifier.fillMaxWidth().height(100.dp))
                if (profileAge in 1..110) {
                    val zones = heartRateZones(heartSamples, (220 - profileAge).coerceIn(100, 240))
                    zones.forEach { zone ->
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Z${zone.zone} · ${zone.label}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                                Text("${zone.lowerBpm}–${zone.upperBpm} bpm · ${formatDuration(zone.durationSeconds)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            LinearProgressIndicator(
                                progress = { (zone.durationSeconds / 600.0).toFloat().coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(4.dp)
                            )
                        }
                    }
                } else {
                    Text("Nabız bölgelerini hesaplamak için aşağıdan yaş aralığını ayarla.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (activeWorkout != null && !activeWorkout.isPaused) {
                androidx.compose.material3.OutlinedTextField(
                    value = manualHeartRate,
                    onValueChange = { manualHeartRate = it.filter(Char::isDigit).take(3) },
                    label = { Text("Manuel nabız (bpm)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val bpm = manualHeartRate.toIntOrNull()
                        if (bpm != null && bpm in 30..240) {
                            val workoutId = activeWorkout.id
                            val timestamp = System.currentTimeMillis()
                            scope.launch(Dispatchers.IO) {
                                store.addHeartRateSample(workoutId, timestamp, bpm)
                                selectedFavoriteId = null
                                selectedWorkoutId = workoutId
                                manualHeartRate = ""
                            }
                        }
                    },
                    enabled = manualHeartRate.toIntOrNull()?.let { it in 30..240 } == true,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Manuel ölçümü kaydet") }
            } else {
                Text(
                    "Manuel nabız eklemek için duraklatılmamış bir yürüyüş başlat. Nabzı gerçekten ölçüp kendin gir; uygulama değer uydurmaz.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
            }
            Text("Yaş: " + if (profileAge == 0) "ayarlanmadı" else profileAge.toString(), color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
            Slider(
                value = profileAge.toFloat(),
                onValueChange = { profileAge = it.roundToInt() },
                onValueChangeFinished = { store.setProfileAge(profileAge) },
                valueRange = 0f..100f,
                steps = 99
            )
            Text("0 = yaş bilgisi yok. Maksimum nabız hesabı yalnızca yaklaşık bir tahmindir.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
        }

        Spacer(Modifier.height(14.dp))
        FeatureCard(title = "Otomatik yürüyüş algılama", subtitle = "Açıksa, adım takibi hizmeti çalışırken 2 dakika içinde en az 45 adım görülürse bir yürüyüş başlatılır. Yanlış algılama ihtimali vardır.") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = autoWalk, onCheckedChange = {
                    autoWalk = it
                    store.setAutoWalkEnabled(it)
                })
                Text("Otomatik algılamayı aç", color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            }
        }

        Spacer(Modifier.height(14.dp))
        FeatureCard(title = "Çevrimdışı sesli koçluk", subtitle = "Yalnızca cihazda yüklü, ağ gerektirmeyen Türkçe ses varsa konuşur. Böyle bir ses yoksa sessiz kalır.") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = voiceCoach, onCheckedChange = {
                    voiceCoach = it
                    store.setVoiceCoachEnabled(it)
                })
                Text("Kilometre tamamlandığında sesli bildir", color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            }
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Rotayı favorilere ekle") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = routeName,
                    onValueChange = { routeName = it.take(80) },
                    label = { Text("Rota adı") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val points = originalPoints.toList()
                    val sourceId = selectedWorkoutId.takeIf { it > 0L && selectedFavoriteId == null }
                    val name = routeName.trim().ifBlank { "Favori rota" }
                    showSaveDialog = false
                    scope.launch(Dispatchers.IO) {
                        runCatching { store.saveFavoriteRoute(name, sourceId, points) }
                            .onSuccess {
                                favorites = store.getFavoriteRoutes()
                                selectedFavoriteId = it
                                selectedWorkoutId = 0L
                            }
                    }
                }, enabled = originalPoints.size >= 2) { Text("Kaydet") }
            },
            dismissButton = { TextButton(onClick = { showSaveDialog = false }) { Text("İptal") } }
        )
    }
}

@Composable
private fun FeatureCard(title: String, subtitle: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(15.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.height(4.dp))
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun MiniLineChart(values: List<Double>, modifier: Modifier = Modifier, invert: Boolean = false) {
    val finite = values.filter { it.isFinite() }
    val chartColor = MaterialTheme.colorScheme.primary
    var chartTarget by remember(values) { mutableFloatStateOf(0f) }
    val chartProgress by animateFloatAsState(chartTarget, tween(420), label = "route-chart-reveal")
    LaunchedEffect(values) { chartTarget = 1f }
    Canvas(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
            .padding(8.dp)
    ) {
        if (finite.size < 2) return@Canvas
        val low = finite.minOrNull() ?: return@Canvas
        val high = finite.maxOrNull() ?: return@Canvas
        val range = (high - low).takeIf { it > 0.0001 } ?: 1.0
        val path = Path()
        val visibleCount = (finite.size * chartProgress).toInt().coerceIn(2, finite.size)
        finite.take(visibleCount).forEachIndexed { index, value ->
            val x = size.width * index / (finite.size - 1).toFloat()
            val normalized = ((value - low) / range).toFloat()
            val y = size.height * (if (invert) normalized else 1f - normalized)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = chartColor,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun InteractiveRouteMap(
    points: List<WorkoutTrackPoint>,
    routeKey: String,
    offlineMapPath: String?,
    modifier: Modifier = Modifier
) {
    var tiles by remember { mutableStateOf(emptyList<OfflineMapTile>()) }
    var userZoom by remember(routeKey) { mutableFloatStateOf(1f) }
    var panOffset by remember(routeKey) { mutableStateOf(Offset.Zero) }
    var routeRevealTarget by remember(routeKey) { mutableFloatStateOf(0f) }
    val routeReveal by animateFloatAsState(routeRevealTarget, tween(240), label = "route-line-reveal")

    LaunchedEffect(routeKey, points.size >= 2) {
        // Reset only when the selected route changes or becomes displayable, not for each live GPS point.
        userZoom = 1f
        panOffset = Offset.Zero
        routeRevealTarget = if (points.size >= 2) 1f else 0f
    }
    LaunchedEffect(offlineMapPath, points) {
        tiles = withContext(Dispatchers.IO) {
            OfflineMapRepository.loadTilesForRoute(offlineMapPath, points)
        }
    }

    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    val routeColor = MaterialTheme.colorScheme.primary
    val finishColor = MaterialTheme.colorScheme.secondary
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(26.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Canvas(
            modifier = Modifier.fillMaxSize().pointerInput(points.size) {
                detectTransformGestures { _, pan, zoom, _ ->
                    userZoom = (userZoom * zoom).coerceIn(1f, 5f)
                    panOffset += pan
                }
            }
        ) {
            val grid = gridColor
            val step = 36.dp.toPx()
            var x = 0f
            while (x < size.width) {
                drawLine(grid, Offset(x, 0f), Offset(x, size.height), 1f)
                x += step
            }
            var y = 0f
            while (y < size.height) {
                drawLine(grid, Offset(0f, y), Offset(size.width, y), 1f)
                y += step
            }
            if (points.size < 2) return@Canvas
            val zoom = tiles.firstOrNull()?.zoomLevel ?: OfflineMapRepository.zoomForRoute(points)
            val world = points.map { mercatorWorldPoint(it.latitude, it.longitude, zoom) }
            val minX = world.minOf { it.x }
            val maxX = world.maxOf { it.x }
            val minY = world.minOf { it.y }
            val maxY = world.maxOf { it.y }
            val rangeX = (maxX - minX).coerceAtLeast(256.0)
            val rangeY = (maxY - minY).coerceAtLeast(256.0)
            val baseScale = min((size.width - 32f) / rangeX.toFloat(), (size.height - 32f) / rangeY.toFloat())
            val scale = baseScale * userZoom
            val centerX = (minX + maxX) / 2.0
            val centerY = (minY + maxY) / 2.0
            fun screen(wx: Double, wy: Double): Offset = Offset(
                ((wx - centerX) * scale + size.width / 2f + panOffset.x).toFloat(),
                ((wy - centerY) * scale + size.height / 2f + panOffset.y).toFloat()
            )

            tiles.forEach { tile ->
                val topLeft = screen(tile.x * 256.0, tile.y * 256.0)
                val sizePx = (256f * scale).roundToInt().coerceAtLeast(1)
                drawImage(
                    image = tile.bitmap.asImageBitmap(),
                    dstOffset = IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()),
                    dstSize = IntSize(sizePx, sizePx)
                )
            }
            val route = Path()
            val visiblePointCount = (world.size * routeReveal).toInt().coerceIn(1, world.size)
            world.take(visiblePointCount).forEachIndexed { index, point ->
                val location = screen(point.x, point.y)
                if (index == 0) route.moveTo(location.x, location.y) else route.lineTo(location.x, location.y)
            }
            drawPath(
                path = route,
                color = routeColor,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            world.firstOrNull()?.let { start ->
                val p = screen(start.x, start.y)
                drawCircle(Color.White, 8.dp.toPx(), p)
                drawCircle(routeColor, 5.dp.toPx(), p)
            }
            world.lastOrNull()?.takeIf { routeReveal >= 0.999f }?.let { finish ->
                val p = screen(finish.x, finish.y)
                drawCircle(finishColor, 8.dp.toPx(), p)
                drawCircle(Color.White, 4.dp.toPx(), p)
            }
        }
        if (points.size < 2) {
            Text(
                if (points.isEmpty()) "Henüz rota noktası yok" else "Rotayı göstermek için en az iki GPS noktası gerekli",
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold
            )
        } else {
            Text(
                if (tiles.isEmpty()) "GPS rotası · harita yok" else "Parmakla taşı · yakınlaştır",
                modifier = Modifier.align(Alignment.TopStart).padding(9.dp)
                    .clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)).padding(horizontal = 8.dp, vertical = 5.dp),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 10.sp
            )
            TextButton(
                onClick = {
                    userZoom = 1f
                    panOffset = Offset.Zero
                },
                modifier = Modifier.align(Alignment.TopEnd).padding(3.dp)
            ) {
                Text("Rotaya sığdır", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

private data class WorldPoint(val x: Double, val y: Double)

private fun mercatorWorldPoint(latitude: Double, longitude: Double, zoom: Int): WorldPoint {
    val safeLat = latitude.coerceIn(-85.05112878, 85.05112878)
    val scale = (1 shl zoom) * 256.0
    val x = (longitude.coerceIn(-180.0, 180.0) + 180.0) / 360.0 * scale
    val radians = safeLat * PI / 180.0
    val y = (1.0 - ln(tan(radians) + 1.0 / cos(radians)) / PI) / 2.0 * scale
    return WorldPoint(x, y)
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> "%.1f GB".format(Locale.US, bytes / 1_073_741_824.0)
    bytes >= 1_048_576L -> "%.1f MB".format(Locale.US, bytes / 1_048_576.0)
    else -> "${(bytes / 1_024L).coerceAtLeast(1L)} KB"
}
