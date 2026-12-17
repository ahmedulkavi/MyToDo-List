package com.kavi.mytodolist

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import android.provider.AlarmClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

data class Subtask(
    val title: String,
    val done: Boolean = false,
    val id: String = UUID.randomUUID().toString()
) : java.io.Serializable

data class Task(
    val id: String,
    val title: String,
    val due: Long?,
    val clockPackage: String = "",
    val label: String = "$title · ${id.take(8)}",
    val subtasks: List<Subtask> = emptyList(),
    val recurrence: Recurrence? = null,
    val clockAt: Long? = null
) {
    fun setSubtaskDone(id: String, done: Boolean) = copy(
        subtasks = subtasks.map { if (it.id == id) it.copy(done = done) else it }
    )

    fun nextAlarmAt(now: Long): Long? {
        if (due == null) return null
        if (clockPackage.isNotEmpty()) {
            if (recurrence?.interval != RepeatInterval.MONTHLY) return null
            return recurrence.nextAfter(maxOf(now, clockAt ?: due))
        }
        return if (due > now) due else recurrence?.nextAfter(now)
    }

    val repeatsInClock get() = recurrence?.interval == RepeatInterval.DAILY ||
        recurrence?.interval == RepeatInterval.WEEKLY

    fun clockRequest(now: Long) = nextAlarmAt(now)?.let { clockRequest(it, recurrence?.interval, now) }
}

class Tasks(context: Context) {
    private val prefs = context.getSharedPreferences("agenda", Context.MODE_PRIVATE)
    fun all() = prefs.all.map { (id, value) ->
        val row = JSONObject(value as String)
        val title = row.getString("title")
        val subtasks = row.optJSONArray("subtasks") ?: JSONArray()
        val due = if (row.isNull("due")) null else row.getLong("due")
        val recurrence = row.optJSONObject("recurrence")?.let { repeat ->
            val interval = RepeatInterval.entries.firstOrNull { it.name == repeat.optString("interval") }
            if (interval != null && due != null) Recurrence(interval, repeat.getLong("start")) else null
        }
        val clockPackage = if (row.optBoolean("waiting")) "" else row.optString("clock")
        Task(id, title, due, clockPackage,
            row.optString("label", "$title · ${id.take(8)}"),
            List(subtasks.length()) { index ->
                val item = subtasks.getJSONObject(index)
                Subtask(item.getString("title"), item.optBoolean("done"), item.getString("id"))
            }, recurrence, if (row.isNull("clockAt")) null else row.getLong("clockAt"))
    }.sortedBy { it.due }

    fun save(task: Task) = prefs.edit().putString(task.id, JSONObject().put("title", task.title)
        .put("due", task.due).put("clock", task.clockPackage).put("clockAt", task.clockAt)
        .put("label", task.label).put("subtasks", JSONArray(task.subtasks.map {
            JSONObject().put("id", it.id).put("title", it.title).put("done", it.done)
        })).put("recurrence", task.recurrence?.let {
            JSONObject().put("interval", it.interval.name).put("start", it.start)
        }).toString()).commit()
    fun remove(task: Task) = prefs.edit().remove(task.id).commit()
}

fun calendar(at: Long) = Calendar.getInstance().apply { timeInMillis = at }

internal fun prepareTask(
    previous: Task?, name: String, due: Long?, now: Long,
    subtasks: List<Subtask> = previous?.subtasks.orEmpty(),
    repeat: RepeatInterval? = previous?.recurrence?.interval
): Task {
    val title = name.trim()
    require(title.isNotEmpty()) { "Enter a task name." }
    val items = subtasks.filter { it.title.isNotBlank() }.map { it.copy(title = it.title.trim()) }
    val interval = repeat.takeIf { due != null }
    if (previous != null && previous.due == due && previous.recurrence?.interval == interval) {
        if (previous.title == title && previous.subtasks == items) return previous
        return previous.copy(title = title, subtasks = items)
    }
    if (due != null) {
        require(due > now || (interval == null && previous?.due == due)) { "Choose a future date and time." }
    }
    return Task(previous?.id ?: UUID.randomUUID().toString(), title, due, subtasks = items,
        recurrence = if (interval != null && due != null) Recurrence(interval, due) else null)
}

data class ClockRequest(val occurrence: Long, val weekdays: List<Int>)

// Only delegate to Clock if its first matching minute is the requested date.
// Otherwise AlarmManager handles the timestamp directly.
internal fun clockRequest(at: Long, repeat: RepeatInterval?, now: Long): ClockRequest? {
    if (at <= now) return null
    val previous = calendar(at)
    val days = when (repeat) {
        RepeatInterval.DAILY -> (Calendar.SUNDAY..Calendar.SATURDAY).toList()
        RepeatInterval.WEEKLY -> listOf(previous.get(Calendar.DAY_OF_WEEK))
        else -> emptyList()
    }
    previous.add(Calendar.DATE, if (repeat == RepeatInterval.WEEKLY) -7 else -1)
    previous.set(Calendar.SECOND, 0)
    previous.set(Calendar.MILLISECOND, 0)
    previous.add(Calendar.MINUTE, 1)
    return if (previous.timeInMillis <= now) ClockRequest(at, days) else null
}

