package com.xarionawashere.adimrotam.wear

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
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
import org.json.JSONArray
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full-screen Open World map ported from Garajım's live-map flow and adapted for walking.
 * Base map tiles are served by OpenFreeMap (OpenStreetMap-derived); the recorded GPS trail stays local.
 */
class OpenWorldActivity : ComponentActivity() {
    private lateinit var mapView: MapView
    private lateinit var statusText: TextView
    private lateinit var routeSummaryText: TextView
    private var map: MapLibreMap? = null
    private var routeSource: GeoJsonSource? = null
    private var startSource: GeoJsonSource? = null
    private var positionSource: GeoJsonSource? = null
    private var latestLocation: Location? = null
    private var lastCameraLocation: Location? = null
    private var followLocation = true
    private var hasCenteredOnFix = false
    private var darkStyle = false
    private var locationUpdatesStarted = false

    private val handler = Handler(Looper.getMainLooper())
    private val refreshRoute = object : Runnable {
        override fun run() {
            refreshRouteLayers()
            handler.postDelayed(this, ROUTE_REFRESH_MILLIS)
        }
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!location.latitude.isFinite() || !location.longitude.isFinite()) return
            if (location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0) return
            latestLocation = location
            positionSource?.setGeoJson(locationFeature(location))
            updateGpsStatus(location)
            if (followLocation && (!hasCenteredOnFix || shouldRecenter(location))) {
                val camera = CameraUpdateFactory.newLatLngZoom(
                    LatLng(location.latitude, location.longitude),
                    WALK_ZOOM
                )
                if (hasCenteredOnFix) map?.animateCamera(camera, 420) else map?.moveCamera(camera)
                lastCameraLocation = Location(location)
                hasCenteredOnFix = true
            }
        }

        @Deprecated("Deprecated by Android")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) {
            statusText.text = "GPS sağlayıcısı kapalı"
        }
    }

    private val locationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
            if (granted) startLocationUpdates() else {
                statusText.text = "Konum izni gerekli · Haritayı gezebilirsin"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        darkStyle = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_DARK_STYLE, false)
        MapLibre.getInstance(applicationContext)
        mapView = MapView(this)
        mapView.onCreate(savedInstanceState)
        setContentView(buildScreen())
        mapView.getMapAsync { mapLibreMap ->
            map = mapLibreMap
            mapLibreMap.uiSettings.isLogoEnabled = false
            mapLibreMap.uiSettings.isAttributionEnabled = true
            mapLibreMap.uiSettings.isCompassEnabled = false
            mapLibreMap.cameraPosition = CameraPosition.Builder()
                .target(LatLng(DEFAULT_LATITUDE, DEFAULT_LONGITUDE))
                .zoom(DEFAULT_ZOOM)
                .build()
            mapLibreMap.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    followLocation = false
                    updateFollowLabel()
                }
            }
            loadMapStyle()
            requestLocationPermissionIfNeeded()
        }
    }

    private fun buildScreen(): View {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(5, 11, 21))
        }
        root.addView(
            mapView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = panelBackground()
            setPadding(dp(12), dp(8), dp(12), dp(8))
            addView(TextView(context).apply {
                text = "AÇIK DÜNYA"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            })
            statusText = TextView(context).apply {
                text = "Canlı harita yükleniyor…"
                textSize = 9f
                setTextColor(Color.rgb(57, 226, 208))
                gravity = Gravity.CENTER
                setPadding(0, dp(3), 0, 0)
            }
            addView(statusText)
            addView(TextView(context).apply {
                text = "OpenFreeMap · © OpenMapTiles · © OpenStreetMap"
                textSize = 7f
                setTextColor(Color.LTGRAY)
                gravity = Gravity.CENTER
                setPadding(0, dp(2), 0, 0)
            })
        }
        root.addView(
            header,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                setMargins(dp(8), dp(10), dp(8), 0)
            }
        )

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = panelBackground()
            setPadding(dp(8), dp(6), dp(8), dp(8))
            routeSummaryText = TextView(context).apply {
                text = "Rota hazırlanıyor…"
                textSize = 9f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(5))
            }
            addView(routeSummaryText)
            val controls = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            controls.addView(controlButton("KATMAN") { toggleMapStyle() }, weightedControlParams())
            controls.addView(controlButton("BENİ BUL") { recenterOnUser() }, weightedControlParams())
            controls.addView(controlButton("KAPAT") { finish() }, weightedControlParams())
            addView(controls)
        }
        root.addView(
            footer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                setMargins(dp(8), 0, dp(8), dp(9))
            }
        )
        return root
    }

    private fun controlButton(label: String, action: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 9f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(5), dp(10), dp(5), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.rgb(21, 34, 48))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.rgb(57, 226, 208))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }

    private fun weightedControlParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(3), 0, dp(3), 0)
        }

    private fun panelBackground() = GradientDrawable().apply {
        setColor(Color.argb(226, 5, 12, 22))
        cornerRadius = dp(18).toFloat()
        setStroke(dp(1), Color.argb(180, 69, 96, 117))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun loadMapStyle() {
        val target = map ?: return
        target.setStyle(Style.Builder().fromUri(styleUrl())) { loadedStyle ->
            routeSource = GeoJsonSource(ROUTE_SOURCE, emptyFeatureCollection())
            startSource = GeoJsonSource(START_SOURCE, emptyFeatureCollection())
            positionSource = GeoJsonSource(POSITION_SOURCE, emptyFeatureCollection())
            loadedStyle.addSource(routeSource!!)
            loadedStyle.addLayer(
                LineLayer(ROUTE_LAYER, ROUTE_SOURCE).withProperties(
                    lineColor("#25D7C5"),
                    lineWidth(4.0f),
                    lineOpacity(0.95f),
                    lineCap("round"),
                    lineJoin("round")
                )
            )
            loadedStyle.addSource(startSource!!)
            loadedStyle.addLayer(
                CircleLayer(START_LAYER, START_SOURCE).withProperties(
                    circleColor("#F2BD4B"),
                    circleRadius(4.0f),
                    circleStrokeColor("#07111E"),
                    circleStrokeWidth(1.5f)
                )
            )
            loadedStyle.addSource(positionSource!!)
            loadedStyle.addLayer(
                CircleLayer(POSITION_LAYER, POSITION_SOURCE).withProperties(
                    circleColor("#36C98F"),
                    circleRadius(6.0f),
                    circleStrokeColor("#FFFFFF"),
                    circleStrokeWidth(2.0f)
                )
            )
            latestLocation?.let { positionSource?.setGeoJson(locationFeature(it)) }
            refreshRouteLayers()
            statusText.text = if (darkStyle) "Gece haritası · GPS hazırlanıyor" else "Canlı harita · GPS hazırlanıyor"
        }
    }

    private fun styleUrl(): String =
        if (darkStyle) STYLE_FIORD else STYLE_LIBERTY

    private fun toggleMapStyle() {
        darkStyle = !darkStyle
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_DARK_STYLE, darkStyle)
            .apply()
        statusText.text = if (darkStyle) "Gece haritası yükleniyor…" else "Açık harita yükleniyor…"
        loadMapStyle()
    }

    private fun requestLocationPermissionIfNeeded() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (fine || coarse) {
            startLocationUpdates()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    private fun startLocationUpdates() {
        if (locationUpdatesStarted) return
        val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { provider -> runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false) }
        providers.forEach { provider ->
            // GPS_PROVIDER requires fine permission; NETWORK_PROVIDER accepts coarse or fine.
            if (provider == LocationManager.GPS_PROVIDER &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) !=
                    PackageManager.PERMISSION_GRANTED
            ) return@forEach
            if (provider == LocationManager.NETWORK_PROVIDER &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) !=
                    PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) !=
                    PackageManager.PERMISSION_GRANTED
            ) return@forEach

            try {
                manager.requestLocationUpdates(
                    provider, LOCATION_INTERVAL_MILLIS, LOCATION_MIN_DISTANCE_METERS,
                    locationListener, Looper.getMainLooper()
                )
            } catch (error: SecurityException) {
                statusText.text = "Konum izni gerekli"
            }
        }
        locationUpdatesStarted = true
        val lastKnown = providers.firstNotNullOfOrNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }
        if (lastKnown != null) {
            locationListener.onLocationChanged(lastKnown)
        } else if (providers.isEmpty()) {
            statusText.text = "Konum servisleri kapalı"
        } else {
            statusText.text = "GPS konumu bekleniyor…"
        }
    }

    private fun stopLocationUpdates() {
        if (!locationUpdatesStarted) return
        val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        runCatching { manager.removeUpdates(locationListener) }
        locationUpdatesStarted = false
    }

    private fun shouldRecenter(location: Location): Boolean {
        val previous = lastCameraLocation ?: return true
        return previous.distanceTo(location) >= RECENTER_DISTANCE_METERS
    }

    private fun recenterOnUser() {
        followLocation = true
        updateFollowLabel()
        val fix = latestLocation
        if (fix != null) {
            map?.animateCamera(
                CameraUpdateFactory.newLatLngZoom(LatLng(fix.latitude, fix.longitude), WALK_ZOOM),
                380
            )
            lastCameraLocation = Location(fix)
            hasCenteredOnFix = true
        } else {
            requestLocationPermissionIfNeeded()
        }
    }

    private fun updateFollowLabel() {
        val fix = latestLocation
        statusText.text = when {
            fix == null -> "Konum bekleniyor…"
            followLocation && fix.hasAccuracy() -> "GPS takipte · ±" + fix.accuracy.roundToInt() + " m"
            followLocation -> "GPS takipte"
            fix.hasAccuracy() -> "Harita serbest · GPS ±" + fix.accuracy.roundToInt() + " m"
            else -> "Harita serbest · GPS bağlı"
        }
    }

    private fun updateGpsStatus(location: Location) {
        statusText.text = if (location.hasAccuracy()) {
            "GPS takipte · ±" + location.accuracy.roundToInt() + " m"
        } else {
            "GPS konumu alındı"
        }
    }

    private fun refreshRouteLayers() {
        val points = readRoutePoints()
        routeSource?.setGeoJson(routeFeatureCollection(points))
        startSource?.setGeoJson(startFeatureCollection(points))
        val distance = formatDistance(routeDistanceMeters(points))
        routeSummaryText.text = "ROTA  " + distance + "  ·  " + points.size + " NOKTA"
    }

    private fun readRoutePoints(): List<LatLng> {
        return runCatching {
            val array = JSONArray(OpenWorldRouteStore.routeJson(applicationContext))
            buildList {
                for (index in 0 until array.length()) {
                    val point = array.optJSONArray(index) ?: continue
                    if (point.length() < 2) continue
                    val latitude = point.optDouble(0, Double.NaN)
                    val longitude = point.optDouble(1, Double.NaN)
                    if (latitude.isFinite() && longitude.isFinite() &&
                        latitude in -90.0..90.0 && longitude in -180.0..180.0
                    ) {
                        add(LatLng(latitude, longitude))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun routeFeatureCollection(points: List<LatLng>): FeatureCollection {
        if (points.size < 2) return emptyFeatureCollection()
        val coordinates = points.map { Point.fromLngLat(it.longitude, it.latitude) }
        val feature = Feature.fromGeometry(LineString.fromLngLats(coordinates))
        return FeatureCollection.fromFeatures(arrayOf(feature))
    }

    private fun startFeatureCollection(points: List<LatLng>): FeatureCollection {
        val first = points.firstOrNull() ?: return emptyFeatureCollection()
        return FeatureCollection.fromFeatures(
            arrayOf(Feature.fromGeometry(Point.fromLngLat(first.longitude, first.latitude)))
        )
    }

    private fun locationFeature(location: Location): FeatureCollection =
        FeatureCollection.fromFeatures(
            arrayOf(Feature.fromGeometry(Point.fromLngLat(location.longitude, location.latitude)))
        )

    private fun emptyFeatureCollection(): FeatureCollection =
        FeatureCollection.fromFeatures(emptyArray<Feature>())

    private fun routeDistanceMeters(points: List<LatLng>): Double {
        if (points.size < 2) return 0.0
        var distance = 0.0
        val result = FloatArray(1)
        for (index in 1 until points.size) {
            val previous = points[index - 1]
            val current = points[index]
            Location.distanceBetween(
                previous.latitude, previous.longitude,
                current.latitude, current.longitude,
                result
            )
            distance += result[0].toDouble()
        }
        return distance
    }

    private fun formatDistance(meters: Double): String =
        if (meters >= 1_000.0) {
            String.format(Locale.forLanguageTag("tr-TR"), "%.2f km", meters / 1_000.0)
        } else {
            String.format(Locale.forLanguageTag("tr-TR"), "%.0f m", meters)
        }

    override fun onStart() {
        super.onStart()
        if (::mapView.isInitialized) mapView.onStart()
    }

    override fun onResume() {
        super.onResume()
        if (::mapView.isInitialized) mapView.onResume()
        handler.removeCallbacks(refreshRoute)
        handler.post(refreshRoute)
        if (map != null) requestLocationPermissionIfNeeded()
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRoute)
        stopLocationUpdates()
        if (::mapView.isInitialized) mapView.onPause()
        super.onPause()
    }

    override fun onStop() {
        if (::mapView.isInitialized) mapView.onStop()
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        if (::mapView.isInitialized) mapView.onLowMemory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::mapView.isInitialized) mapView.onSaveInstanceState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopLocationUpdates()
        if (::mapView.isInitialized) mapView.onDestroy()
        super.onDestroy()
    }

    companion object {
        private const val PREFS = "adimrotam_open_world"
        private const val KEY_DARK_STYLE = "dark_style"
        private const val STYLE_LIBERTY = "https://tiles.openfreemap.org/styles/liberty"
        private const val STYLE_FIORD = "https://tiles.openfreemap.org/styles/fiord"
        private const val ROUTE_SOURCE = "adimrotam-walk-route"
        private const val START_SOURCE = "adimrotam-walk-start"
        private const val POSITION_SOURCE = "adimrotam-current-position"
        private const val ROUTE_LAYER = "adimrotam-walk-route-line"
        private const val START_LAYER = "adimrotam-walk-start-point"
        private const val POSITION_LAYER = "adimrotam-current-position-point"
        private const val DEFAULT_LATITUDE = 39.0
        private const val DEFAULT_LONGITUDE = 35.0
        private const val DEFAULT_ZOOM = 5.4
        private const val WALK_ZOOM = 16.0
        private const val LOCATION_INTERVAL_MILLIS = 2_500L
        private const val LOCATION_MIN_DISTANCE_METERS = 3f
        private const val ROUTE_REFRESH_MILLIS = 2_000L
        private const val RECENTER_DISTANCE_METERS = 8f
    }
}
