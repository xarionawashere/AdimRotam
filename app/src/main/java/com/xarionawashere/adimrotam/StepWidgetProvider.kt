package com.xarionawashere.adimrotam

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import com.xarionawashere.adimrotam.data.local.LocalFitnessStore
import java.util.Locale

internal class StepWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { id ->
            runCatching { updateWidget(context.applicationContext, appWidgetManager, id) }
                .onFailure {
                    Log.w(TAG, "Could not refresh step widget $id.", it)
                    showUnavailable(context.applicationContext, appWidgetManager, id)
                }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) refreshAll(context.applicationContext)
    }

    companion object {
        const val ACTION_REFRESH = "com.xarionawashere.adimrotam.REFRESH_STEP_WIDGET"
        private const val TAG = "AdimRotamWidget"
        private const val REQUEST_OPEN_APP = 8701

        fun refreshAll(context: Context) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context.applicationContext)
                val provider = ComponentName(context.applicationContext, StepWidgetProvider::class.java)
                val ids = manager.getAppWidgetIds(provider)
                if (ids.isNotEmpty()) StepWidgetProvider().onUpdate(context.applicationContext, manager, ids)
            }.onFailure { Log.w(TAG, "Could not enumerate step widgets for refresh.", it) }
        }

        private fun updateWidget(context: Context, manager: AppWidgetManager, id: Int) {
            val views = createViews(context)
            val store = LocalFitnessStore(context)
            try {
                val steps = store.getStepsForDay().coerceAtLeast(0)
                val goal = store.getDailyGoal().coerceAtLeast(1)
                val percent = (steps.toLong() * 100L / goal).toInt().coerceIn(0, 100)
                views.setTextViewText(R.id.widget_steps, formatCount(steps))
                views.setTextViewText(R.id.widget_goal, "Hedef: ${formatCount(goal)}")
                views.setTextViewText(R.id.widget_progress, "$percent% tamamlandı")
                views.setProgressBar(R.id.widget_progress_bar, 100, percent, false)
            } catch (error: Exception) {
                Log.w(TAG, "Could not read local steps for widget $id.", error)
                setUnavailable(views)
            } finally {
                store.close()
            }
            // Always update the widget, even if local storage could not be read.
            manager.updateAppWidget(id, views)
        }

        private fun showUnavailable(context: Context, manager: AppWidgetManager, id: Int) {
            manager.updateAppWidget(id, createViews(context).apply { setUnavailable(this) })
        }

        private fun createViews(context: Context): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_step_counter).apply {
                setOnClickPendingIntent(
                    R.id.widget_root,
                    PendingIntent.getActivity(
                        context,
                        REQUEST_OPEN_APP,
                        Intent(context, MainActivity::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or
                            if (android.os.Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
                    )
                )
            }

        private fun setUnavailable(views: RemoteViews) {
            views.setTextViewText(R.id.widget_steps, "—")
            views.setTextViewText(R.id.widget_goal, "Adım verisi okunamadı")
            views.setTextViewText(R.id.widget_progress, "Uygulamayı açıp yeniden dene")
            views.setProgressBar(R.id.widget_progress_bar, 100, 0, false)
        }

        private fun formatCount(value: Int): String =
            "%,d".format(Locale.forLanguageTag("tr-TR"), value)
    }
}
