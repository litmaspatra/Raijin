package com.raijin.app.time

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.raijin.app.reminder.ReminderBroadcastReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

data class BuiltInAlarm(
    val id: String = UUID.randomUUID().toString(),
    val hour: Int,
    val minute: Int,
    val label: String = "Raijin Alarm",
    val enabled: Boolean = true,
    val triggerAtMs: Long,
)

data class BuiltInTimer(
    val id: String = UUID.randomUUID().toString(),
    val label: String = "Timer",
    val totalMs: Long,
    val endsAtMs: Long,
    val pausedRemainingMs: Long? = null,
) {
    fun remainingMs(nowMs: Long = System.currentTimeMillis()): Long =
        pausedRemainingMs ?: (endsAtMs - nowMs).coerceAtLeast(0L)
}

data class BuiltInCalendarEvent(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val startEpochMs: Long,
    val notes: String = "",
)

data class StopwatchState(
    val running: Boolean = false,
    val startedAtMs: Long = 0L,
    val accumulatedMs: Long = 0L,
    val lapsMs: List<Long> = emptyList(),
) {
    fun elapsedMs(nowMs: Long = System.currentTimeMillis()): Long =
        if (running) accumulatedMs + (nowMs - startedAtMs).coerceAtLeast(0L) else accumulatedMs
}

data class TimeSuiteSnapshot(
    val alarms: List<BuiltInAlarm> = emptyList(),
    val timers: List<BuiltInTimer> = emptyList(),
    val events: List<BuiltInCalendarEvent> = emptyList(),
    val stopwatch: StopwatchState = StopwatchState(),
    val tickEpochMs: Long = System.currentTimeMillis(),
)

/**
 * Self-contained Calendar, Alarm, Stopwatch, Timer & Countdown engine inside Raijin.
 * Zero dependency on external Clock or Calendar apps.
 */
object BuiltInTimeEngine {
    private const val TAG = "BuiltInTimeEngine"
    private const val FILE_NAME = "raijin_time_suite.json"

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tickerJob: Job? = null

    private val _state = MutableStateFlow(TimeSuiteSnapshot())
    val state: StateFlow<TimeSuiteSnapshot> = _state.asStateFlow()

