package com.kavi.mytodolist

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ContextWrapper
import android.content.Intent
import android.provider.AlarmClock
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class TaskAlarmsTest {
    @Test fun distantDateIsRegisteredImmediatelyAndReplacedOrCancelledWithoutOpeningClock() {
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) = error("Unexpected Clock launch")
        }
        val manager = context.getSystemService(AlarmManager::class.java)
        val alarms = TaskAlarms(context)
        val store = Tasks(context)
        val title = UUID.randomUUID().toString()
        val at = System.currentTimeMillis() + 3 * 86_400_000L
        val later = at + 86_400_000L
        val prior = manager.nextAlarmClock?.triggerTime
        assumeTrue(ScheduledAlarms(context).canScheduleExactly() && (prior == null || prior > later))
        try {
            assertEquals(at, alarms.save(null, title, at, emptyList()))
            val saved = store.all().single { it.title == title }
            assertEquals(at, manager.nextAlarmClock?.triggerTime)
            alarms.save(saved, title, later, emptyList())
            assertEquals(later, manager.nextAlarmClock?.triggerTime)
            alarms.complete(store.all().single { it.title == title })
            assertEquals(prior, manager.nextAlarmClock?.triggerTime)
        } finally {
            store.all().filter { it.title == title }.forEach { alarms.delete(it) }
        }
    }

    @Test fun scheduledAlarmRingsWithoutAnActivityAndCanBeDismissed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val alarms = ScheduledAlarms(context)
        assumeTrue(alarms.canScheduleExactly() && alarms.canNotify())
        val notifications = context.getSystemService(NotificationManager::class.java)
        val store = Tasks(context)
        val now = System.currentTimeMillis()
        val task = Task(UUID.randomUUID().toString(), "Background alarm", now + 5000L)
        fun alert() = notifications.activeNotifications.find { it.tag == task.id }
        check(store.save(task))
        try {
            alarms.restore(listOf(task), now)
            val deadline = android.os.SystemClock.elapsedRealtime() + 45_000L
            while (alert() == null && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(500)
            val notification = checkNotNull(alert()).notification
            assertEquals(task.title, notification.extras.getString(android.app.Notification.EXTRA_TITLE))
            notification.actions.single().actionIntent.send()
            while (alert() != null && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(500)
            assertNull(alert())
        } finally {
            TaskAlarms(context).delete(task)
        }
    }

    @Test fun clockGetsTheRightTimeAndEditingTargetsOnlyTheOldLabel() {
        val intents = mutableListOf<Intent>()
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { intents.add(intent) }
        }
        val alarms = TaskAlarms(context)
        val store = Tasks(context)
        val title = UUID.randomUUID().toString()
        val at = System.currentTimeMillis() + 3_600_000
        try {
            assertEquals(at, alarms.save(null, title, at, emptyList()))
            val saved = store.all().single { it.title == title }
            val first = intents.single()
            assertEquals(AlarmClock.ACTION_SET_ALARM, first.action)
            assertTrue(saved.clockPackage.isNotBlank())
            assertEquals(saved.clockPackage, first.`package`)
            assertEquals(calendar(at).get(java.util.Calendar.HOUR_OF_DAY), first.getIntExtra(AlarmClock.EXTRA_HOUR, -1))
            assertEquals(calendar(at).get(java.util.Calendar.MINUTE), first.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))
            assertEquals(saved.label, first.getStringExtra(AlarmClock.EXTRA_MESSAGE))
            assertTrue(first.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false))
            assertNull(first.getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS))
            intents.clear()
            ScheduledAlarms(context).restore(listOf(saved), System.currentTimeMillis())
            assertTrue(intents.isEmpty())
            alarms.save(saved, title, at + 60_000, emptyList(), RepeatInterval.DAILY)
            assertEquals(listOf(AlarmClock.ACTION_SET_ALARM, AlarmClock.ACTION_DISMISS_ALARM),
                intents.map { it.action })
            assertEquals((1..7).toList(), intents.first().getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS))
            assertNotEquals(saved.label, intents.first().getStringExtra(AlarmClock.EXTRA_MESSAGE))
            assertEquals(saved.label, intents.last().getStringExtra(AlarmClock.EXTRA_MESSAGE))
        } finally {
            store.all().filter { it.title == title }.forEach { store.remove(it) }
        }
    }

    @Test fun removingScheduleDismissesOnlyThePreviousAlarm() {
        val intents = mutableListOf<Intent>()
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { intents.add(intent) }
        }
        val store = Tasks(context)
        val alarms = TaskAlarms(context)
        val task = Task(UUID.randomUUID().toString(), "Call", System.currentTimeMillis() + 3600000,
            "example.clock", subtasks = listOf(Subtask("Get number", done = true)))
        check(store.save(task))
        try {
            alarms.save(task, task.title, null, task.subtasks)
            val cleared = store.all().single { it.id == task.id }
            assertEquals(task.copy(due = null, clockPackage = ""), cleared)
            val dismissal = intents.single()
            assertEquals(AlarmClock.ACTION_DISMISS_ALARM, dismissal.action)
            assertEquals(task.clockPackage, dismissal.`package`)
            assertEquals(task.label, dismissal.getStringExtra(AlarmClock.EXTRA_MESSAGE))

            intents.clear()
            alarms.save(cleared, "Call tomorrow", null, cleared.subtasks)
            alarms.complete(store.all().single { it.id == task.id })
            assertTrue(store.all().none { it.id == task.id })
            assertTrue(intents.isEmpty())
        } finally {
            store.remove(task)
        }
    }
}
