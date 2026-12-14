package com.xarionawashere.adimrotam

import android.util.Xml
import com.xarionawashere.adimrotam.domain.model.WorkoutTrackPoint
import com.xarionawashere.adimrotam.domain.route.haversineDistanceMeters
import org.xmlpull.v1.XmlPullParser
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant

/**
 * Reads and writes GPX without a network service.
 *
 * File and point limits protect older phones from accidentally selected, corrupt, or hostile
 * files. A GPX waypoint list is not mixed into a recorded track/route: it is only used as a
 * fallback when no track or route contains at least two points.
 */
internal object GpxFileCodec {
    private const val GPX_NAMESPACE = "http://www.topografix.com/GPX/1/1"
    private const val GPX_NAMESPACE_V10 = "http://www.topografix.com/GPX/1/0"
    private const val MAX_FILE_BYTES = 20L * 1024L * 1024L
    private const val MAX_POINTS = 100_000

    fun read(input: InputStream): List<WorkoutTrackPoint> {
        val parser = Xml.newPullParser()
        // The Android pull parser normally disables document declarations, but make the intent
        // explicit where the implementation supports the feature.
        runCatching { parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
        parser.setInput(SizeLimitedInputStream(input, MAX_FILE_BYTES), null)

        var event = parser.eventType
        var rootSeen = false
        var currentPointKind: String? = null
        var latitude = Double.NaN
        var longitude = Double.NaN
        var altitude: Double? = null
        var timestamp = 0L
        var pointCount = 0
        val trackPoints = mutableListOf<WorkoutTrackPoint>()
        val routePoints = mutableListOf<WorkoutTrackPoint>()
        val waypoints = mutableListOf<WorkoutTrackPoint>()

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name.lowercase()
                    val namespace = parser.namespace.orEmpty()
                    if (!rootSeen) {
                        rootSeen = true
                        require(tag == "gpx") { "Seçilen dosyanın kök öğesi GPX değil." }
                        require(isSupportedGpxNamespace(namespace)) {
                            "GPX ad alanı desteklenmiyor."
                        }
                    }

                    // Ignore foreign extension elements; their local names may happen to match
                    // GPX names such as trkpt, ele, or time.
                    if (isSupportedGpxNamespace(namespace)) {
                        when (tag) {
                            "trkpt", "rtept", "wpt" -> {
                                require(currentPointKind == null) { "GPX dosyasında iç içe rota noktası bulundu." }
                                pointCount += 1
                                require(pointCount <= MAX_POINTS) {
                                    "GPX dosyası en fazla $MAX_POINTS nokta içerebilir."
                                }
                                currentPointKind = tag
                                latitude = parser.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: Double.NaN
                                longitude = parser.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: Double.NaN
                                altitude = null
                                timestamp = 0L
                            }
                            "ele" -> if (currentPointKind != null) {
                                altitude = parser.nextText().trim().toDoubleOrNull()?.takeIf { it.isFinite() }
                            }
                            "time" -> if (currentPointKind != null) {
                                timestamp = runCatching { Instant.parse(parser.nextText().trim()).toEpochMilli() }
                                    .getOrDefault(0L)
                            }
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    if (isSupportedGpxNamespace(parser.namespace.orEmpty())) {
                        val tag = parser.name.lowercase()
                        if (tag == currentPointKind) {
                            val target = when (currentPointKind) {
                                "trkpt" -> trackPoints
                                "rtept" -> routePoints
                                "wpt" -> waypoints
                                else -> null
                            }
                            if (target != null && latitude.isFinite() && longitude.isFinite() &&
                                latitude in -90.0..90.0 && longitude in -180.0..180.0
                            ) {
                                val previous = target.lastOrNull()
                                val fallbackTimestamp = (previous?.timestampMillis ?: System.currentTimeMillis()) + 1_000L
                                val distance = previous?.let {
                                    haversineDistanceMeters(it.latitude, it.longitude, latitude, longitude)
                                } ?: 0.0
                                target += WorkoutTrackPoint(
                                    timestampMillis = timestamp.takeIf { it > 0L } ?: fallbackTimestamp,
                                    latitude = latitude,
                                    longitude = longitude,
                                    accuracyMeters = 0f,
                                    altitudeMeters = altitude,
                                    speedMetersPerSecond = null,
                                    distanceFromPreviousMeters = distance
                                )
                            }
                            currentPointKind = null
                        }
                    }
                }
            }
            event = parser.next()
        }

        require(rootSeen) { "GPX dosyası boş." }
        val result = listOf(trackPoints, routePoints, waypoints).firstOrNull { it.size >= 2 }
            ?: throw IllegalArgumentException("GPX dosyasında en az iki geçerli track, route veya waypoint noktası bulunmalı.")
        return result
    }

