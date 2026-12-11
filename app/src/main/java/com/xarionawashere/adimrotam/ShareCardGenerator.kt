package com.xarionawashere.adimrotam

import com.xarionawashere.adimrotam.domain.model.*
import com.xarionawashere.adimrotam.domain.calculation.*
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object ShareCardGenerator {
    fun share(context: Context, workout: WorkoutSummary) {
        val file = create(context, workout)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, "AdımRotam ile yürüyüşüm: ${formatDistance(workout.distanceMeters)}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Yürüyüş kartını paylaş"))
    }

    private fun create(context: Context, workout: WorkoutSummary): File {
        val width = 1_080
        val height = 1_350
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val background = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(12, 25, 48) }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), background)
        val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(51, 211, 190) }
        canvas.drawRoundRect(RectF(64f, 64f, 1_016f, 1_286f), 48f, 48f, accent.apply { alpha = 40 })
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 64f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        }
        val subtitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(180, 199, 222)
            textSize = 36f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 86f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(180, 199, 222)
            textSize = 31f
        }
        canvas.drawText("AdımRotam", 100f, 160f, title)
        canvas.drawText("YÜRÜYÜŞ ÖZETİ", 100f, 220f, subtitle)
        val distance = formatDistance(workout.distanceMeters)
        canvas.drawText(distance, 100f, 410f, big)
        canvas.drawText("MESAFE", 100f, 465f, label)
        canvas.drawText(formatDuration(workout.durationSeconds), 100f, 620f, big)
        canvas.drawText("SÜRE", 100f, 675f, label)
        canvas.drawText(workout.steps.toString(), 100f, 830f, big)
        canvas.drawText("ADIM", 100f, 885f, label)
        canvas.drawText("${workout.calories} kcal · yaklaşık", 100f, 1_015f, subtitle)
        val date = SimpleDateFormat("d MMMM yyyy", Locale.forLanguageTag("tr-TR"))
            .format(Date(workout.startedAtMillis))
        canvas.drawText(date, 100f, 1_215f, label)
        val output = File(context.cacheDir, "share/walk-${workout.id}.png")
        output.parentFile?.mkdirs()
        FileOutputStream(output).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return output
    }
}
