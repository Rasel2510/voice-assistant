package com.ayesha.voice

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.ayesha.voice.engine.VoxService

class VoxWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> updateWidget(context, mgr, id) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE) {
            if (VoxService.sessionActive) {
                VoxService.stopSession(context)
            } else {
                VoxService.startSession(context)
            }
            refreshAll(context)
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.ayesha.voice.WIDGET_TOGGLE"

        fun refreshAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, VoxWidget::class.java))
            ids.forEach { id -> updateWidget(context, mgr, id) }
        }

        private fun updateWidget(context: Context, mgr: AppWidgetManager, id: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_vox)

            val toggleIntent = Intent(context, VoxWidget::class.java).setAction(ACTION_TOGGLE)
            val pending = PendingIntent.getBroadcast(
                context, 0, toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_mic, pending)

            if (VoxService.sessionActive) {
                views.setInt(R.id.widget_mic, "setBackgroundResource", R.drawable.widget_bg_active)
            } else {
                views.setInt(R.id.widget_mic, "setBackgroundResource", R.drawable.widget_bg)
            }

            mgr.updateAppWidget(id, views)
        }
    }
}