    private fun isSupportedGpxNamespace(namespace: String): Boolean =
        namespace.isBlank() || namespace == GPX_NAMESPACE || namespace == GPX_NAMESPACE_V10

    fun write(output: OutputStream, name: String, points: List<WorkoutTrackPoint>) {
        require(points.size >= 2) { "GPX dışa aktarmak için en az iki rota noktası gerekli." }
        require(points.size <= MAX_POINTS) { "Tek GPX dosyası en fazla $MAX_POINTS nokta içerebilir." }
        points.forEach { point ->
            require(
                point.latitude.isFinite() && point.longitude.isFinite() &&
                    point.latitude in -90.0..90.0 && point.longitude in -180.0..180.0
            ) { "Rotada geçersiz GPS koordinatı bulundu; GPX dışa aktarılamadı." }
        }

        val serializer = Xml.newSerializer()
        serializer.setOutput(output, "UTF-8")
        serializer.startDocument("UTF-8", true)
        serializer.setPrefix("", GPX_NAMESPACE)
        serializer.startTag(GPX_NAMESPACE, "gpx")
            .attribute(null, "version", "1.1")
            .attribute(null, "creator", "AdımRotam")
        serializer.startTag(GPX_NAMESPACE, "trk")
        serializer.startTag(GPX_NAMESPACE, "name")
            .text(name.trim().take(80).ifBlank { "AdımRotam yürüyüşü" })
            .endTag(GPX_NAMESPACE, "name")
        serializer.startTag(GPX_NAMESPACE, "trkseg")
        points.forEach { point ->
            serializer.startTag(GPX_NAMESPACE, "trkpt")
                .attribute(null, "lat", point.latitude.toString())
                .attribute(null, "lon", point.longitude.toString())
            point.altitudeMeters?.takeIf { it.isFinite() }?.let {
                serializer.startTag(GPX_NAMESPACE, "ele").text(it.toString()).endTag(GPX_NAMESPACE, "ele")
            }
            if (point.timestampMillis > 0L) {
                serializer.startTag(GPX_NAMESPACE, "time")
                    .text(Instant.ofEpochMilli(point.timestampMillis).toString())
                    .endTag(GPX_NAMESPACE, "time")
            }
            serializer.endTag(GPX_NAMESPACE, "trkpt")
        }
        serializer.endTag(GPX_NAMESPACE, "trkseg")
        serializer.endTag(GPX_NAMESPACE, "trk")
        serializer.endTag(GPX_NAMESPACE, "gpx")
        serializer.endDocument()
        serializer.flush()
    }

    private class SizeLimitedInputStream(
        input: InputStream,
        private val maxBytes: Long
    ) : FilterInputStream(input) {
        private var bytesRead = 0L

        override fun read(): Int {
            val value = super.read()
            if (value != -1) account(1)
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            val allowed = (maxBytes - bytesRead + 1L).coerceAtLeast(1L).coerceAtMost(length.toLong()).toInt()
            val count = super.read(buffer, offset, allowed)
            if (count > 0) account(count.toLong())
            return count
        }

        private fun account(count: Long) {
            bytesRead += count
            if (bytesRead > maxBytes) {
                throw IOException("GPX dosyası 20 MB sınırını aşıyor.")
            }
        }
    }
}
