package com.raijin.app.cron

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.raijin.app.RaijinService
import com.raijin.app.reminder.ReminderBroadcastReceiver
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class ScheduledTask(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val command: String,
    val intervalMinutes: Long,
    val enabled: Boolean = true,
    val nextRunMs: Long,
    val lastRunMs: Long = 0L,
    val risky: Boolean = true,
)

/**
 * Hermes-style recurring scheduled tasks (cron) running on-device via AlarmManager.
 * Each task dispatches its command through [RaijinService], so every safety and
 * off-device egress consent gate still applies.
 */
object ScheduledTaskStore {
    private const val FILE_NAME = "raijin_scheduled_tasks.json"
    private const val TAG = "ScheduledTaskStore"
    private val lock = Any()

    fun list(context: Context): List<ScheduledTask> = synchronized(lock) {
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()
        runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                ScheduledTask(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    name = o.optString("name", "Task"),
                    command = o.optString("command", ""),
                    intervalMinutes = o.optLong("intervalMinutes", 1440L).coerceAtLeast(15L),
                    enabled = o.optBoolean("enabled", true),
                    nextRunMs = o.optLong("nextRunMs", 0L),
                    lastRunMs = o.optLong("lastRunMs", 0L),
                    risky = o.optBoolean("risky", true),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context, tasks: List<ScheduledTask>) {
        val arr = JSONArray()
        tasks.forEach { t ->
            arr.put(JSONObject().apply {
                put("id", t.id); put("name", t.name); put("command", t.command)
                put("intervalMinutes", t.intervalMinutes); put("enabled", t.enabled)
                put("nextRunMs", t.nextRunMs); put("lastRunMs", t.lastRunMs); put("risky", t.risky)
            })
        }
        File(context.applicationContext.filesDir, FILE_NAME).writeText(arr.toString(2))
    }

    /**
     * Read-only commands may run unattended. Anything else is "risky" and is saved DISABLED until
     * the owner enables it (explicit confirm in the UI), and even then only asks before each run.
     */
    fun isReadOnly(command: String): Boolean {
        val c = command.trim().lowercase()
        val deny = Regex("""\b(send|call|dial|message|msg|sms|whatsapp|text|mail|email|delete|remove|clean|clear|wipe|erase|move|rename|write|post|share|upload|ask|search|google|web|buy|pay|book|order|install|uninstall|open|play|set|add|create|turn|toggle|enable|disable)\b""")
        if (deny.containsMatchIn(c)) return false
        val allow = Regex("""^(list|show|read|what|what's|whats|how many|tell me|check|status|summari[sz]e)\b""")
        return allow.containsMatchIn(c)
    }

    fun add(context: Context, name: String, command: String, intervalMinutes: Long): ScheduledTask = synchronized(lock) {
        val mins = intervalMinutes.coerceAtLeast(15L)
        val readOnly = isReadOnly(command)
        val task = ScheduledTask(
            name = name.ifBlank { command.take(28) },
            command = command.trim(),
            intervalMinutes = mins,
            enabled = readOnly,
            nextRunMs = System.currentTimeMillis() + mins * 60_000L,
            risky = !readOnly,
        )
        save(context, list(context) + task)
        if (task.enabled) schedule(context, task)
        task
    }

    fun toggle(context: Context, id: String, enabled: Boolean) = synchronized(lock) {
        val updated = list(context).map { t ->
            if (t.id != id) t else {
                val next = if (enabled) System.currentTimeMillis() + t.intervalMinutes * 60_000L else t.nextRunMs
                val nt = t.copy(enabled = enabled, nextRunMs = next)
                if (enabled) schedule(context, nt) else cancel(context, nt.id)
                nt
            }
        }
        save(context, updated)
    }

    fun delete(context: Context, id: String) = synchronized(lock) {
        cancel(context, id)
        save(context, list(context).filterNot { it.id == id })
    }

    fun markRanAndReschedule(context: Context, id: String): ScheduledTask? = synchronized(lock) {
        val now = System.currentTimeMillis()
        var ran: ScheduledTask? = null
        val updated = list(context).map { t ->
            if (t.id != id) t else {
                val nt = t.copy(lastRunMs = now, nextRunMs = now + t.intervalMinutes * 60_000L)
                ran = nt
                if (nt.enabled) schedule(context, nt)
                nt
            }
        }
        save(context, updated)
        ran
    }

    private fun schedule(context: Context, task: ScheduledTask) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, ScheduledTaskReceiver::class.java).apply {
            action = ScheduledTaskReceiver.ACTION_RUN_TASK
            putExtra(ScheduledTaskReceiver.EXTRA_TASK_ID, task.id)
        }
        val pi = PendingIntent.getBroadcast(
            context, task.id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        ReminderBroadcastReceiver.scheduleAlarmCompat(am, task.nextRunMs, pi)
    }

    private fun cancel(context: Context, id: String) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, ScheduledTaskReceiver::class.java).apply {
            action = ScheduledTaskReceiver.ACTION_RUN_TASK
        }
        val pi = PendingIntent.getBroadcast(
            context, id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        am.cancel(pi)
        pi.cancel()
    }
}

class ScheduledTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        when (intent.action) {
            ACTION_RUN_TASK -> {
                val task = ScheduledTaskStore.markRanAndReschedule(context, id) ?: return
                if (!task.enabled || task.command.isBlank()) return
                if (task.risky) {
                    askBeforeRunning(context, task)
                } else {
                    Log.i("ScheduledTaskReceiver", "Running read-only scheduled task '${task.name}'")
                    RaijinService.dispatchUtterance(task.command)
                }
            }
            ACTION_CONFIRM_RUN -> {
                val task = ScheduledTaskStore.list(context).firstOrNull { it.id == id } ?: return
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.cancel(("cron" + id).hashCode())
                RaijinService.dispatchUtterance(task.command)
            }
        }
    }

    private fun askBeforeRunning(context: Context, task: ScheduledTask) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Scheduled task approvals", NotificationManager.IMPORTANCE_HIGH))
        }
        val confirm = Intent(context, ScheduledTaskReceiver::class.java).apply {
            action = ACTION_CONFIRM_RUN
            putExtra(EXTRA_TASK_ID, task.id)
        }
        val pi = PendingIntent.getBroadcast(
            context, ("confirm" + task.id).hashCode(), confirm,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Run scheduled task?")
            .setContentText("${task.name}: ${task.command}")
            .setStyle(NotificationCompat.BigTextStyle().bigText(task.command))
            .addAction(0, "Run now", pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(("cron" + task.id).hashCode(), notif) }
    }

    companion object {
        const val ACTION_RUN_TASK = "com.raijin.app.cron.ACTION_RUN_TASK"
        const val ACTION_CONFIRM_RUN = "com.raijin.app.cron.ACTION_CONFIRM_RUN"
        const val EXTRA_TASK_ID = "task_id"
        private const val CHANNEL_ID = "raijin_cron_approvals"
    }
}
