package com.chimafok.todo

import android.app.*
import android.app.job.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import com.chimafok.todo.data.*
import com.chimafok.todo.domain.*
import com.chimafok.todo.reminders.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocalOnlyTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val alarms get() = app.getSystemService(AlarmManager::class.java)
    private val jobs get() = app.getSystemService(JobScheduler::class.java)
    private val notifications get() = app.getSystemService(NotificationManager::class.java)
    private lateinit var db: TodoDatabase
    private val today = LocalDate.now()
    private val time = LocalTime.of(7,30)
    @Before fun openDb() { db = TodoDatabase.create(app,"local-test.db") }
    @After fun closeDb() { db.close() }

    @Test fun noLegacyReceiverOrScreenControlPermissions() {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS or
            PackageManager.GET_RECEIVERS or PackageManager.GET_SERVICES)
        assertTrue(info.receivers.orEmpty().none { it.name.endsWith("ReminderReceiver") })
        assertTrue(info.services.orEmpty().none { it.name.endsWith("ReminderMaintenance") })
        assertTrue("android.permission.INTERNET" in info.requestedPermissions.orEmpty())
        val prohibited = setOf("SYSTEM_ALERT_WINDOW","VIBRATE",
            "USE_EXACT_ALARM","SET_WALLPAPER","USE_FULL_SCREEN_INTENT","WRITE_SETTINGS","WAKE_LOCK")
        assertTrue(info.requestedPermissions.orEmpty().none { it.substringAfterLast('.') in prohibited })
    }

    private fun assertNoDelivery() {
        assertTrue(Shadows.shadowOf(alarms).scheduledAlarms.isEmpty())
        assertTrue(Shadows.shadowOf(notifications).allNotifications.isEmpty())
        assertNull(jobs.getPendingJob(5001))
        assertNull(jobs.getPendingJob(5002))
    }

    @Test fun datesAndWeightSurviveWithoutNewReminders() = runBlocking {
        val journal = Journal(db)
        val id = journal.schedule(null, "散步","",false,today,time,null,1,emptySet())
        val weight = journal.schedule(null, "记录体重","",true,today,time,RecurrenceFrequency.DAILY,1,emptySet())
        journal.record(today,658)
        assertEquals(time,db.dao().task(id)!!.dueTime)
        assertEquals(TaskStatus.COMPLETED,db.dao().task(weight)!!.status)
        assertTrue(db.reminders().templates().isEmpty())
        assertTrue(db.reminders().all().isEmpty())
        val backup = BackupRepository(db)
        val file = BackupFormat.decode(backup.export("test"))
        backup.apply(file,backup.preview(file,RestoreMode.REPLACE),emptyMap())
        ReminderRuntime.retireLegacy(db,AndroidReminderGateway(app))
        assertEquals(658,db.journal().weight(today)?.tenths)
        assertEquals(time,db.dao().task(id)!!.dueTime)
        assertNull(db.reminders().nextAlarm().first())
        assertNoDelivery()
    }

    @Test fun updateClearsOldJobsNotificationsAndAlarms() {
        val pending = PendingIntent.getBroadcast(app,12,Intent("old").setPackage(app.packageName),PendingIntent.FLAG_IMMUTABLE)
        alarms.set(AlarmManager.RTC_WAKEUP,System.currentTimeMillis()+600000,pending)
        for (id in listOf(5001,5002)) jobs.schedule(JobInfo.Builder(id,
            ComponentName(app, "com.chimafok.todo.reminders.ReminderMaintenance")).setMinimumLatency(60000).build())
        notifications.createNotificationChannel(NotificationChannel("old","旧版",NotificationManager.IMPORTANCE_DEFAULT))
        notifications.notify("test",0,Notification.Builder(app,"old").setSmallIcon(R.drawable.ic_notification).build())
        assertEquals(1,Shadows.shadowOf(alarms).scheduledAlarms.size)
        assertNotNull(jobs.getPendingJob(5001))
        assertNotNull(jobs.getPendingJob(5002))
        assertEquals(1,Shadows.shadowOf(notifications).allNotifications.size)
        repeat(2) { AndroidReminderGateway(app).clearLegacyWork() }
        assertNoDelivery()
    }

    @Test @Config(sdk = [35]) fun oldPendingIntentCancelledByIdentityAndBackupCannotRearm() = runBlocking {
        val at = System.currentTimeMillis() + 3_600_000
        TaskRepository(db).save(TaskDraft("old","喝水",dueDate=today,dueTime=time,zoneId=ZoneId.systemDefault().id,
            reminders=listOf(ReminderSpec("oldId",ReminderKind.FIXED,"UTC",fixedAt=at))))
        val old = db.reminders().all().single()
        val key = "1:1:$at"
        db.reminders().update(old.copy(alarmKey=key,alarmMode="EXACT"))
        val data = Uri.Builder().scheme("todo-reminder").authority(app.packageName)
            .appendPath("FIRE").appendPath(old.taskId).appendPath(old.id).appendPath(key).build()
        val intent = Intent("FIRE",data).setClassName(app,"com.chimafok.todo.reminders.ReminderReceiver")
        val pi = PendingIntent.getBroadcast(app,0,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        alarms.set(AlarmManager.RTC_WAKEUP,at,pi)
        assertEquals(1,Shadows.shadowOf(alarms).scheduledAlarms.size)
        val backup = BackupRepository(db)
        val file = BackupFormat.decode(backup.export("legacy"))
        val cleanup = AndroidReminderGateway(app)
        ReminderRuntime.retireLegacy(db,cleanup)
        assertTrue(Shadows.shadowOf(pi).isCanceled)
        assertNoDelivery()
        backup.apply(file,backup.preview(file,RestoreMode.REPLACE),emptyMap())
        ReminderRuntime.retireLegacy(db,cleanup)
        val row = db.reminders().all().single()
        assertEquals("BLOCKED",row.state)
        assertNull(row.alarmKey)
        assertNull(row.alarmMode)
        assertEquals(time,db.dao().task("old")?.dueTime)
        assertNoDelivery()
    }
}
