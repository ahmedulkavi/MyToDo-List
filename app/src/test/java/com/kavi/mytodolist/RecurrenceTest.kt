package com.kavi.mytodolist

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Test

class RecurrenceTest {
    private fun at(month: Int, day: Int, hour: Int = 9) = Calendar.getInstance().apply {
        clear()
        set(2026, month - 1, day, hour, 30)
    }.timeInMillis

    @Test fun dailyKeepsTheLocalTimeAcrossDaylightSaving() {
        val originalZone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            val repeat = Recurrence(RepeatInterval.DAILY, at(3, 7))
            assertEquals(at(3, 8), repeat.nextAfter(repeat.start))
            assertEquals(at(3, 9), repeat.nextAfter(at(3, 8)))
        } finally {
            TimeZone.setDefault(originalZone)
        }
    }

    @Test fun weeklySkipsMissedAlarmsAndKeepsTheOriginalWeekdayAndTime() {
        val repeat = Recurrence(RepeatInterval.WEEKLY, at(12, 2))
        assertEquals(at(12, 9), repeat.nextAfter(repeat.start))
        assertEquals(at(12, 23), repeat.nextAfter(at(12, 20)))
    }

    @Test fun monthlyUsesTheLastDayInShortMonthsAndReturnsToTheOriginalDay() {
        val repeat = Recurrence(RepeatInterval.MONTHLY, at(1, 31))
        assertEquals(at(2, 28), repeat.nextAfter(repeat.start))
        assertEquals(at(3, 31), repeat.nextAfter(at(2, 28)))
        assertEquals(at(5, 31), repeat.nextAfter(at(4, 30)))
    }

    @Test fun completingOverdueTaskMovesToTheUpcomingAlarmAndResetsSubtasks() {
        val start = at(12, 1)
        val task = prepareTask(null, "Check inventory", start, start - 1,
            listOf(Subtask("Count supplies", done = true)), RepeatInterval.DAILY)
        val now = at(12, 4, 11)
        val nextAlarm = task.nextAlarmAt(now)
        assertEquals((1..7).toList(), task.clockRequest(now)?.weekdays)
        assertEquals(at(12, 5), nextAlarm)
        assertEquals(start, task.due)
        assertEquals(0, section(task.due, now))
        val completed = task.completeOccurrence(now)
        assertEquals(nextAlarm, completed.due)
        assertEquals(nextAlarm, completed.clockRequest(now)?.occurrence)
        assertEquals(task.id, completed.id)
        assertEquals(task.recurrence, completed.recurrence)
        assertEquals(task.subtasks.single().copy(done = false), completed.subtasks.single())
        assertEquals(at(12, 2), task.completeOccurrence(start - 1).due)
    }

    @Test fun weeklyAlarmUsesClockOnlyWhenTheNextMatchingWeekdayIsCorrect() {
        val task = prepareTask(null, "Call", at(12, 16), at(12, 1), repeat = RepeatInterval.WEEKLY)
        assertNull(task.clockRequest(at(12, 1)))
        assertEquals(at(12, 16), task.nextAlarmAt(at(12, 1)))
        assertEquals(listOf(Calendar.WEDNESDAY), task.clockRequest(at(12, 10))?.weekdays)
        assertEquals(at(12, 23), task.nextAlarmAt(at(12, 16)))
    }

    @Test fun monthlyClockRequestsAdvanceEvenWhenTheTaskIsStillOverdue() {
        val start = at(1, 31)
        val task = Task("id", "Bills", start, "clock",
            recurrence = Recurrence(RepeatInterval.MONTHLY, start), clockAt = at(2, 28))
        assertNull(task.clockRequest(at(2, 27)))
        assertEquals(at(3, 31), task.nextAlarmAt(at(2, 27)))
        assertEquals(at(5, 31), task.nextAlarmAt(at(5, 1)))
    }
}