    @Volatile private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val file = File(context.applicationContext.filesDir, FILE_NAME)
            if (file.exists()) {
                runCatching {
                    val root = JSONObject(file.readText())
                    val alarms = mutableListOf<BuiltInAlarm>()
                    root.optJSONArray("alarms")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            alarms += BuiltInAlarm(
                                id = o.optString("id", UUID.randomUUID().toString()),
                                hour = o.optInt("hour", 7),
                                minute = o.optInt("minute", 0),
                                label = o.optString("label", "Raijin Alarm"),
                                enabled = o.optBoolean("enabled", true),
                                triggerAtMs = o.optLong("triggerAtMs", 0L),
                            )
                        }
                    }
                    val events = mutableListOf<BuiltInCalendarEvent>()
                    root.optJSONArray("events")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            events += BuiltInCalendarEvent(
                                id = o.optString("id", UUID.randomUUID().toString()),
                                title = o.optString("title", "Event"),
                                startEpochMs = o.optLong("startEpochMs", 0L),
                                notes = o.optString("notes", ""),
                            )
                        }
                    }
                    val timers = mutableListOf<BuiltInTimer>()
                    val now = System.currentTimeMillis()
                    root.optJSONArray("timers")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val endsAt = o.optLong("endsAtMs", 0L)
                            val paused = if (o.has("pausedRemainingMs")) o.optLong("pausedRemainingMs") else null
                            if (paused != null || endsAt > now) {
                                timers += BuiltInTimer(
                                    id = o.optString("id", UUID.randomUUID().toString()),
                                    label = o.optString("label", "Timer"),
                                    totalMs = o.optLong("totalMs", 60_000L),
                                    endsAtMs = endsAt,
                                    pausedRemainingMs = paused,
                                )
                            }
                        }
                    }
                    _state.value = _state.value.copy(
                        alarms = alarms.sortedWith(compareBy({ it.hour }, { it.minute })),
                        events = events.sortedBy { it.startEpochMs },
                        timers = timers,
                    )
                }.onFailure { Log.w(TAG, "Failed loading time suite: ${it.message}") }
            }
            loaded = true
            ensureTickerIfNeeded()
        }
    }

    private fun persist(context: Context) {
        val snap = _state.value
        runCatching {
            val root = JSONObject()
            root.put("alarms", JSONArray().apply {
                snap.alarms.forEach { a ->
                    put(JSONObject().apply {
                        put("id", a.id); put("hour", a.hour); put("minute", a.minute)
                        put("label", a.label); put("enabled", a.enabled); put("triggerAtMs", a.triggerAtMs)
                    })
                }
            })
            root.put("events", JSONArray().apply {
                snap.events.forEach { e ->
                    put(JSONObject().apply {
                        put("id", e.id); put("title", e.title)
                        put("startEpochMs", e.startEpochMs); put("notes", e.notes)
                    })
                }
            })
            root.put("timers", JSONArray().apply {
                snap.timers.forEach { t ->
                    put(JSONObject().apply {
                        put("id", t.id); put("label", t.label)
                        put("totalMs", t.totalMs); put("endsAtMs", t.endsAtMs)
                        if (t.pausedRemainingMs != null) put("pausedRemainingMs", t.pausedRemainingMs)
                    })
                }
            })
            File(context.applicationContext.filesDir, FILE_NAME).writeText(root.toString(2))
        }.onFailure { Log.w(TAG, "Persist failed: ${it.message}") }
    }

    private fun ensureTickerIfNeeded() {
        val s = _state.value
        val needsTick = s.stopwatch.running || s.timers.any { it.pausedRemainingMs == null }
        if (needsTick && tickerJob?.isActive != true) {
            tickerJob = scope.launch {
                while (true) {
                    delay(200L)
                    val cur = _state.value
                    val active = cur.stopwatch.running || cur.timers.any { it.pausedRemainingMs == null }
                    _state.value = cur.copy(tickEpochMs = System.currentTimeMillis())
                    if (!active) break
                }
            }
        }
    }

    // ── Alarms ───────────────────────────────────────────────────────────────

    fun addAlarm(context: Context, hour: Int, minute: Int, label: String = "Raijin Alarm"): BuiltInAlarm {
        ensureLoaded(context)
        val triggerMs = nextOccurrenceMs(hour, minute)
        val alarm = BuiltInAlarm(hour = hour, minute = minute, label = label, enabled = true, triggerAtMs = triggerMs)
        synchronized(lock) {
            _state.value = _state.value.copy(
                alarms = (_state.value.alarms + alarm).sortedWith(compareBy({ it.hour }, { it.minute })),
            )
            persist(context)
        }
        scheduleBroadcast(context, alarm.id, BuiltInTimeReceiver.KIND_ALARM, alarm.label, triggerMs)
        return alarm
    }

    fun toggleAlarm(context: Context, id: String, enabled: Boolean) {
        ensureLoaded(context)
        synchronized(lock) {
            val updated = _state.value.alarms.map { a ->
                if (a.id != id) a else {
                    val triggerMs = if (enabled) nextOccurrenceMs(a.hour, a.minute) else a.triggerAtMs
                    if (enabled) scheduleBroadcast(context, a.id, BuiltInTimeReceiver.KIND_ALARM, a.label, triggerMs)
                    else cancelBroadcast(context, a.id)
                    a.copy(enabled = enabled, triggerAtMs = triggerMs)
                }
            }
            _state.value = _state.value.copy(alarms = updated)
            persist(context)
        }
    }

    fun dismissAlarmsAt(context: Context, hour: Int, minute: Int): Int {
        ensureLoaded(context)
        var removed = 0
        synchronized(lock) {
            val keep = mutableListOf<BuiltInAlarm>()
            for (a in _state.value.alarms) {
                if (a.hour == hour && a.minute == minute && a.enabled) {
                    cancelBroadcast(context, a.id)
                    removed++
                } else {
                    keep += a
                }
            }
            _state.value = _state.value.copy(alarms = keep)
            persist(context)
        }
        return removed
    }

    fun deleteAlarm(context: Context, id: String) {
        ensureLoaded(context)
        cancelBroadcast(context, id)
        synchronized(lock) {
            _state.value = _state.value.copy(alarms = _state.value.alarms.filterNot { it.id == id })
            persist(context)
        }
    }

    // ── Timers / Countdowns ──────────────────────────────────────────────────

    fun startTimer(context: Context, lengthSeconds: Int, label: String = "Countdown"): BuiltInTimer {
        ensureLoaded(context)
        val totalMs = lengthSeconds.coerceAtLeast(1) * 1000L
        val endsAtMs = System.currentTimeMillis() + totalMs
        val timer = BuiltInTimer(label = label, totalMs = totalMs, endsAtMs = endsAtMs)
        synchronized(lock) {
            _state.value = _state.value.copy(timers = _state.value.timers + timer)
            persist(context)
        }
        scheduleBroadcast(context, timer.id, BuiltInTimeReceiver.KIND_TIMER, timer.label, endsAtMs)
        ensureTickerIfNeeded()
        return timer
    }

    fun cancelTimer(context: Context, id: String) {
        ensureLoaded(context)
        cancelBroadcast(context, id)
        synchronized(lock) {
            _state.value = _state.value.copy(timers = _state.value.timers.filterNot { it.id == id })
            persist(context)
        }
    }

    fun onFired(context: Context, id: String, kind: String) {
        ensureLoaded(context)
        synchronized(lock) {
            when (kind) {
                BuiltInTimeReceiver.KIND_TIMER ->
                    _state.value = _state.value.copy(timers = _state.value.timers.filterNot { it.id == id })
                BuiltInTimeReceiver.KIND_ALARM ->
                    _state.value = _state.value.copy(
                        alarms = _state.value.alarms.map { if (it.id == id) it.copy(enabled = false) else it },
                    )
            }
            persist(context)
        }
    }

    // ── Stopwatch ────────────────────────────────────────────────────────────

    fun startStopwatch(): StopwatchState {
        val cur = _state.value.stopwatch
        if (cur.running) return cur
        val next = cur.copy(running = true, startedAtMs = System.currentTimeMillis())
        _state.value = _state.value.copy(stopwatch = next)
        ensureTickerIfNeeded()
        return next
    }

    fun pauseStopwatch(): StopwatchState {
        val cur = _state.value.stopwatch
        if (!cur.running) return cur
        val elapsed = cur.elapsedMs()
        val next = cur.copy(running = false, accumulatedMs = elapsed, startedAtMs = 0L)
        _state.value = _state.value.copy(stopwatch = next)
        return next
    }

    fun lapStopwatch(): Long {
        val cur = _state.value.stopwatch
        val elapsed = cur.elapsedMs()
        _state.value = _state.value.copy(stopwatch = cur.copy(lapsMs = cur.lapsMs + elapsed))
        return elapsed
    }

    fun resetStopwatch() {
        _state.value = _state.value.copy(stopwatch = StopwatchState())
    }

    // ── Built-in Calendar Events ─────────────────────────────────────────────

    fun addEvent(context: Context, title: String, startEpochMs: Long, notes: String = ""): BuiltInCalendarEvent {
        ensureLoaded(context)
        val event = BuiltInCalendarEvent(title = title, startEpochMs = startEpochMs, notes = notes)
        synchronized(lock) {
            _state.value = _state.value.copy(
                events = (_state.value.events + event).sortedBy { it.startEpochMs },
            )
            persist(context)
        }
        if (startEpochMs > System.currentTimeMillis()) {
            scheduleBroadcast(context, event.id, BuiltInTimeReceiver.KIND_EVENT, event.title, startEpochMs)
        }
        return event
    }

    fun deleteEvent(context: Context, id: String) {
        ensureLoaded(context)
        cancelBroadcast(context, id)
        synchronized(lock) {
            _state.value = _state.value.copy(events = _state.value.events.filterNot { it.id == id })
            persist(context)
        }
    }

    fun upcomingEvents(context: Context, limit: Int = 10): List<BuiltInCalendarEvent> {
        ensureLoaded(context)
        val cutoff = System.currentTimeMillis() - 60_000L
        return _state.value.events.filter { it.startEpochMs >= cutoff }.take(limit)
    }

    // ── Formatting & AlarmManager Helpers ────────────────────────────────────

    fun formatMillis(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    fun formatEventTime(epochMs: Long): String {
        val zdt = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        return zdt.format(DateTimeFormatter.ofPattern("EEE, d MMM · h:mm a"))
    }

    private fun nextOccurrenceMs(hour: Int, minute: Int): Long {
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        var target = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        if (!target.isAfter(now)) target = target.plusDays(1)
        return target.atZone(zone).toInstant().toEpochMilli()
    }

    private fun scheduleBroadcast(context: Context, id: String, kind: String, label: String, triggerMs: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, BuiltInTimeReceiver::class.java).apply {
            action = BuiltInTimeReceiver.ACTION_TIME_ALERT
            putExtra(BuiltInTimeReceiver.EXTRA_ID, id)
            putExtra(BuiltInTimeReceiver.EXTRA_KIND, kind)
            putExtra(BuiltInTimeReceiver.EXTRA_LABEL, label)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        ReminderBroadcastReceiver.scheduleAlarmCompat(am, triggerMs, pi)
    }

    private fun cancelBroadcast(context: Context, id: String) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, BuiltInTimeReceiver::class.java).apply {
            action = BuiltInTimeReceiver.ACTION_TIME_ALERT
        }
        val pi = PendingIntent.getBroadcast(
            context,
            id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        am.cancel(pi)
        pi.cancel()
    }
}
