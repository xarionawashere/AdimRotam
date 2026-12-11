package com.xarionawashere.adimrotam

import com.xarionawashere.adimrotam.domain.model.*
import com.xarionawashere.adimrotam.domain.route.haversineDistanceMeters
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant

/** Handles standard GPX 1.1 track points without needing a network or third-party account. */
internal object GpxFileCodec {
    private const val GPX_NAMESPACE = "http://www.topografix.com/GPX/1/1"

    fun read(input: InputStream): List<WorkoutTrackPoint> {
        val parser = Xml.newPullParser()
        parser.setInput(input, "UTF-8")
        var event = parser.eventType
        var inPoint = false
        var latitude = Double.NaN
        var longitude = Double.NaN
        var altitude: Double? = null
        var timestamp = 0L
        val result = mutableListOf<WorkoutTrackPoint>()
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name.lowercase()) {
                    "trkpt", "rtept", "wpt" -> {
                        latitude = parser.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: Double.NaN
                        longitude = parser.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: Double.NaN
                        altitude = null
                        timestamp = 0L
                        inPoint = true
                    }
                    "ele" -> if (inPoint) altitude = parser.nextText().trim().toDoubleOrNull()
                    "time" -> if (inPoint) {
                        timestamp = runCatching { Instant.parse(parser.nextText().trim()).toEpochMilli() }
                            .getOrDefault(0L)
                    }
                }
                XmlPullParser.END_TAG -> if (
                    parser.name.equals("trkpt", true) ||
                    parser.name.equals("rtept", true) ||
                    parser.name.equals("wpt", true)
                ) {
                    if (inPoint && latitude in -90.0..90.0 && longitude in -180.0..180.0) {
                        val previous = result.lastOrNull()
                        val distance = previous?.let {
                            haversineDistanceMeters(it.latitude, it.longitude, latitude, longitude)
                        } ?: 0.0
                        result += WorkoutTrackPoint(
                            timestampMillis = timestamp.takeIf { it > 0L }
                                ?: (previous?.timestampMillis ?: System.currentTimeMillis()) + 1_000L,
                            latitude = latitude,
                            longitude = longitude,
                            accuracyMeters = 0f,
                            altitudeMeters = altitude,
                            speedMetersPerSecond = null,
                            distanceFromPreviousMeters = distance
                        )
                    }
                    inPoint = false
                }
            }
            event = parser.next()
        }
        require(result.size >= 2) { "GPX dosyasında en az iki geçerli rota noktası bulunmalı." }
        return result
    }

    fun write(output: OutputStream, name: String, points: List<WorkoutTrackPoint>) {
        require(points.size >= 2) { "GPX dışa aktarmak için en az iki rota noktası gerekli." }
        val serializer = Xml.newSerializer()
        serializer.setOutput(output, "UTF-8")
        serializer.startDocument("UTF-8", true)
        serializer.setPrefix("", GPX_NAMESPACE)
        serializer.startTag(GPX_NAMESPACE, "gpx")
            .attribute(null, "version", "1.1")
            .attribute(null, "creator", "AdımRotam")
        serializer.startTag(GPX_NAMESPACE, "trk")
        serializer.startTag(GPX_NAMESPACE, "name").text(name.ifBlank { "AdımRotam yürüyüşü" })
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
}
