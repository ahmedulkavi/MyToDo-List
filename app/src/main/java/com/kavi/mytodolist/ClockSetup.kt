package com.kavi.mytodolist

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri

private const val RING = "com.kavi.mytodolist.RING"
private const val DISMISS = "com.kavi.mytodolist.DISMISS"
private const val OCCURRENCE = "occurrence"
private const val CHANNEL = "task_alarms"
private const val ALERT_ID = 1

internal class ScheduledAlarms(private val context: Context) {
    private val manager = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)

    fun canScheduleExactly() = Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()

    fun canNotify() = notifications.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 26 ||
        notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)

    private fun intent(id: String, action: String) = Intent(context, ClockSetupReceiver::class.java)
        .setAction(action).setData("daylist://alarm/$id".toUri())
        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)

    private fun openAgenda() = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)

    fun restore(tasks: List<Task>, now: Long) {
        for (task in tasks) {
            val at = task.nextAlarmAt(now) ?: continue
            schedule(task.id, at)
        }
    }

    fun schedule(id: String, at: Long) {
        val ring = PendingIntent.getBroadcast(context, 0, intent(id, RING).putExtra(OCCURRENCE, at),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (canScheduleExactly()) {
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, openAgenda()), ring)
        } else {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ring)
        }
    }

    fun cancel(id: String) {
        val ring = PendingIntent.getBroadcast(context, 0, intent(id, RING),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) ?: return
        manager.cancel(ring)
        ring.cancel()
    }

    fun silence(id: String) = notifications.cancel(id, ALERT_ID)

    fun ring(task: Task, at: Long, now: Long) {
        // A broadcast may already have been queued when a task was edited.
        if (at > now || task.nextAlarmAt(at - 1) != at) return
        task.nextAlarmAt(now)?.let { schedule(task.id, it) }
        if (!canNotify()) return

        if (Build.VERSION.SDK_INT >= 26) {
            val audio = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Task alarms",
                NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(sound, audio)
                enableVibration(true)
            })
        }
        val dismiss = PendingIntent.getBroadcast(context, 0, intent(task.id, DISMISS), PendingIntent.FLAG_IMMUTABLE)
        val alert = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_task_alarm).setContentTitle(task.title)
            .setContentText("Task due").setWhen(at).setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH).setSound(sound, android.media.AudioManager.STREAM_ALARM)
            .setDefaults(NotificationCompat.DEFAULT_VIBRATE)
            .setContentIntent(openAgenda()).setAutoCancel(true)
            .addAction(0, "Dismiss", dismiss).setTimeoutAfter(60_000L).build()
        // Automatic timeout is only supported from Android 8 onwards.
        if (Build.VERSION.SDK_INT >= 26) alert.flags = alert.flags or Notification.FLAG_INSISTENT
        notifications.notify(task.id, ALERT_ID, alert)
    }

    fun retireOldAlarms() {
        val check = PendingIntent.getBroadcast(context, 0, Intent(context, ClockSetupReceiver::class.java),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        if (check != null) manager.cancel(check)
        notifications.cancel(3)
        for (task in Tasks(context).all()) {
            for (action in listOf("ring", "repeat")) {
                val intent = Intent(action).setClassName(context, "${context.packageName}.TaskAlarmReceiver")
                    .setData("task://alarm/${task.id}".toUri())
                val old = PendingIntent.getBroadcast(context, 0, intent,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                if (old != null) manager.cancel(old)
            }
            silence(task.id)
        }
    }
}

class ClockSetupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alarms = ScheduledAlarms(context)
        val now = System.currentTimeMillis()
        when (intent.action) {
            RING -> {
                val id = intent.data?.lastPathSegment ?: return
                val task = Tasks(context).all().find { it.id == id } ?: return
                alarms.ring(task, intent.getLongExtra(OCCURRENCE, 0), now)
            }
            DISMISS -> intent.data?.lastPathSegment?.let { alarms.silence(it) }
            else -> {
                if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) alarms.retireOldAlarms()
                alarms.restore(Tasks(context).all(), now)
            }
        }
    }
}
