package com.xarionawashere.adimrotam.wear

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import org.json.JSONArray

/** Local GPS route persistence adapted from Garajım's live map and route flow. */
internal object OpenWorldRouteStore {
    private const val TAG = "AdimRotamExplore"
    private const val PREFS = "adimrotam_open_world"
    private const val KEY_POINTS = "route_points"
    private const val MAX_POINTS = 2_000
    private val lock = Any()
    @Volatile private var locationManager: LocationManager? = null
    @Volatile private var listener: LocationListener? = null

    fun routeJson(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_POINTS, "[]") ?: "[]"

    fun start(context: Context, reset: Boolean) {
        val app = context.applicationContext
        if (reset) {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_POINTS, "[]").putLong("updated_at", System.currentTimeMillis()).apply()
            broadcast(app)
        }
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.i(TAG, "GPS permission not granted; walk tracking continues without route exploration.")
            return
        }
        synchronized(lock) {
            if (listener != null) return
            val manager = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
            val callback = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (!location.latitude.isFinite() || !location.longitude.isFinite()) return
                    if (location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0) return
                    if (location.hasAccuracy() && location.accuracy > 100f) return
                    if (appendPoint(app, location)) broadcast(app)
                }
                @Deprecated("Deprecated by Android")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) = Unit
            }
            try {
                manager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, 4_000L, 5f, callback, Looper.getMainLooper()
                )
                locationManager = manager
                listener = callback
                manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { appendPoint(app, it) }
                Log.i(TAG, "Offline open-world GPS route tracking started.")
            } catch (error: Exception) {
                Log.w(TAG, "Could not start GPS route tracking.", error)
            }
        }
    }

    fun stop(context: Context) {
        synchronized(lock) {
            val currentManager = locationManager
            val currentListener = listener
            if (currentManager != null && currentListener != null) {
                runCatching { currentManager.removeUpdates(currentListener) }
                    .onFailure { Log.w(TAG, "Could not stop GPS route updates.", it) }
            }
            locationManager = null
            listener = null
        }
        broadcast(context.applicationContext)
    }

    private fun appendPoint(context: Context, location: Location): Boolean = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val points = runCatching { JSONArray(prefs.getString(KEY_POINTS, "[]") ?: "[]") }
            .getOrElse { JSONArray() }
        val last = points.optJSONArray(points.length() - 1)
        if (last != null && last.length() >= 3) {
            val previous = Location("saved").apply {
                latitude = last.optDouble(0, 0.0)
                longitude = last.optDouble(1, 0.0)
                time = last.optLong(2, 0L)
            }
            if (location.time <= previous.time || location.distanceTo(previous) < 5f) return false
        }
        points.put(JSONArray().put(location.latitude).put(location.longitude).put(location.time))
        val bounded = if (points.length() <= MAX_POINTS) points else JSONArray().also { reduced ->
            for (index in 0 until points.length() step 2) reduced.put(points.optJSONArray(index))
            if (reduced.length() > 0 &&
                reduced.optJSONArray(reduced.length() - 1) != points.optJSONArray(points.length() - 1)
            ) reduced.put(points.optJSONArray(points.length() - 1))
        }
        prefs.edit().putString(KEY_POINTS, bounded.toString())
            .putLong("updated_at", System.currentTimeMillis()).apply()
        true
    }

    private fun broadcast(context: Context) {
        context.sendBroadcast(Intent(WearLocalStore.ACTION_STEPS_UPDATED).setPackage(context.packageName))
    }
}
