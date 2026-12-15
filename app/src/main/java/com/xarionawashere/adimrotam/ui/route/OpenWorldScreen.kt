package com.xarionawashere.adimrotam.ui.route

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xarionawashere.adimrotam.data.repository.FitnessRepository
import com.xarionawashere.adimrotam.domain.model.WorkoutSummary
import com.xarionawashere.adimrotam.domain.model.WorkoutTrackPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full-screen phone Open World. The base map is online; walking points stay in the local
 * fitness database and are never uploaded by this screen.
 */
@Composable
internal fun OpenWorldScreen(
    store: FitnessRepository,
    activeWorkout: WorkoutSummary?,
    recentWorkouts: List<WorkoutSummary>,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val routeWorkout = activeWorkout ?: recentWorkouts.firstOrNull()
    var routePoints by remember { mutableStateOf(emptyList<WorkoutTrackPoint>()) }
    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    var routeSource by remember { mutableStateOf<GeoJsonSource?>(null) }
    var startSource by remember { mutableStateOf<GeoJsonSource?>(null) }
    var positionSource by remember { mutableStateOf<GeoJsonSource?>(null) }
    var currentLocation by remember { mutableStateOf<Location?>(null) }
    var lastCameraLocation by remember { mutableStateOf<Location?>(null) }
    var followLocation by remember { mutableStateOf(true) }
    var hasCenteredOnFix by remember { mutableStateOf(false) }
    var darkStyle by remember { mutableStateOf(false) }
    var gpsStatus by remember { mutableStateOf("Konum hazırlanıyor…") }
    var locationPermissionGranted by remember { mutableStateOf(hasLocationPermission(context)) }

    val latestRoutePoints = rememberUpdatedState(routePoints)
    val latestLocation = rememberUpdatedState(currentLocation)
    val latestGpsStatus = rememberUpdatedState(gpsStatus)

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        locationPermissionGranted = hasLocationPermission(context)
        if (!locationPermissionGranted) {
            gpsStatus = "Konum izni yok · Haritayı gezebilirsin"
        } else {
            gpsStatus = "GPS konumu bekleniyor…"
        }
    }

    LaunchedEffect(Unit) {
        if (!hasLocationPermission(context)) {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    LaunchedEffect(store, routeWorkout?.id) {
        while (true) {
            routePoints = withContext(Dispatchers.IO) {
                routeWorkout?.let { workout ->
                    runCatching { store.getTrackPoints(workout.id) }.getOrDefault(emptyList())
                }.orEmpty()
            }
            delay(1_500L)
        }
    }

    val mapView = remember(context) {
        MapLibre.getInstance(context.applicationContext)
        MapView(context).apply { onCreate(null) }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { mapView.onPause() }
            runCatching { mapView.onStop() }
            runCatching { mapView.onDestroy() }
            mapLibreMap = null
            routeSource = null
            startSource = null
            positionSource = null
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { map ->
            map.uiSettings.isLogoEnabled = false
            map.uiSettings.isAttributionEnabled = true
            map.uiSettings.isCompassEnabled = true
            map.cameraPosition = CameraPosition.Builder()
                .target(LatLng(DEFAULT_LATITUDE, DEFAULT_LONGITUDE))
                .zoom(DEFAULT_ZOOM)
                .build()
            map.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    followLocation = false
                    gpsStatus = currentLocation?.let { locationStatus(it, false) }
                        ?: "Harita serbest · konum bekleniyor"
                }
            }
            mapLibreMap = map
        }
    }

    LaunchedEffect(mapLibreMap, darkStyle) {
        val map = mapLibreMap ?: return@LaunchedEffect
        map.setStyle(Style.Builder().fromUri(if (darkStyle) STYLE_FIORD else STYLE_LIBERTY)) { style ->
            val route = GeoJsonSource(ROUTE_SOURCE, emptyCollection())
            val start = GeoJsonSource(START_SOURCE, emptyCollection())
            val position = GeoJsonSource(POSITION_SOURCE, emptyCollection())
            style.addSource(route)
            style.addLayer(
                LineLayer(ROUTE_LAYER, ROUTE_SOURCE).withProperties(
                    lineColor("#24D9C8"),
                    lineWidth(5.0f),
                    lineOpacity(0.95f),
                    lineCap("round"),
                    lineJoin("round")
                )
            )
            style.addSource(start)
            style.addLayer(
                CircleLayer(START_LAYER, START_SOURCE).withProperties(
                    circleColor("#F2BD4B"),
                    circleRadius(6.0f),
                    circleStrokeColor("#081522"),
                    circleStrokeWidth(2.0f)
                )
            )
            style.addSource(position)
            style.addLayer(
                CircleLayer(POSITION_LAYER, POSITION_SOURCE).withProperties(
                    circleColor("#36C98F"),
                    circleRadius(7.0f),
                    circleStrokeColor("#FFFFFF"),
                    circleStrokeWidth(2.5f)
                )
            )
            routeSource = route
            startSource = start
            positionSource = position
            route.setGeoJson(routeCollection(latestRoutePoints.value))
            start.setGeoJson(startCollection(latestRoutePoints.value))
            latestLocation.value?.let { position.setGeoJson(locationCollection(it)) }
            gpsStatus = latestGpsStatus.value
        }
    }

    LaunchedEffect(routePoints, routeSource, startSource) {
        routeSource?.setGeoJson(routeCollection(routePoints))
        startSource?.setGeoJson(startCollection(routePoints))
    }

    DisposableEffect(context, locationPermissionGranted, mapLibreMap) {
        if (!locationPermissionGranted) {
            onDispose { }
        } else {
            val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (manager == null) {
                gpsStatus = "Konum servisi kullanılamıyor"
                onDispose { }
            } else {
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (!location.latitude.isFinite() || !location.longitude.isFinite()) return
                        if (location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0) return
                        if (location.hasAccuracy() && location.accuracy > MAX_ACCEPTED_ACCURACY_METERS) {
                            gpsStatus = locationStatus(location, followLocation)
                            return
                        }
                        currentLocation = location
                        gpsStatus = locationStatus(location, followLocation)
                        positionSource?.setGeoJson(locationCollection(location))
                        if (followLocation && (!hasCenteredOnFix || shouldRecenter(lastCameraLocation, location))) {
                            val update = CameraUpdateFactory.newLatLngZoom(
                                LatLng(location.latitude, location.longitude),
                                WALK_ZOOM
                            )
                            if (hasCenteredOnFix) mapLibreMap?.animateCamera(update, CAMERA_ANIMATION_MILLIS)
                            else mapLibreMap?.moveCamera(update)
                            lastCameraLocation = Location(location)
                            hasCenteredOnFix = true
                        }
                    }

                    @Deprecated("Deprecated by Android")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    override fun onProviderEnabled(provider: String) {
                        gpsStatus = "GPS bağlı · konum alınıyor"
                    }
                    override fun onProviderDisabled(provider: String) {
                        gpsStatus = "Konum sağlayıcısı kapalı"
                    }
                }

                val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                    .filter { provider ->
                        runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
                    }
                providers.forEach { provider ->
                    if (provider == LocationManager.GPS_PROVIDER &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
                            PackageManager.PERMISSION_GRANTED
                    ) return@forEach
                    if (provider == LocationManager.NETWORK_PROVIDER &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
                            PackageManager.PERMISSION_GRANTED &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) !=
                            PackageManager.PERMISSION_GRANTED
                    ) return@forEach

                    try {
                        manager.requestLocationUpdates(
                            provider,
                            LOCATION_INTERVAL_MILLIS,
                            LOCATION_MIN_DISTANCE_METERS,
                            listener,
                            Looper.getMainLooper()
                        )
                    } catch (_: SecurityException) {
                        gpsStatus = "Konum alınamadı · izinleri kontrol et"
                    }
                }
                val lastKnown = providers.firstNotNullOfOrNull { provider ->
                    if (provider == LocationManager.GPS_PROVIDER &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
                            PackageManager.PERMISSION_GRANTED
                    ) return@firstNotNullOfOrNull null
                    if (provider == LocationManager.NETWORK_PROVIDER &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
                            PackageManager.PERMISSION_GRANTED &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) !=
                            PackageManager.PERMISSION_GRANTED
                    ) return@firstNotNullOfOrNull null
                    runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
                }
                if (lastKnown != null) {
                    listener.onLocationChanged(lastKnown)
                } else if (providers.isEmpty()) {
                    gpsStatus = "Konum servisleri kapalı · harita açık"
                } else if (!hasCenteredOnFix) {
                    gpsStatus = "GPS konumu bekleniyor…"
                }

                onDispose {
                    runCatching { manager.removeUpdates(listener) }
                }
            }
        }
    }

    val routeDistanceMeters = routePoints.sumOf { it.distanceFromPreviousMeters }.coerceAtLeast(0.0)
    val routeLabel = when {
        routeWorkout == null -> "Henüz yürüyüş kaydı yok"
        activeWorkout?.id == routeWorkout.id -> "Canlı yürüyüş rotası"
        else -> "Son yürüyüş rotası"
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF07121E))
    ) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier.fillMaxSize(),
            update = { }
        )

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(12.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xE9142230))
                .padding(horizontal = 16.dp, vertical = 13.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                "AÇIK DÜNYA",
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.4.sp
            )
            Spacer(Modifier.height(3.dp))
            Text(
                gpsStatus,
                color = Color(0xFF5DE4D4),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "OpenFreeMap · OpenStreetMap verisi",
                color = Color(0xFFBAC8D7),
                fontSize = 10.sp
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(12.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xED0A1724))
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        routeLabel,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        if (routePoints.size >= 2) {
                            "${formatDistance(routeDistanceMeters)}  ·  ${routePoints.size} nokta"
                        } else {
                            "Canlı konum ve harita keşfi"
                        },
                        color = Color(0xFFB5C4D2),
                        fontSize = 10.sp
                    )
                }
                Text(
                    if (darkStyle) "GECE" else "GÜNDÜZ",
                    color = Color(0xFF5DE4D4),
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 9.sp
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        darkStyle = !darkStyle
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = Color.White
                    )
                ) {
                    Text("Harita stili", fontSize = 11.sp, maxLines = 1)
                }
                Button(
                    onClick = {
                        val fix = currentLocation
                        if (fix == null) {
                            if (!hasLocationPermission(context)) {
                                locationPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            } else {
                                gpsStatus = "GPS konumu bekleniyor…"
                            }
                        } else {
                            followLocation = true
                            gpsStatus = locationStatus(fix, true)
                            mapLibreMap?.animateCamera(
                                CameraUpdateFactory.newLatLngZoom(
                                    LatLng(fix.latitude, fix.longitude),
                                    WALK_ZOOM
                                ),
                                CAMERA_ANIMATION_MILLIS
                            )
                            lastCameraLocation = Location(fix)
                            hasCenteredOnFix = true
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF21BBAA),
                        contentColor = Color(0xFF06201F)
                    )
                ) {
                    Text("Beni bul", fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            Text(
                "Harita © OpenStreetMap katkıcıları · OpenFreeMap",
                modifier = Modifier.fillMaxWidth(),
                color = Color(0xFF8E9BA9),
                fontSize = 9.sp
            )
        }
    }
}

