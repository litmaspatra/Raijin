package com.raijin.app.time

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.raijin.app.RaijinService
import com.raijin.app.permissions.ActionExecutor

/**
 * Fires Raijin's built-in alarms, countdown timers, and calendar event alerts
 * with high-priority notification, alert sound, and spoken announcement.
 */
class BuiltInTimeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TIME_ALERT) return
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val kind = intent.getStringExtra(EXTRA_KIND) ?: KIND_TIMER
        val label = intent.getStringExtra(EXTRA_LABEL)?.takeIf { it.isNotBlank() } ?: "Alert"

        BuiltInTimeEngine.onFired(context, id, kind)

        val title = when (kind) {
            KIND_ALARM -> "Raijin Alarm"
            KIND_EVENT -> "Calendar Event"
            else -> "Timer Finished"
        }
        val spoken = when (kind) {
            KIND_ALARM -> "Alarm: $label."
            KIND_EVENT -> "Calendar event starting now: $label."
            else -> "Time is up: $label."
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm?.getNotificationChannel(CHANNEL_ID) == null) {
            nm?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Raijin Alarms & Timers", NotificationManager.IMPORTANCE_HIGH).apply {
                    enableVibration(true)
                },
            )
        }
        val sound = RingtoneManager.getDefaultUri(
            if (kind == KIND_ALARM) RingtoneManager.TYPE_ALARM else RingtoneManager.TYPE_NOTIFICATION,
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(label)
            .setSound(sound)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .build()
        runCatching { nm?.notify(id.hashCode(), notif) }
            .onFailure { Log.w(TAG, "Could not post alert notification: ${it.message}") }

        RaijinService.showIslandInfo("$title: $label")
        ActionExecutor.tts?.speak(spoken)
    }

    companion object {
        const val ACTION_TIME_ALERT = "com.raijin.app.time.ACTION_TIME_ALERT"
        const val EXTRA_ID = "id"
        const val EXTRA_KIND = "kind"
        const val EXTRA_LABEL = "label"
        const val KIND_ALARM = "ALARM"
        const val KIND_TIMER = "TIMER"
        const val KIND_EVENT = "EVENT"
        private const val CHANNEL_ID = "raijin_time_alerts"
        private const val TAG = "BuiltInTimeReceiver"
    }
}
