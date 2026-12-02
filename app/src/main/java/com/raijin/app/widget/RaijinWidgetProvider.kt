package com.raijin.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.widget.RemoteViews
import com.raijin.app.MainActivity
import com.raijin.app.R
import com.raijin.app.RaijinService
import com.raijin.app.TypeToRaijinActivity

class RaijinWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        for (widgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_raijin)

            val speakIntent = Intent(context, RaijinWidgetProvider::class.java).apply {
                action = ACTION_SPEAK
            }
            val speakPi = PendingIntent.getBroadcast(
                context,
                101,
                speakIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_btn_speak, speakPi)

            val typeIntent = Intent(context, TypeToRaijinActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val typePi = PendingIntent.getActivity(
                context,
                102,
                typeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_btn_type, typePi)

            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_SPEAK) return

        if (RaijinService.instance != null) {
            RaijinService.startVoiceListening()
            return
        }
        if (Settings.canDrawOverlays(context)) {
            try {
                val svcIntent = Intent(context, RaijinService::class.java).apply {
                    action = RaijinService.ACTION_VOICE_CAPTURE
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(svcIntent)
                } else {
                    context.startService(svcIntent)
                }
                return
            } catch (e: Exception) {
                Log.w(TAG, "Widget failed to start RaijinService: ${e.message}")
            }
        }
        context.startActivity(
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }

    companion object {
        const val ACTION_SPEAK = "com.raijin.app.widget.ACTION_SPEAK"
        private const val TAG = "RaijinWidget"
    }
}
