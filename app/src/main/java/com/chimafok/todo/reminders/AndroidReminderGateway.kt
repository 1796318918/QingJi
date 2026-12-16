package com.chimafok.todo.reminders

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobScheduler
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.chimafok.todo.i18n.tr
import com.chimafok.todo.R
import com.chimafok.todo.data.ReminderEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Cancellation only. The legacy broadcast target is intentionally absent from this build. */
class AndroidReminderGateway(private val context: Context) {
    fun clearLegacyWork() {
        // Cancel each type independently. Missing OEM services must never block access to data.
        runCatching { context.getSystemService(NotificationManager::class.java).cancelAll() }
        for (id in listOf(5001, 5002)) runCatching {
            context.getSystemService(JobScheduler::class.java).cancel(id)
        }
        if (Build.VERSION.SDK_INT >= 34) runCatching {
            context.getSystemService(AlarmManager::class.java).cancelAll()
        }
    }

    fun cancel(reminder: ReminderEntity, key: String) = cancelRemoved(reminder.taskId, reminder.id, key)

    fun cancelRemoved(task: String, reminder: String, key: String) {
        val data = Uri.Builder().scheme("todo-reminder").authority(context.packageName)
            .appendPath("FIRE").appendPath(task).appendPath(reminder).appendPath(key).build()
        val intent = Intent("FIRE", data).setClassName(context, "com.chimafok.todo.reminders.ReminderReceiver")
        val old = PendingIntent.getBroadcast(context, 0, intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) ?: return
        try { context.getSystemService(AlarmManager::class.java).cancel(old) }
        finally { old.cancel() }
    }

    fun dismiss(reminderId: String) = context.getSystemService(NotificationManager::class.java).cancel(reminderId, 0)
}

fun reminderStateLabel(state: String): String = when (state) {
    "DELIVERED" -> tr(R.string.text_delivered_5981e9); "MISSED" -> tr(R.string.text_missed_will_not_be_sent_again_5f27b0); "CANCELED" -> tr(R.string.text_canceled_a37778)
    "BLOCKED" -> tr(R.string.text_notifications_disabled_41ab9a); else -> tr(R.string.text_waiting_for_reminder_844bd1)
}
fun reminderInstantLabel(at: Long): String = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z"))
