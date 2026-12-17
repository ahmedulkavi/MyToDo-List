package com.kavi.mytodolist

import java.util.Calendar
import org.junit.Assert.*
import org.junit.Test

class TaskDatesTest {
    private fun at(day: Int, hour: Int) = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.DECEMBER, day, hour, 0)
    }.timeInMillis

    @Test fun alarmConfirmationShowsCountdownThroughExactly24Hours() {
        val minute = 60_000L
        fun message(delay: Long) = alarmConfirmation(delay, "8:30 AM", "Fri, Dec 18, 2026")
        assertEquals("Alarm set for 8:30 AM (in less than a minute)", message(10_000))
        assertEquals("Alarm set for 8:30 AM (in 1 minute)", message(minute))
        assertEquals("Alarm set for 8:30 AM (in 1 hour)", message(60 * minute - 500))
        assertEquals("Alarm set for 8:30 AM (in 1 hour 15 minutes)", message(75 * minute))
        assertEquals("Alarm set for 8:30 AM (in 24 hours)", message(24 * 60 * minute))
        assertEquals("Alarm set for Fri, Dec 18, 2026 at 8:30 AM", message(24 * 60 * minute + 1))
    }

    @Test fun groupsRespectLocalWeekBoundaryAndKeepOverdueTasksVisible() {
        val first = calendar(at(10, 0)).apply {
            while (get(Calendar.DAY_OF_WEEK) != firstDayOfWeek) add(Calendar.DATE, -1)
        }
        val now = first.timeInMillis
        assertEquals(0, section(now - 1, now))
        assertEquals(0, section(now, now))
        first.add(Calendar.DATE, 1)
        assertEquals(1, section(first.timeInMillis, now))
        first.add(Calendar.DATE, 6)
        assertEquals(2, section(first.timeInMillis, now))
    }

    @Test fun unscheduledTasksCanBeCreatedAndRenamedWithoutClock() {
        val now = at(10, 9)
        val task = prepareTask(null, "  Draft  ", null, now)
        assertEquals("Draft", task.title)
        assertNull(task.due)
        assertEquals(3, section(task.due, now))
        assertNull(task.nextAlarmAt(now))
        val renamed = prepareTask(task, "Send report", null, now)
        assertEquals(task.id, renamed.id)
        assertEquals("Send report", renamed.title)
        assertNull(renamed.due)
        assertThrows(IllegalArgumentException::class.java) {
            prepareTask(null, "  ", null, now)
        }
    }

    @Test fun clearingAndRestoringASchedulePreservesTaskAndChecklist() {
        val now = at(10, 9)
        val original = Task("task-id", "Travel", at(21, 14), "clock",
            subtasks = listOf(Subtask("Pack", done = true)))
        val cleared = prepareTask(original, original.title, null, now)
        assertEquals(original.copy(due = null, clockPackage = ""), cleared)

        assertThrows(IllegalArgumentException::class.java) {
            prepareTask(cleared, cleared.title, at(10, 8), now)
        }
        val scheduled = prepareTask(cleared, cleared.title, at(10, 11), now)
        assertEquals(original.id, scheduled.id)
        assertEquals(original.subtasks, scheduled.subtasks)
        assertEquals(at(10, 11), scheduled.due)
        assertEquals("", scheduled.clockPackage)
        assertEquals(scheduled.due, scheduled.nextAlarmAt(now))
        assertEquals(0, section(scheduled.due, now))
    }

    @Test fun editingAnExistingClockSchedulePreparesANewClockRequest() {
        val now = at(10, 9)
        val later = Task("task-id", "Draft", at(21, 14), "clock")
        assertNull(later.nextAlarmAt(now))
        assertNull(later.clockRequest(now))
        val edited = prepareTask(later, "  Send report  ", at(10, 11), now)

        assertEquals(later.id, edited.id)
        assertEquals("Send report", edited.title)
        assertEquals(at(10, 11), edited.due)
        assertEquals(0, section(edited.due, now))
        assertEquals(edited.due, edited.nextAlarmAt(now))
        assertTrue(edited.label.startsWith("Send report · "))
    }

    @Test fun timeOnlyEditKeepsTaskIdAndRejectsTheOldAlarm() {
        val original = Task("task-id", "Call", at(10, 14))
        val edited = prepareTask(original, original.title, at(10, 12), at(10, 9))
        assertEquals(original.id, edited.id)
        assertEquals(at(10, 12), edited.clockRequest(at(10, 9))?.occurrence)
        assertNull(edited.clockRequest(at(10, 13)))
    }

    @Test fun aDistantOneTimeAlarmUsesItsTimestampAndNeverRepeats() {
        val later = prepareTask(null, "Call", at(21, 14), at(10, 9))
        assertEquals(at(21, 14), later.nextAlarmAt(at(10, 9)))
        assertNull(later.clockRequest(at(10, 9)))
        assertEquals(at(21, 14), later.nextAlarmAt(at(20, 18)))
        assertNull(later.clockRequest(at(20, 14)))
        assertTrue(checkNotNull(later.clockRequest(at(20, 15))).weekdays.isEmpty())
        assertNull(later.nextAlarmAt(at(21, 14)))
        assertNull(later.clockRequest(at(22, 14)))
        assertEquals(2, section(later.due, at(10, 9)))
    }

    @Test fun unchangedAndOverdueRenamesLeaveTheAlarmAlone() {
        val original = Task("task-id", "Call", at(10, 14), "clock")
        val unchanged = prepareTask(original, " Call ", original.due, at(10, 9))
        assertSame(original, unchanged)
        val renamed = prepareTask(original, "Email", original.due, at(10, 16))
        assertEquals(original.copy(title = "Email"), renamed)
    }

    @Test fun editsRejectBlankNamesAndNewDeadlinesInThePast() {
        val original = Task("task-id", "Call", at(10, 14), "clock")
        assertThrows(IllegalArgumentException::class.java) {
            prepareTask(original, "  ", original.due, at(10, 9))
        }
        assertThrows(IllegalArgumentException::class.java) {
            prepareTask(original, original.title, at(10, 8), at(10, 9))
        }
    }
}


