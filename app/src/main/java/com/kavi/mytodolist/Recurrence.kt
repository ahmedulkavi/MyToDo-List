package com.kavi.mytodolist

import java.util.Calendar
import java.util.concurrent.TimeUnit

enum class RepeatInterval(val label: String) {
    DAILY("Daily"), WEEKLY("Weekly"), MONTHLY("Monthly")
}

data class Recurrence(val interval: RepeatInterval, val start: Long) {
    fun nextAfter(after: Long): Long {
        if (after < start) return start
        val first = calendar(start)
        val reference = calendar(after)
        val daysPerPeriod = if (interval == RepeatInterval.WEEKLY) 7 else 1
        val field = if (interval == RepeatInterval.MONTHLY) Calendar.MONTH else Calendar.DATE
        var periods = if (interval == RepeatInterval.MONTHLY) {
            (reference.get(Calendar.YEAR) - first.get(Calendar.YEAR)) * 12 +
                reference.get(Calendar.MONTH) - first.get(Calendar.MONTH)
        } else {
            ((localDay(reference) - localDay(first)) / daysPerPeriod).toInt()
        }
        periods = periods.coerceAtLeast(1)
        while (true) {
            // Every occurrence uses the original date and time, so a short month or a DST
            // transition cannot shift the rest of the series.
            val candidate = (first.clone() as Calendar).apply {
                add(field, periods * daysPerPeriod)
                set(Calendar.HOUR_OF_DAY, first.get(Calendar.HOUR_OF_DAY))
                set(Calendar.MINUTE, first.get(Calendar.MINUTE))
            }.timeInMillis
            if (candidate > after) return candidate
            periods++
        }
    }

    private fun localDay(at: Calendar): Long = Math.floorDiv(
        at.timeInMillis + at.timeZone.getOffset(at.timeInMillis), TimeUnit.DAYS.toMillis(1)
    )
}

internal fun Task.completeOccurrence(now: Long): Task {
    val next = checkNotNull(recurrence).nextAfter(maxOf(checkNotNull(due), now))
    return copy(due = next, subtasks = subtasks.map { it.copy(done = false) })
}