private fun hasLocationPermission(context: Context): Boolean =
    hasFineLocationPermission(context) ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

private fun hasFineLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

private fun shouldRecenter(previous: Location?, current: Location): Boolean =
    previous == null || previous.distanceTo(current) >= RECENTER_DISTANCE_METERS

private fun locationStatus(location: Location, following: Boolean): String = when {
    following && location.hasAccuracy() ->
        "GPS takipte · ±${location.accuracy.roundToInt()} m"
    following -> "GPS takipte"
    location.hasAccuracy() -> "Harita serbest · GPS ±${location.accuracy.roundToInt()} m"
    else -> "Harita serbest · GPS bağlı"
}

private fun routeCollection(points: List<WorkoutTrackPoint>): FeatureCollection {
    if (points.size < 2) return emptyCollection()
    val geometry = LineString.fromLngLats(
        points.map { Point.fromLngLat(it.longitude, it.latitude) }
    )
    return FeatureCollection.fromFeatures(arrayOf(Feature.fromGeometry(geometry)))
}

private fun startCollection(points: List<WorkoutTrackPoint>): FeatureCollection {
    val first = points.firstOrNull() ?: return emptyCollection()
    return FeatureCollection.fromFeatures(
        arrayOf(Feature.fromGeometry(Point.fromLngLat(first.longitude, first.latitude)))
    )
}

