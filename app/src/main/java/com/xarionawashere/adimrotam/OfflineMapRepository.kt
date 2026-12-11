package com.xarionawashere.adimrotam

import com.xarionawashere.adimrotam.domain.model.*
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

internal data class OfflineMapPackage(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val importedAtMillis: Long
)

internal data class OfflineMapTile(
    val x: Int,
    val y: Int,
    val zoomLevel: Int,
    val bitmap: Bitmap
)

/**
 * Supports user-provided raster MBTiles packages. Nothing is downloaded in the background;
 * map packages are copied into the app's private storage and remain on this device.
 */
internal object OfflineMapRepository {
    private const val PREFERENCES = "adimrotam_offline_maps"
    private const val KEY_CURRENT = "current_map_path"
    private const val MAX_PACKAGE_BYTES = 1_500L * 1024L * 1024L

    fun list(context: Context): List<OfflineMapPackage> {
        val directory = mapDirectory(context)
        val currentPath = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getString(KEY_CURRENT, null)
        return directory.listFiles()
            ?.filter { it.isFile && it.extension.equals("mbtiles", true) }
            ?.map { file ->
                OfflineMapPackage(
                    name = file.name,
                    path = file.absolutePath,
                    sizeBytes = file.length(),
                    importedAtMillis = file.lastModified()
                )
            }
            ?.sortedByDescending { it.path == currentPath }
            ?: emptyList()
    }

    fun current(context: Context): OfflineMapPackage? {
        val path = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getString(KEY_CURRENT, null) ?: return null
        val file = File(path)
        return if (file.isFile) {
            OfflineMapPackage(file.name, file.absolutePath, file.length(), file.lastModified())
        } else null
    }

    fun importPackage(context: Context, uri: Uri): OfflineMapPackage {
        val resolver = context.contentResolver
        val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            ?.takeIf { it.isNotBlank() } ?: "offline-map.mbtiles"
        require(displayName.endsWith(".mbtiles", true)) {
            "Yalnızca raster MBTiles (.mbtiles) harita paketleri destekleniyor."
        }
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val directory = mapDirectory(context)
        val target = File(directory, safeName)
        val temp = File(directory, "$safeName.importing")
        resolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Harita dosyası okunamadı." }
            FileOutputStream(temp).use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_PACKAGE_BYTES) { "Harita paketi 1,5 GB sınırını aşıyor." }
                    output.write(buffer, 0, read)
                }
                output.fd.sync()
            }
        }
        try {
            SQLiteDatabase.openDatabase(temp.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val hasTiles = db.rawQuery(
                    "SELECT 1 FROM sqlite_master WHERE type='table' AND name='tiles' LIMIT 1",
                    null
                ).use { it.moveToFirst() }
                require(hasTiles) { "Bu dosya MBTiles raster harita paketi değil veya tiles tablosu yok." }
                db.rawQuery("SELECT tile_data FROM tiles LIMIT 1", null).use { cursor ->
                    require(cursor.moveToFirst()) { "Harita paketinde kullanılabilir karo bulunamadı." }
                }
            }
            if (target.exists()) target.delete()
            check(temp.renameTo(target)) { "Harita paketi güvenli şekilde kaydedilemedi." }
        } catch (error: Exception) {
            temp.delete()
            throw error
        }
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString(KEY_CURRENT, target.absolutePath).apply()
        return OfflineMapPackage(target.name, target.absolutePath, target.length(), target.lastModified())
    }

    fun select(context: Context, path: String) {
        require(File(path).isFile) { "Seçilen harita paketi bulunamadı." }
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString(KEY_CURRENT, path).apply()
    }

    fun remove(context: Context, path: String) {
        val file = File(path)
        val removed = file.delete()
        require(removed || !file.exists()) { "Harita paketi silinemedi." }
        val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_CURRENT, null) == path) {
            prefs.edit().remove(KEY_CURRENT).apply()
        }
    }

    /**
     * Reads only raster tile rows touched by the supplied route. Vector/PBF MBTiles are
     * intentionally rejected by the image decoder rather than rendered as blank imagery.
     */
    fun loadTilesForRoute(
        packagePath: String?,
        points: List<WorkoutTrackPoint>,
        requestedZoom: Int = 15
    ): List<OfflineMapTile> {
        if (packagePath.isNullOrBlank() || points.isEmpty() || !File(packagePath).isFile) return emptyList()
        val db = runCatching {
            SQLiteDatabase.openDatabase(packagePath, null, SQLiteDatabase.OPEN_READONLY)
        }.getOrNull() ?: return emptyList()
        db.use { database ->
            val zoomRange = database.rawQuery("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles", null).use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0) && !cursor.isNull(1)) {
                    cursor.getInt(0).coerceIn(1, 19) to cursor.getInt(1).coerceIn(1, 19)
                } else {
                    return emptyList()
                }
            }
            var zoom = requestedZoom.coerceIn(zoomRange.first, zoomRange.second)
            var xBounds: IntRange
            var yBounds: IntRange
            while (true) {
                val tiles = points.map { tileFor(it.latitude, it.longitude, zoom) }
                xBounds = (tiles.minOf { it.first }..tiles.maxOf { it.first })
                yBounds = (tiles.minOf { it.second }..tiles.maxOf { it.second })
                if ((xBounds.count() * yBounds.count()) <= 64 || zoom <= 3) break
                zoom--
            }
            val tileCount = 1 shl zoom
            val result = mutableListOf<OfflineMapTile>()
            for (x in xBounds) for (y in yBounds) {
                val tmsY = tileCount - 1 - y
                val bytes = runCatching {
                    database.rawQuery(
                        "SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=? LIMIT 1",
                        arrayOf(zoom.toString(), x.toString(), tmsY.toString())
                    ).use { cursor -> if (cursor.moveToFirst()) cursor.getBlob(0) else null }
                }.getOrNull() ?: continue
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                result += OfflineMapTile(x, y, zoom, bitmap)
            }
            return result
        }
    }

    fun tileFor(latitude: Double, longitude: Double, zoom: Int): Pair<Int, Int> {
        val safeLat = latitude.coerceIn(-85.05112878, 85.05112878)
        val count = 1 shl zoom
        val x = floor((longitude.coerceIn(-180.0, 180.0) + 180.0) / 360.0 * count)
            .toInt().coerceIn(0, count - 1)
        val radians = safeLat * PI / 180.0
        val y = floor((1.0 - ln(tan(radians) + 1.0 / kotlin.math.cos(radians)) / PI) / 2.0 * count)
            .toInt().coerceIn(0, count - 1)
        return x to y
    }

    fun zoomForRoute(points: List<WorkoutTrackPoint>, requestedZoom: Int = 15): Int {
        if (points.isEmpty()) return requestedZoom
        var zoom = requestedZoom.coerceIn(1, 19)
        while (zoom > 3) {
            val tiles = points.map { tileFor(it.latitude, it.longitude, zoom) }
            val width = (tiles.maxOf { it.first } - tiles.minOf { it.first } + 1)
            val height = (tiles.maxOf { it.second } - tiles.minOf { it.second } + 1)
            if (width * height <= 64) break
            zoom--
        }
        return zoom
    }

    private fun mapDirectory(context: Context): File =
        File(context.filesDir, "offline-maps").apply { mkdirs() }
}
