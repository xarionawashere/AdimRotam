package com.xarionawashere.adimrotam

import com.xarionawashere.adimrotam.data.local.LocalFitnessStore
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

internal class StepWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { updateWidget(context, appWidgetManager, it) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) refreshAll(context)
    }

    companion object {
        const val ACTION_REFRESH = "com.xarionawashere.adimrotam.REFRESH_STEP_WIDGET"

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val provider = ComponentName(context, StepWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(provider)
            if (ids.isNotEmpty()) {
                StepWidgetProvider().onUpdate(context, manager, ids)
            }
        }

        private fun updateWidget(context: Context, manager: AppWidgetManager, id: Int) {
            val store = LocalFitnessStore(context)
            val steps = store.getStepsForDay()
            val goal = store.getDailyGoal().coerceAtLeast(1)
            val percent = (steps * 100 / goal).coerceIn(0, 100)
            val views = RemoteViews(context.packageName, R.layout.widget_step_counter).apply {
                setTextViewText(R.id.widget_steps, "%,d".format(java.util.Locale.forLanguageTag("tr-TR"), steps))
                setTextViewText(R.id.widget_goal, "Hedef: %,d".format(java.util.Locale.forLanguageTag("tr-TR"), goal))
                setTextViewText(R.id.widget_progress, "$percent% tamamlandı")
                setProgressBar(R.id.widget_progress_bar, 100, percent, false)
                setOnClickPendingIntent(
                    R.id.widget_root,
                    android.app.PendingIntent.getActivity(
                        context,
                        8701,
                        Intent(context, MainActivity::class.java),
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                            if (android.os.Build.VERSION.SDK_INT >= 23) android.app.PendingIntent.FLAG_IMMUTABLE else 0
                    )
                )
            }
            manager.updateAppWidget(id, views)
            store.close()
        }
    }
}
