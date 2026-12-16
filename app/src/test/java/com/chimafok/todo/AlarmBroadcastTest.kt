package com.chimafok.todo

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.os.Looper
import com.chimafok.todo.data.TaskRepository
import com.chimafok.todo.domain.*
import com.chimafok.todo.reminders.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TodoApplication::class)
class AlarmBroadcastTest {
    @Test fun outboxToSystemAlarmToReceiverThenSnooze() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val db = ReminderRuntime.database
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val alarms = Shadows.shadowOf(app.getSystemService(AlarmManager::class.java))
        val notices = Shadows.shadowOf(app.getSystemService(NotificationManager::class.java))
        val main = Shadows.shadowOf(Looper.getMainLooper())
        ReminderRuntime.choose(true)
        val definition = "${ReminderRuntime.alerts.session.value}/walk"
        val at = System.currentTimeMillis() + 4200
        TaskRepository(db).save(TaskDraft("event","散步",reminders = listOf(
            ReminderSpec(definition,ReminderKind.FIXED,"UTC",fixedAt = at))))
        val queued = withTimeout(10000) { db.reminders().nextAlarm().first { it?.id == definition }!! }
        assertEquals("EXACT",queued.alarmMode)
        val alarm = alarms.scheduledAlarms.first { it.triggerAtMs == at }
        val intent = Shadows.shadowOf(requireNotNull(alarm.operation)).savedIntent
        assertTrue(intent.flags and android.content.Intent.FLAG_RECEIVER_FOREGROUND != 0)
        // Deliver the OS PendingIntent to the manifest receiver, with no activity present.
        delay((at - System.currentTimeMillis() + 50).coerceAtLeast(0))
        alarms.fireAlarm(alarm)
        main.idle()
        withTimeout(8000) {
            while (db.reminders().get(definition)?.state != "DELIVERED") { main.idle(); delay(25) }
        }
        val notice = notices.allNotifications.single()
        assertTrue(ReminderRuntime.alerts.history.value.single().contains("广播"))
        assertFalse(ReminderRuntime.alerts.history.value.single().contains("散步"))
        assertEquals("散步",notice.extras.getString("android.title"))
        assertTrue(notice.actions.any { it.title == "⋯" })
        ReminderRuntime.postpone(definition,queued.alarmKey!!,10)
        main.idle()
        withTimeout(8000) {
            while (db.reminders().get(definition)?.alarmKey == queued.alarmKey || notices.allNotifications.none { it.extras.getBoolean("android.showChronometer") }) {
                main.idle()
                delay(25)
            }
        }
        val next = requireNotNull(db.reminders().nextAlarm().first())
        assertEquals(definition,next.id)
        assertTrue(requireNotNull(next.resolvedAt) >= at + 600_000)
        assertEquals(1, notices.allNotifications.size)
        val timer = notices.allNotifications.single()
        assertEquals(next.resolvedAt, timer.`when`)
        assertEquals("完成",timer.actions.first().title)
        timer.actions.single { it.title == "完成" }.actionIntent.send()
        main.idle()
        withTimeout(8000) {
            while (db.dao().task("event")?.status != TaskStatus.COMPLETED || notices.allNotifications.isNotEmpty()) {
                main.idle()
                delay(25)
            }
        }
        assertTrue(alarms.scheduledAlarms.none { it.triggerAtMs == next.resolvedAt })
        val cancelId = "${ReminderRuntime.alerts.session.value}/cancel"
        val secondAt = System.currentTimeMillis()+3000
        TaskRepository(db).save(TaskDraft("later","阅读",reminders=listOf(
            ReminderSpec(cancelId,ReminderKind.FIXED,"UTC",fixedAt=secondAt))))
        withTimeout(10000) { db.reminders().nextAlarm().first { it?.id == cancelId } }
        val second = alarms.scheduledAlarms.single { it.triggerAtMs==secondAt }
        delay((secondAt-System.currentTimeMillis()+50).coerceAtLeast(0))
        alarms.fireAlarm(second)
        main.idle()
        withTimeout(8000) {
            while (db.reminders().get(cancelId)?.state!="DELIVERED") { main.idle(); delay(25) }
        }
        notices.allNotifications.single().actions.single { it.title=="取消" }.actionIntent.send()
        main.idle()
        withTimeout(8000) {
            while (db.reminders().get(cancelId)?.enabled!=false || notices.allNotifications.isNotEmpty()) {
                main.idle()
                delay(25)
            }
        }
        val pending = requireNotNull(db.dao().task("later"))
        assertEquals(TaskStatus.OPEN,pending.status)
        assertNull(pending.completedAt)
        TaskRepository(db).trash(pending.id,pending.revision)
        ReminderRuntime.choose(false)
        val task = requireNotNull(db.dao().task("event"))
        TaskRepository(db).trash(task.id,task.revision)
        Unit
    }
}