private fun locationCollection(location: Location): FeatureCollection =
    FeatureCollection.fromFeatures(
        arrayOf(Feature.fromGeometry(Point.fromLngLat(location.longitude, location.latitude)))
    )

private fun emptyCollection(): FeatureCollection =
    FeatureCollection.fromFeatures(emptyArray<Feature>())

private fun formatDistance(meters: Double): String =
    if (meters >= 1_000.0) {
        String.format(Locale.forLanguageTag("tr-TR"), "%.2f km", meters / 1_000.0)
    } else {
        String.format(Locale.forLanguageTag("tr-TR"), "%.0f m", meters)
    }

private const val STYLE_LIBERTY = "https://tiles.openfreemap.org/styles/liberty"
private const val STYLE_FIORD = "https://tiles.openfreemap.org/styles/fiord"
private const val ROUTE_SOURCE = "adimrotam-phone-route"
private const val START_SOURCE = "adimrotam-phone-route-start"
private const val POSITION_SOURCE = "adimrotam-phone-position"
private const val ROUTE_LAYER = "adimrotam-phone-route-line"
private const val START_LAYER = "adimrotam-phone-route-start-circle"
private const val POSITION_LAYER = "adimrotam-phone-position-circle"
private const val DEFAULT_LATITUDE = 39.0
private const val DEFAULT_LONGITUDE = 35.0
private const val DEFAULT_ZOOM = 5.4
private const val WALK_ZOOM = 16.0
private const val LOCATION_INTERVAL_MILLIS = 2_500L
private const val LOCATION_MIN_DISTANCE_METERS = 3f
private const val RECENTER_DISTANCE_METERS = 8f
private const val MAX_ACCEPTED_ACCURACY_METERS = 100f
private const val CAMERA_ANIMATION_MILLIS = 420
