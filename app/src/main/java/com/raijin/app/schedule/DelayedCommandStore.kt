package com.raijin.app.schedule

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.raijin.app.RaijinService
import com.raijin.app.reminder.ReminderBroadcastReceiver
import io.raijin.brain.DelayedCommandParser
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class DelayedCommand(
    val id: String = UUID.randomUUID().toString(),
    val command: String,
    val dueMs: Long,
    val risky: Boolean,
)

/**
 * One-shot "do X in N minutes". The command is dispatched through the normal Raijin path when it
 * fires, so every existing safety gate still applies. Risky commands (send/call/delete/search...)
 * only post a "Run now" notification instead of running unattended.
 */
object DelayedCommandStore {
    private const val FILE_NAME = "raijin_delayed_commands.json"
    private val lock = Any()

    fun list(context: Context): List<DelayedCommand> = synchronized(lock) {
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()
        runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val cmd = o.optString("command")
                if (cmd.isBlank()) return@mapNotNull null
                DelayedCommand(o.optString("id"), cmd, o.optLong("dueMs"), o.optBoolean("risky", true))
            }
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context, items: List<DelayedCommand>) {
        val arr = JSONArray()
        items.forEach { d ->
            arr.put(JSONObject().apply {
                put("id", d.id); put("command", d.command); put("dueMs", d.dueMs); put("risky", d.risky)
            })
        }
        File(context.applicationContext.filesDir, FILE_NAME).writeText(arr.toString())
    }

    fun add(context: Context, command: String, delayMs: Long): DelayedCommand = synchronized(lock) {
        val d = DelayedCommand(
            command = command.trim(),
            dueMs = System.currentTimeMillis() + delayMs,
            risky = DelayedCommandParser.isRisky(command),
        )
        save(context, list(context) + d)
        arm(context, d)
        d
    }

    /** Removes and returns the entry (so it can never fire twice). */
    fun take(context: Context, id: String): DelayedCommand? = synchronized(lock) {
        val all = list(context)
        val hit = all.firstOrNull { it.id == id } ?: return null
        save(context, all.filterNot { it.id == id })
        hit
    }

    fun find(context: Context, id: String): DelayedCommand? = list(context).firstOrNull { it.id == id }

    fun cancelAll(context: Context): Int = synchronized(lock) {
        val all = list(context)
        all.forEach { disarm(context, it.id) }
        save(context, emptyList())
        all.size
    }

    /** After reboot / clock change: re-arm future entries; entries already past due are reported, not run. */
    fun rearm(context: Context) = synchronized(lock) {
        val now = System.currentTimeMillis()
        val (future, past) = list(context).partition { it.dueMs > now }
        save(context, future)
        future.forEach { arm(context, it) }
        past.forEach { DelayedCommandReceiver.notifyMissed(context, it) }
    }

    private fun pending(context: Context, id: String): PendingIntent {
        val intent = Intent(context, DelayedCommandReceiver::class.java).apply {
            action = DelayedCommandReceiver.ACTION_FIRE
            putExtra(DelayedCommandReceiver.EXTRA_ID, id)
        }
        return PendingIntent.getBroadcast(
            context, ("delayed" + id).hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun arm(context: Context, d: DelayedCommand) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        ReminderBroadcastReceiver.scheduleAlarmCompat(am, d.dueMs, pending(context, d.id))
    }

    private fun disarm(context: Context, id: String) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pending(context, id)
        am.cancel(pi)
        pi.cancel()
    }
}

class DelayedCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        when (intent.action) {
            ACTION_FIRE -> {
                val d = DelayedCommandStore.take(context, id) ?: return
                if (!d.risky && RaijinService.isActive()) {
                    Log.i(TAG, "Running delayed command")
                    RaijinService.dispatchUtterance(d.command)
                } else {
                    // Risky, or Raijin is not running: ask instead of acting unattended.
                    askToRun(context, d.id, d.command, if (d.risky) "Run it now?" else "Raijin was not running. Run it now?")
                }
            }
            ACTION_CONFIRM -> {
                val cmd = intent.getStringExtra(EXTRA_COMMAND)?.takeIf { it.isNotBlank() } ?: return
                (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(("delayed" + id).hashCode())
                RaijinService.dispatchUtterance(cmd)
            }
        }
    }

    companion object {
        const val ACTION_FIRE = "com.raijin.app.schedule.ACTION_FIRE_DELAYED"
        const val ACTION_CONFIRM = "com.raijin.app.schedule.ACTION_CONFIRM_DELAYED"
        const val EXTRA_ID = "id"
        const val EXTRA_COMMAND = "command"
        private const val CHANNEL_ID = "raijin_delayed_commands"
        private const val TAG = "DelayedCommand"

        private fun channel(context: Context): NotificationManager? {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Scheduled commands", NotificationManager.IMPORTANCE_HIGH))
            }
            return nm
        }

        private fun askToRun(context: Context, id: String, command: String, title: String) {
            val nm = channel(context) ?: return
            val confirm = Intent(context, DelayedCommandReceiver::class.java).apply {
                action = ACTION_CONFIRM
                putExtra(EXTRA_ID, id)
                putExtra(EXTRA_COMMAND, command)
            }
            val pi = PendingIntent.getBroadcast(
                context, ("confirm" + id).hashCode(), confirm,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val n = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(command)
                .setStyle(NotificationCompat.BigTextStyle().bigText(command))
                .addAction(0, "Run now", pi)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(("delayed" + id).hashCode(), n) }
        }

        fun notifyMissed(context: Context, d: DelayedCommand) {
            val nm = channel(context) ?: return
            val n = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Scheduled command missed (phone was off)")
                .setContentText(d.command)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(("missed" + d.id).hashCode(), n) }
        }
    }
}

class DelayedCommandRearmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        DelayedCommandStore.rearm(context)
    }
}
