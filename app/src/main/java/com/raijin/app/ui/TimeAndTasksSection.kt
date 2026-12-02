package com.raijin.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raijin.app.RaijinService
import com.raijin.app.cron.ScheduledTask
import com.raijin.app.cron.ScheduledTaskStore
import com.raijin.app.time.BuiltInTimeEngine
import com.raijin.app.ui.theme.*
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Built-in Calendar, Alarms, Stopwatch, Timers/Countdowns, and Hermes Scheduled Tasks (Cron).
 * Styled cleanly to match the Permissions tab surface, border, and monospace typography.
 */
@Composable
fun TimeAndTasksSection() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { BuiltInTimeEngine.ensureLoaded(context) }
    val suite by BuiltInTimeEngine.state.collectAsState()
    var cronTasks by remember { mutableStateOf(ScheduledTaskStore.list(context)) }
    var newEventTitle by remember { mutableStateOf("") }
    var newAlarmTime by remember { mutableStateOf("07:00") }
    var newTaskCmd by remember { mutableStateOf("") }
    var newTaskMins by remember { mutableStateOf("60") }
    var confirmEnable by remember { mutableStateOf<ScheduledTask?>(null) }
    confirmEnable?.let { t ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmEnable = null },
            title = { Text("Enable this task?") },
            text = { Text("\"${t.command}\" may send, call or change things. It will ask you before every run.") },
            confirmButton = {
                TextButton(onClick = {
                    ScheduledTaskStore.toggle(context, t.id, true)
                    cronTasks = ScheduledTaskStore.list(context)
                    confirmEnable = null
                }) { Text("Enable") }
            },
            dismissButton = { TextButton(onClick = { confirmEnable = null }) { Text("Cancel") } },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
        // 1. STOPWATCH
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = RaijinSurface,
            border = BorderStroke(1.dp, RaijinBorderDim),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("STOPWATCH", fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = RaijinBlueLight)
                Text(
                    text = BuiltInTimeEngine.formatMillis(suite.stopwatch.elapsedMs(suite.tickEpochMs)),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = RaijinWhite,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            if (suite.stopwatch.running) BuiltInTimeEngine.pauseStopwatch()
                            else BuiltInTimeEngine.startStopwatch()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = RaijinBlue, contentColor = RaijinBlack),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (suite.stopwatch.running) "PAUSE" else "START", fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { BuiltInTimeEngine.lapStopwatch() },
                        enabled = suite.stopwatch.running,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("LAP", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = RaijinWhite)
                    }
                    OutlinedButton(
                        onClick = { BuiltInTimeEngine.resetStopwatch() },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("RESET", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = RaijinTextDim)
                    }
                }
                if (suite.stopwatch.lapsMs.isNotEmpty()) {
                    suite.stopwatch.lapsMs.takeLast(4).forEachIndexed { idx, lap ->
                        Text(
                            text = "Lap ${idx + 1}: ${BuiltInTimeEngine.formatMillis(lap)}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = RaijinText,
                        )
                    }
                }
            }
        }

        // 2. TIMERS & COUNTDOWNS
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = RaijinSurface,
            border = BorderStroke(1.dp, RaijinBorderDim),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("TIMERS & COUNTDOWNS", fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = RaijinBlueLight)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(60 to "1m", 300 to "5m", 600 to "10m", 1500 to "25m").forEach { (sec, label) ->
                        OutlinedButton(
                            onClick = { BuiltInTimeEngine.startTimer(context, sec, "$label Timer") },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 4.dp),
                        ) {
                            Text("+$label", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = RaijinBlueLight)
                        }
                    }
                }
                if (suite.timers.isEmpty()) {
                    Text("No active timers. Tap a preset or say 'set a timer for 5 minutes'.", fontSize = 11.sp, color = RaijinTextDim)
                } else {
                    suite.timers.forEach { t ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(t.label, color = RaijinWhite, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                Text(
                                    BuiltInTimeEngine.formatMillis(t.remainingMs(suite.tickEpochMs)),
                                    color = RaijinGold,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            TextButton(onClick = { BuiltInTimeEngine.cancelTimer(context, t.id) }) {
                                Text("CANCEL", color = RaijinRed, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // 3. BUILT-IN ALARMS
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = RaijinSurface,
            border = BorderStroke(1.dp, RaijinBorderDim),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("BUILT-IN ALARMS", fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = RaijinBlueLight)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newAlarmTime,
                        onValueChange = { newAlarmTime = it },
                        label = { Text("HH:MM (24h)", fontSize = 10.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val parts = newAlarmTime.trim().split(":")
                            val h = parts.getOrNull(0)?.toIntOrNull()
                            val m = parts.getOrNull(1)?.toIntOrNull()
                            if (h != null && m != null && h in 0..23 && m in 0..59) {
                                BuiltInTimeEngine.addAlarm(context, h, m)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = RaijinBlue, contentColor = RaijinBlack),
                    ) {
                        Text("ADD", fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (suite.alarms.isEmpty()) {
                    Text("No Raijin alarms set. Say 'set an alarm for 6:30 AM'.", fontSize = 11.sp, color = RaijinTextDim)
                } else {
                    suite.alarms.forEach { alarm ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "%02d:%02d · %s".format(alarm.hour, alarm.minute, alarm.label),
                                color = if (alarm.enabled) RaijinWhite else RaijinTextDim,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { BuiltInTimeEngine.toggleAlarm(context, alarm.id, !alarm.enabled) }) {
                                Text(if (alarm.enabled) "ON" else "OFF", color = if (alarm.enabled) RaijinGreen else RaijinGold, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                            }
                            TextButton(onClick = { BuiltInTimeEngine.deleteAlarm(context, alarm.id) }) {
                                Text("DEL", color = RaijinRed, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // 4. BUILT-IN CALENDAR
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = RaijinSurface,
            border = BorderStroke(1.dp, RaijinBorderDim),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("BUILT-IN CALENDAR", fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = RaijinBlueLight)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newEventTitle,
                        onValueChange = { newEventTitle = it },
                        label = { Text("Event title (defaults +1h)", fontSize = 10.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            if (newEventTitle.isNotBlank()) {
                                val nextHr = LocalDateTime.now().plusHours(1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                                BuiltInTimeEngine.addEvent(context, newEventTitle.trim(), nextHr)
                                newEventTitle = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = RaijinBlue, contentColor = RaijinBlack),
                    ) {
                        Text("ADD", fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (suite.events.isEmpty()) {
                    Text("No calendar events. Say 'add calendar event doctor tomorrow at 5 pm'.", fontSize = 11.sp, color = RaijinTextDim)
                } else {
                    suite.events.take(8).forEach { ev ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(ev.title, color = RaijinWhite, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                Text(BuiltInTimeEngine.formatEventTime(ev.startEpochMs), color = RaijinTextDim, fontSize = 10.sp)
                            }
                            TextButton(onClick = { BuiltInTimeEngine.deleteEvent(context, ev.id) }) {
                                Text("DEL", color = RaijinRed, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // 5. HERMES SCHEDULED TASKS (CRON)
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = RaijinSurface,
            border = BorderStroke(1.dp, RaijinBorderDim),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("SCHEDULED TASKS (CRON)", fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = RaijinBlueLight)
                OutlinedTextField(
                    value = newTaskCmd,
                    onValueChange = { newTaskCmd = it },
                    label = { Text("Command (e.g. 'list my reminders')", fontSize = 10.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newTaskMins,
                        onValueChange = { newTaskMins = it },
                        label = { Text("Every N min (min 15)", fontSize = 10.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            if (newTaskCmd.isNotBlank()) {
                                val mins = newTaskMins.trim().toLongOrNull() ?: 60L
                                ScheduledTaskStore.add(context, newTaskCmd.trim().take(28), newTaskCmd.trim(), mins)
                                cronTasks = ScheduledTaskStore.list(context)
                                newTaskCmd = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = RaijinBlue, contentColor = RaijinBlack),
                    ) {
                        Text("SCHEDULE", fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (cronTasks.isEmpty()) {
                    Text("No scheduled tasks yet. Say 'schedule task every 60 minutes list my reminders'.", fontSize = 11.sp, color = RaijinTextDim)
                } else {
                    cronTasks.forEach { task: ScheduledTask ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(task.name, color = if (task.enabled) RaijinWhite else RaijinTextDim, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                Text("Every ${task.intervalMinutes}m · ${task.command}", color = RaijinTextDim, fontSize = 10.sp)
                            }
                            if (!task.enabled) {
                                TextButton(onClick = { confirmEnable = task }) {
                                    Text("ENABLE", color = RaijinBlueLight, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                                }
                            }
                            TextButton(onClick = { RaijinService.dispatchUtterance(task.command) }) {
                                Text("RUN", color = RaijinBlueLight, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                            }
                            TextButton(onClick = {
                                ScheduledTaskStore.delete(context, task.id)
                                cronTasks = ScheduledTaskStore.list(context)
                            }) {
                                Text("DEL", color = RaijinRed, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