class TaskAlarms(private val ctx: Context) {
    private val store = Tasks(ctx)
    private val scheduled = ScheduledAlarms(ctx)

    fun save(
        previous: Task?, title: String, due: Long?, subtasks: List<Subtask>, repeat: RepeatInterval? = null
    ): Long? {
        val now = System.currentTimeMillis()
        val task = prepareTask(previous, title, due, now, subtasks, repeat)
        if (task == previous) return null
        if (previous != null && previous.due == task.due && previous.recurrence == task.recurrence) {
            check(store.save(task)) { "Could not save task." }
            return null
        }
        return replace(previous, task, now, task.clockRequest(now))
    }

    private fun clockPackage(): String {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
        val pm = ctx.packageManager
        val preferred = intent.resolveActivity(pm)?.packageName
        if (preferred != null && preferred != "android") return preferred
        val choices = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return choices.firstOrNull { it.activityInfo.applicationInfo.flags and
            android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 }?.activityInfo?.packageName
            ?: choices.singleOrNull()?.activityInfo?.packageName
            ?: error("Choose a default Clock app on this device.")
    }

    private fun replace(previous: Task?, task: Task, now: Long, request: ClockRequest?): Long? {
        // A dismissal by label must never match the replacement alarm.
        val label = if (request != null && previous?.label == task.label && previous.clockPackage.isNotEmpty()) {
            "${task.title} · ${UUID.randomUUID().toString().take(8)}"
        } else task.label
        val saved = if (request == null) task.copy(label = label) else task.copy(
            label = label, clockPackage = clockPackage(), clockAt = request.occurrence)
        check(store.save(saved)) { "Could not save task." }
        if (request != null) {
            val time = calendar(request.occurrence)
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).setPackage(saved.clockPackage)
                .putExtra(AlarmClock.EXTRA_HOUR, time.get(Calendar.HOUR_OF_DAY))
                .putExtra(AlarmClock.EXTRA_MINUTES, time.get(Calendar.MINUTE))
                .putExtra(AlarmClock.EXTRA_MESSAGE, saved.label)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (request.weekdays.isNotEmpty()) {
                intent.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(request.weekdays))
            }
            try {
                ctx.startActivity(intent)
            } catch (e: RuntimeException) {
                if (previous == null) store.remove(saved) else store.save(previous)
                throw IllegalStateException("Could not set the alarm in Clock.", e)
            }
        }
        val localAt = saved.nextAlarmAt(now)
        try {
            if (localAt != null) scheduled.schedule(saved.id, localAt)
            else if (previous != null) scheduled.cancel(saved.id)
        } catch (e: RuntimeException) {
            if (previous == null) store.remove(saved) else store.save(previous)
            if (request != null) dismiss(saved)
            throw IllegalStateException("Could not schedule the alarm.", e)
        }
        if (previous != null) {
            scheduled.silence(previous.id)
            dismiss(previous)
        }
        return request?.occurrence ?: localAt
    }

    private fun dismiss(task: Task, skipOnly: Boolean = false) {
        if (task.clockPackage.isEmpty()) return
        val intent = Intent(AlarmClock.ACTION_DISMISS_ALARM).setPackage(task.clockPackage)
            .putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_LABEL)
            .putExtra(AlarmClock.EXTRA_MESSAGE, task.label).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        val sent = runCatching { ctx.startActivity(intent) }.isSuccess
        // Android can only skip one occurrence of a repeating Clock alarm.
        if (!sent || (task.repeatsInClock && !skipOnly)) {
            Toast.makeText(ctx, "Turn off “${task.label}” in Clock.", Toast.LENGTH_LONG).show()
        }
    }

    fun complete(task: Task): Long? {
        if (task.recurrence == null) {
            delete(task)
            return null
        }
        val now = System.currentTimeMillis()
        val next = task.completeOccurrence(now)
        if (task.clockPackage.isNotEmpty() && task.repeatsInClock) {
            check(store.save(next)) { "Could not save task." }
            if (checkNotNull(task.due) > now) dismiss(task, skipOnly = true)
            return null
        }
        if (task.clockAt == next.due) {
            check(store.save(next)) { "Could not save task." }
            return null
        }
        // Keep the series in AlarmManager even if completion happens within Clock's time window.
        return replace(task, next.copy(clockPackage = "", clockAt = null), now, request = null)
    }

    fun delete(task: Task) {
        check(store.remove(task)) { "Could not remove task." }
        scheduled.cancel(task.id)
        scheduled.silence(task.id)
        dismiss(task)
    }
}



