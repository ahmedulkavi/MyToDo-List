package com.kavi.mytodolist

import android.app.DatePickerDialog
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

private val paper = Color(0xFFF7F6F0)
private val forest = Color(0xFF21463B)
private val muted = Color(0xFF52675D)
private val lime = Color(0xFFE0F395)
private val line = Color(0xFFDEE3D8)
private val sections = listOf(
    "Today" to "Nothing due today",
    "This week" to "Nothing else this week",
    "Later" to "Nothing scheduled later",
    "Unscheduled" to "No unscheduled tasks"
)
private const val UNSCHEDULED = 3
private const val NEW_TASK = "new"
private const val NEW_UNSCHEDULED_TASK = "new-unscheduled"
private fun format(at: Long, pattern: String) = SimpleDateFormat(pattern, Locale.getDefault()).format(Date(at))

internal fun alarmConfirmation(remaining: Long, time: String, date: String): String {
    if (remaining > 24 * 60 * 60_000L) return "Alarm set for $date at $time"
    if (remaining < 60_000L) return "Alarm set for $time (in less than a minute)"
    // Round up so an alarm set for the next hour at the same minute reads as one hour.
    val totalMinutes = (remaining + 59_999L) / 60_000L
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    val duration = buildList {
        if (hours > 0) add(if (hours == 1L) "1 hour" else "$hours hours")
        if (minutes > 0) add(if (minutes == 1L) "1 minute" else "$minutes minutes")
    }.joinToString(" ")
    return "Alarm set for $time (in $duration)"
}

/* The system Clock already shows the alarm confirmation.
private fun Context.showAlarmConfirmation(occurrence: Long?) {
    if (occurrence == null) return
    val time = DateFormat.getTimeFormat(this).format(Date(occurrence))
    val message = alarmConfirmation(occurrence - System.currentTimeMillis(), time, format(occurrence, "EEE, MMM d, yyyy"))
    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
*/

fun section(due: Long?, now: Long): Int {
    if (due == null) return UNSCHEDULED
    val tomorrow = calendar(now).apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        add(Calendar.DATE, 1)
    }
    if (due < tomorrow.timeInMillis) return 0
    while (tomorrow.get(Calendar.DAY_OF_WEEK) != tomorrow.firstDayOfWeek) tomorrow.add(Calendar.DATE, 1)
    return if (due < tomorrow.timeInMillis) 1 else 2
}

class MainActivity : ComponentActivity() {
    private var revision by mutableIntStateOf(0)
    override fun onResume() { super.onResume(); revision++ }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = forest, surface = paper, onSurface = forest)) {
                Agenda(revision)
            }
        }
    }
}

