package com.kavi.mytodolist

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtasksTest {
    private val now = 1_800_000_000_000L
    private val due = now + 3_600_000L

    @Test fun newTaskKeepsNamedSubtasksInOrder() {
        val first = Subtask("  Find tickets ")
        val second = Subtask("Pack")
        val task = prepareTask(null, "Travel", due, now, listOf(first, Subtask(" "), second))
        assertEquals(listOf(first.copy(title = "Find tickets"), second), task.subtasks)
    }

    @Test fun changingOnlySubtasksPreservesTheParentsAlarm() {
        val original = Task("trip", "Travel", due, "clock")
        val added = listOf(Subtask("Pack"))
        val edited = prepareTask(original, original.title, due, now, added)
        assertEquals(original.copy(subtasks = added), edited)
        val removed = prepareTask(edited, edited.title, due, now, emptyList())
        assertEquals(original, removed)
    }

    @Test fun identicalNamesCanBeCheckedIndependentlyAndReopened() {
        val first = Subtask("Pack")
        val second = Subtask("Pack")
        val task = Task("trip", "Travel", due, "clock", subtasks = listOf(first, second))
        val updated = task.setSubtaskDone(second.id, true)
        assertEquals(task.copy(subtasks = listOf(first, second.copy(done = true))), updated)
        assertEquals(task, updated.setSubtaskDone(second.id, false))
    }

    @Test fun reschedulingParentKeepsChecklistAndProgress() {
        val items = listOf(Subtask("Pack", done = true), Subtask("Find tickets"))
        val task = Task("trip", "Travel", due, "clock", subtasks = items)
        val later = prepareTask(task, "Flight", due + 172_800_000L, now)
        assertEquals(later.due, later.nextAlarmAt(now))
        assertEquals(items, later.subtasks)
    }
}
