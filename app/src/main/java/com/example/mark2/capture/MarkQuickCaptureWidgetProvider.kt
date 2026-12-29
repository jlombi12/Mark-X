package com.example.mark2.capture

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.example.mark2.R

/**
 * Compact Obsidian/Burnt-Orange Home Screen quick-capture widget:
 * 1-tap text note or 1-tap voice thought without opening the full Mark dashboard.
 */
class MarkQuickCaptureWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_mark_quick_capture)

            val textIntent = Intent(context, QuickCaptureOverlayActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(QuickCaptureOverlayActivity.EXTRA_CAPTURE_MODE, QuickCaptureOverlayActivity.MODE_TEXT)
            }
            val textPendingIntent = PendingIntent.getActivity(
                context,
                appWidgetId * 10 + 1,
                textIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val voiceIntent = Intent(context, QuickCaptureOverlayActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(QuickCaptureOverlayActivity.EXTRA_CAPTURE_MODE, QuickCaptureOverlayActivity.MODE_VOICE)
            }
            val voicePendingIntent = PendingIntent.getActivity(
                context,
                appWidgetId * 10 + 2,
                voiceIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            views.setInt(R.id.widget_capture_logo, "setColorFilter", 0xFFDF4716.toInt())
            views.setOnClickPendingIntent(R.id.widget_capture_root, textPendingIntent)
            views.setOnClickPendingIntent(R.id.widget_capture_text_btn, textPendingIntent)
            views.setOnClickPendingIntent(R.id.widget_capture_mic_btn, voicePendingIntent)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