@Composable
private fun Agenda(revision: Int) {
    val ctx = LocalContext.current
    val store = remember { Tasks(ctx) }
    val alarms = remember { TaskAlarms(ctx) }
    var tasks by remember { mutableStateOf(store.all()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var editorId by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val scheduled = remember { ScheduledAlarms(ctx) }
    var canNotify by remember { mutableStateOf(scheduled.canNotify()) }
    var exact by remember { mutableStateOf(scheduled.canScheduleExactly()) }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canNotify = scheduled.canNotify()
    }
    fun openSettings(intent: Intent) {
        runCatching { ctx.startActivity(intent) }.onFailure {
            scope.launch { snackbar.showSnackbar("Could not open system settings.") }
        }
    }
    LaunchedEffect(revision) {
        canNotify = scheduled.canNotify()
        exact = scheduled.canScheduleExactly()
        tasks = store.all()
        // Restore pending dates on first launch after a force stop or data restore.
        if (revision == 1) {
            val currentTime = System.currentTimeMillis()
            runCatching {
                scheduled.restore(tasks, currentTime)
            }.onFailure { scope.launch { snackbar.showSnackbar("Could not restore task alarms.") } }
        }
        while (true) {
            now = System.currentTimeMillis()
            delay(60000L - now % 60000L)
        }
    }
    Scaffold(containerColor = paper, snackbarHost = { SnackbarHost(snackbar) }, floatingActionButton = {
        FloatingActionButton(onClick = { editorId = NEW_TASK }, containerColor = forest, contentColor = lime,
            shape = CircleShape, modifier = Modifier.size(62.dp).semantics { contentDescription = "Add task" }) {
            Canvas(Modifier.size(24.dp)) {
                drawLine(lime, Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx())
                drawLine(lime, Offset(center.x, 0f), Offset(center.x, size.height), 2.dp.toPx())
            }
        }
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(start = 22.dp,
            end = 22.dp, top = 18.dp, bottom = 94.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(29.dp).background(forest, CircleShape), contentAlignment = Alignment.Center) {
                        Text("✓", color = lime, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(9.dp))
                    Text("Daylist", fontWeight = FontWeight.Bold, fontSize = 19.sp, color = forest)
                }
                Spacer(Modifier.height(18.dp))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(forest)) {
                    Canvas(Modifier.matchParentSize()) {
                        val radius = size.height * .56f
                        val origin = Offset(size.width - radius * .25f, size.height * .88f)
                        for (i in 1..7) {
                            val r = radius * i / 5f
                            drawArc(lime.copy(alpha = .20f), 180f, 180f, false,
                                Offset(origin.x - r, origin.y - r), Size(2*r, 2*r), style = Stroke(1.dp.toPx()))
                        }
                        drawLine(lime.copy(alpha = .20f), Offset(size.width * .64f, origin.y),
                            Offset(size.width, origin.y), 1.dp.toPx())
                    }
                    Column(Modifier.padding(22.dp)) {
                        Text(format(now, "EEEE, MMMM d").uppercase(Locale.getDefault()), color = lime,
                            fontSize = 11.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold)
                        Text("My agenda", fontFamily = FontFamily.Serif, fontSize = 38.sp, color = Color.White)
                        Spacer(Modifier.height(13.dp))
                        Text("${tasks.size} open " + if (tasks.size == 1) "task" else "tasks", color = Color.White)
                    }
                }
            }
            if (tasks.any { it.nextAlarmAt(now) != null }) {
                if (!canNotify) item {
                    Text("Allow notifications so Daylist can sound task alarms.", color = muted)
                    OutlinedButton(onClick = {
                        val settings = if (Build.VERSION.SDK_INT >= 26) {
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                        } else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", ctx.packageName, null))
                        openSettings(settings)
                    }) { Text("Enable alarm notifications") }
                }
                if (!exact && Build.VERSION.SDK_INT >= 31) item {
                    Text("Task alarms may be late without Alarms & reminders access.", color = muted)
                    OutlinedButton(onClick = {
                        openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.fromParts("package", ctx.packageName, null)))
                    }) { Text("Allow exact alarms") }
                }
            }
            sections.forEachIndexed { index, (name, emptyMessage) ->
                val group = tasks.filter { section(it.due, now) == index }
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(name, color = forest, fontSize = 22.sp, fontFamily = FontFamily.Serif)
                        Spacer(Modifier.width(8.dp))
                        Text(group.size.toString(), Modifier.background(line, CircleShape).padding(horizontal = 8.dp),
                            color = muted, fontSize = 12.sp)
                        if (index == UNSCHEDULED) {
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = { editorId = NEW_UNSCHEDULED_TASK }) {
                                Text("+ Add task")
                            }
                        }
                    }
                    if (group.isEmpty()) {
                        Text(emptyMessage,
                            Modifier.fillMaxWidth().border(1.dp, line, RoundedCornerShape(14.dp)).padding(16.dp),
                            color = muted, fontSize = 14.sp)
                    }
                }
                items(group, key = { it.id }) { task ->
                    TaskCard(task, now, edit = { editorId = task.id },
                        complete = {
                            runCatching { alarms.complete(task) }.onSuccess {
                                tasks = store.all()
                                // ctx.showAlarmConfirmation(it)
                            }
                                .onFailure { scope.launch { snackbar.showSnackbar("Could not complete the task. Please try again.") } }
                        },
                        toggle = { id, done ->
                            val current = tasks.first { it.id == task.id }
                            if (store.save(current.setSubtaskDone(id, done))) tasks = store.all()
                            else scope.launch { snackbar.showSnackbar("Could not update the subtask.") }
                        }
                    )
                }
            }
        }
    }
    editorId?.let { id ->
        val task = tasks.find { it.id == id }
        if (id == NEW_TASK || id == NEW_UNSCHEDULED_TASK || task != null) {
            TaskEditor(task, alarms, newUnscheduled = id == NEW_UNSCHEDULED_TASK,
                close = { editorId = null }) { scheduledAt ->
                tasks = store.all()
                editorId = null
                if (Build.VERSION.SDK_INT >= 33 && !canNotify && scheduledAt != null &&
                    tasks.any { it.due == scheduledAt && it.nextAlarmAt(now) != null }) {
                    notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }
}

@Composable
private fun TaskCard(
    task: Task, now: Long, edit: () -> Unit, complete: () -> Unit, toggle: (String, Boolean) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 5.dp).clip(RoundedCornerShape(14.dp)).background(Color.White)) {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Edit task", onClick = edit)
            .padding(start = 4.dp, end = 14.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(false, onCheckedChange = { complete() },
                modifier = Modifier.semantics { contentDescription = "Complete ${task.title}" })
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(task.title, color = forest, fontWeight = FontWeight.Medium)
                task.due?.let { due ->
                    val overdue = due <= now
                    val timeFormat = DateFormat.getTimeFormat(LocalContext.current)
                    Text((if (overdue) "Overdue · " else "") + format(due, "MMM d") + " · " +
                        timeFormat.format(Date(due)),
                        color = if (overdue) Color(0xFF98432F) else muted, fontSize = 13.sp)
                    task.recurrence?.let { recurrence ->
                        val repeat = recurrence.interval.label
                        val next = if (overdue) recurrence.nextAfter(now) else null
                        Text(if (next == null) repeat else
                            "$repeat · Next due ${format(next, "MMM d")} · ${timeFormat.format(Date(next))}",
                            color = muted, fontSize = 13.sp)
                    }
                }
            }
            Icon(painterResource(R.drawable.ic_edit), contentDescription = null,
                modifier = Modifier.padding(start = 10.dp).size(20.dp), tint = muted)
        }
        if (task.subtasks.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(start = 52.dp, end = 14.dp), color = line)
        }
        task.subtasks.forEach { item ->
            Row(Modifier.fillMaxWidth().padding(start = 40.dp)
                .toggleable(item.done, role = Role.Checkbox, onValueChange = { toggle(item.id, it) })
                .heightIn(min = 48.dp).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(item.done, onCheckedChange = null, modifier = Modifier.padding(horizontal = 10.dp))
                Text(item.title, fontSize = 14.sp, color = if (item.done) muted else forest,
                    textDecoration = if (item.done) TextDecoration.LineThrough else null)
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun TaskEditor(
    task: Task?, alarms: TaskAlarms, newUnscheduled: Boolean,
    close: () -> Unit, saved: (Long?) -> Unit
) {
    val ctx = LocalContext.current
    var title by rememberSaveable { mutableStateOf(task?.title.orEmpty()) }
    var subtasks by rememberSaveable { mutableStateOf(task?.subtasks.orEmpty()) }
    var unscheduled by rememberSaveable { mutableStateOf(if (task == null) newUnscheduled else task.due == null) }
    var repeat by rememberSaveable { mutableStateOf(task?.recurrence?.interval) }
    var repeatMenu by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var due by rememberSaveable { mutableLongStateOf(task?.due ?: calendar(System.currentTimeMillis()).apply {
        add(Calendar.HOUR_OF_DAY, 1); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis) }
    val initial = calendar(due)
    val time = rememberTimePickerState(initialHour = initial.get(Calendar.HOUR_OF_DAY),
        initialMinute = initial.get(Calendar.MINUTE), is24Hour = DateFormat.is24HourFormat(ctx))
    val selectedDue = if (unscheduled) null else calendar(due).apply {
        set(Calendar.HOUR_OF_DAY, time.hour)
        set(Calendar.MINUTE, time.minute)
    }.timeInMillis
    var error by rememberSaveable(title, selectedDue, repeat) {
        mutableStateOf("")
    }
    AlertDialog(onDismissRequest = close, containerColor = paper,
        title = { Text(if (task == null) "New task" else "Edit task", fontSize = 30.sp, fontFamily = FontFamily.Serif) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(title, { title = it }, singleLine = true, label = { Text("Task name") },
                placeholder = { Text("What needs doing?") }, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().toggleable(unscheduled, role = Role.Checkbox,
                onValueChange = { unscheduled = it }).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(unscheduled, onCheckedChange = null, modifier = Modifier.padding(horizontal = 10.dp))
                Text("Unscheduled", color = forest)
            }
            if (selectedDue != null) {
                Box {
                    OutlinedButton(onClick = { repeatMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(repeat?.label ?: "Does not repeat")
                    }
                    DropdownMenu(expanded = repeatMenu, onDismissRequest = { repeatMenu = false }) {
                        (listOf(null) + RepeatInterval.entries).forEach { interval ->
                            DropdownMenuItem(text = { Text(interval?.label ?: "Does not repeat") },
                                onClick = { repeat = interval; repeatMenu = false })
                        }
                    }
                }
                val selected = calendar(due)
                OutlinedButton(onClick = {
                    DatePickerDialog(ctx, { _, y, m, d ->
                        due = calendar(due).apply { set(y, m, d) }.timeInMillis
                    }, selected.get(Calendar.YEAR), selected.get(Calendar.MONTH), selected.get(Calendar.DATE)).apply {
                        datePicker.minDate = System.currentTimeMillis(); show()
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(format(due, "EEE, MMM d, yyyy")) }
                TimeInput(state = time)
            }
            SubtaskEditor(subtasks) { subtasks = it }
            if (task?.recurrence != null) {
                TextButton(onClick = { confirmDelete = true }) { Text("Delete recurring task") }
            }
            if (error.isNotEmpty()) Text(error, color = Color(0xFF98432F))
        } },
        confirmButton = { Button(enabled = title.isNotBlank(), onClick = {
            runCatching { alarms.save(task, title, selectedDue, subtasks, repeat.takeIf { selectedDue != null }) }
                .onSuccess {
                    saved(it)
                    // ctx.showAlarmConfirmation(it)
                }.onFailure {
                    error = it.message ?: "Could not save this task."
                }
        }) { Text(if (task == null) "Add task" else "Save changes") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
    if (confirmDelete && task != null) {
        AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete recurring task?") },
            text = { Text(if (task.repeatsInClock && task.clockPackage.isNotEmpty())
                "Also turn off “${task.label}” in Clock to stop future alarms."
                else "This will remove the task and cancel its alarm.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    runCatching { alarms.delete(task) }.onSuccess { saved(null) }.onFailure {
                        error = it.message ?: "Could not delete this task."
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
    }
}

@Composable
private fun SubtaskEditor(items: List<Subtask>, onChange: (List<Subtask>) -> Unit) {
    var focusId by remember { mutableStateOf<String?>(null) }
    items.forEachIndexed { index, item ->
        key(item.id) {
            val focus = remember { FocusRequester() }
            OutlinedTextField(
                value = item.title,
                onValueChange = { text ->
                    onChange(items.toMutableList().apply { this[index] = item.copy(title = text) })
                },
                singleLine = true,
                label = { Text("Subtask ${index + 1}") },
                trailingIcon = {
                    IconButton(onClick = { onChange(items - item) },
                        modifier = Modifier.semantics { contentDescription = "Remove subtask ${index + 1}" }) {
                        Text("×", fontSize = 22.sp, color = muted)
                    }
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
            )
            LaunchedEffect(Unit) {
                if (focusId == item.id) focus.requestFocus()
            }
        }
    }
    TextButton(onClick = {
        val item = Subtask("")
        focusId = item.id
        onChange(items + item)
    }) { Text("+ Add subtask") }
}



