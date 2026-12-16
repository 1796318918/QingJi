package com.chimafok.todo

import android.Manifest
import android.app.*
import androidx.core.app.NotificationCompat
import com.chimafok.todo.data.*
import com.chimafok.todo.domain.*
import com.chimafok.todo.reminders.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import org.robolectric.shadows.*
import java.time.*

@Implements(NotificationManager::class)
class PromotingManager : ShadowNotificationManager() {
    @Implementation(minSdk=36)
    fun canPostPromotedNotifications() = true
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
class NativeAlertsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var db:TodoDatabase
    private lateinit var alerts:TaskAlerts
    private val nm get() = Shadows.shadowOf(app.getSystemService(NotificationManager::class.java))
    private val alarms get() = Shadows.shadowOf(app.getSystemService(AlarmManager::class.java))
    private val day = LocalDate.now()
    private val time = LocalTime.of(10,0)
    private val zone = ZoneId.systemDefault()
    private val clock = Clock.fixed(day.atStartOfDay(zone).toInstant(),zone)
    private fun engine(minutes:Long = 0) = ReminderEngine(db,alerts,Clock.offset(clock,Duration.ofMinutes(minutes)))
    @Before fun init() {
        db=TodoDatabase.create(app,"alerts.db")
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        alerts=TaskAlerts(app,db)
        alerts.migrate()
    }
    @After fun close() { db.close() }
    private suspend fun add(repeat:Boolean=false,weight:Boolean=false):String =
        Journal(db).schedule(null,"私人任务","68.2",weight,day,time,
            if(repeat) RecurrenceFrequency.DAILY else null,1,emptySet(),alerts.session.value)

    @Test fun optInOnlyAndNoRearmingOldKeys() = runBlocking {
        assertNull(alerts.session.value)
        add()
        TaskRepository(db).save(TaskDraft("old","旧任务",reminders=listOf(
            ReminderSpec("old-id",ReminderKind.FIXED,"UTC",fixedAt=clock.millis()+3_600_000))))
        alerts.choose(true)
        engine().reconcile(force=true,recovery=true)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        val id=add(true)
        engine().reconcile()
        assertTrue(alarms.scheduledAlarms.size>=2)
        assertTrue(alarms.scheduledAlarms.all { it.type==AlarmManager.RTC })
        val first=db.reminders().nextAlarm().first()!!
        assertEquals(id,first.taskId)
        assertEquals("EXACT",first.alarmMode)
        val fresh=TaskAlerts(app,db)
        fresh.migrate()
        assertEquals(alerts.session.value,fresh.session.value)
        assertTrue(alarms.scheduledAlarms.isNotEmpty())
        alerts.choose(false)
        engine().reconcile(scanAll=true)
        alerts.choose(true)
        engine().reconcile(force=true,recovery=true)
        engine(600).fire(first.id,first.alarmKey!!)
        assertNull(db.reminders().nextAlarm().first())
        assertTrue(nm.allNotifications.isEmpty())
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun simpleNotificationSnoozeCompleteAndNoOemData() = runBlocking {
        alerts.choose(true)
        val id=add()
        engine().reconcile()
        val first=db.reminders().nextAlarm().first()!!
        engine(600).fire(first.id,first.alarmKey!!)
        engine(600).fire(first.id,first.alarmKey)
        val notice=nm.allNotifications.single()
        assertEquals(Notification.CATEGORY_REMINDER,notice.category)
        assertEquals(listOf("完成","取消","⋯"),notice.actions.map { it.title.toString() })
        assertFalse(NotificationCompat.isRequestPromotedOngoing(notice))
        assertNull(notice.fullScreenIntent)
        assertFalse(notice.extras.keySet().any { it.startsWith("miui.") })
        engine(600).snooze(first.id,first.alarmKey)
        engine(600).reconcile()
        assertTrue(nm.allNotifications.single().extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        val later=db.reminders().nextAlarm().first()!!
        assertEquals(600_000, later.resolvedAt!! - first.resolvedAt!!)
        engine(600).snooze(later.id,later.alarmKey!!,125)
        val changed=db.reminders().nextAlarm().first()!!
        assertEquals(7_500_000L,changed.resolvedAt!!-first.resolvedAt!!)
        engine(725).fire(changed.id,changed.alarmKey!!)
        engine(725).complete(changed.id,changed.alarmKey)
        assertEquals(TaskStatus.COMPLETED,db.dao().task(id)?.status)
        assertTrue(nm.allNotifications.isEmpty())
    }

    @Test fun weightPrivacyAndInexactFallback() = runBlocking {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        alerts.choose(true)
        add(weight=true)
        engine().reconcile()
        val next=db.reminders().nextAlarm().first()!!
        assertEquals("INEXACT",next.alarmMode)
        engine(600).fire(next.id,next.alarmKey!!)
        val n=nm.allNotifications.single()
        assertEquals("记录体重",n.extras.getString(Notification.EXTRA_TITLE))
        assertFalse(n.extras.getString(Notification.EXTRA_TEXT)!!.contains("68.2"))
        assertEquals("立即记录",n.actions.first().title)
        assertNotEquals(n.contentIntent, n.actions.first().actionIntent)
        assertEquals("app.qingji.OPEN",Shadows.shadowOf(n.contentIntent).savedIntent.action)
        assertEquals("app.qingji.WEIGH",Shadows.shadowOf(n.actions.first().actionIntent).savedIntent.action)
        alerts.choose(false)
        assertTrue(nm.allNotifications.isEmpty())
    }

    @Test fun fallbackTimerReplacementAndStaleStop() = runBlocking {
        val task=db.dao().task(add())!!
        val until=System.currentTimeMillis()+900_000L
        val a=alerts.startTimer(task,until)
        val b=alerts.startTimer(task,until+1)
        assertFalse(a.requested)
        alerts.stopTimer(a.token)
        assertEquals(b,alerts.clock.value)
        val notice=nm.allNotifications.single()
        assertEquals(Notification.CATEGORY_STATUS,notice.category)
        assertTrue(notice.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notice.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertTrue(notice.timeoutAfter in 1..900_001L)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertNull(alerts.notices.getNotificationChannel(TaskAlerts.TIMER).sound)
        val fresh=TaskAlerts(app,db)
        fresh.syncTimer()
        assertEquals(b,fresh.clock.value)
        fresh.stopTimer(b.token)
        assertTrue(nm.allNotifications.isEmpty())
    }

    @Test @Config(sdk=[36],shadows=[PromotingManager::class])
    fun android16NativeLiveUpdate() = runBlocking {
        val task=db.dao().task(add())!!
        val timer=alerts.startTimer(task,System.currentTimeMillis()+900_000L)
        val n=nm.allNotifications.single()
        assertTrue(timer.requested)
        assertFalse(timer.promoted)
        assertTrue(NotificationCompat.isRequestPromotedOngoing(n))
        assertTrue(n.hasPromotableCharacteristics())
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertFalse(n.extras.keySet().any { it.startsWith("miui.") })
        assertNull(n.fullScreenIntent)
        assertNull(n.contentView)
        assertNull(n.headsUpContentView)
        assertNull(n.bigContentView)
        alerts.syncTimer()
        assertFalse(alerts.clock.value!!.promoted)
        n.flags = n.flags or Notification.FLAG_PROMOTED_ONGOING
        alerts.syncTimer()
        assertTrue(alerts.clock.value!!.promoted)
        alerts.stopTimer()
    }

    @Test fun interruptedDeliveryIsNotRepostedByAnotherProcessInstance() = runBlocking {
        alerts.choose(true)
        val task = db.dao().task(add())!!
        engine().reconcile()
        val due = requireNotNull(db.reminders().nextAlarm().first())
        val token = requireNotNull(due.alarmKey)
        alerts.show(due,task,token)
        assertEquals(1,nm.allNotifications.size)
        alerts.dismiss(due.id)
        val recreated = TaskAlerts(app,db)
        recreated.migrate()
        recreated.show(due,task,token)
        assertTrue(nm.allNotifications.isEmpty())
    }

    @Test fun activatedDeviceDoesNotInheritBackupOptIn() = runBlocking {
        alerts.choose(true)
        add(repeat=true)
        engine().reconcile()
        assertTrue(alarms.scheduledAlarms.isNotEmpty())
        val backup = BackupRepository(db)
        val file = BackupFormat.decode(backup.export("simulated"))
        alerts.choose(false)
        engine().reconcile(scanAll=true)
        backup.apply(file,backup.preview(file,RestoreMode.REPLACE),emptyMap())
        alerts.choose(true)
        engine().reconcile(force=true,recovery=true)
        assertNull(db.reminders().nextAlarm().first())
        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertTrue(nm.allNotifications.isEmpty())
    }

    @Test fun lateAlarmAndPermissionLossDoNotReplay() = runBlocking {
        alerts.choose(true)
        add()
        engine().reconcile()
        val next=db.reminders().nextAlarm().first()!!
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        engine(600).fire(next.id,next.alarmKey!!)
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        engine(601).reconcile(force=true,recovery=true)
        assertTrue(nm.allNotifications.isEmpty())
        assertNull(db.reminders().nextAlarm().first())
    }

    @Test @Config(sdk=[36],shadows=[PromotingManager::class])
    fun dueAndSnoozeShareOneLiveNotification() = runBlocking {
        alerts.choose(true)
        val id = add()
        engine().reconcile()
        val row = db.reminders().nextAlarm().first()!!
        engine(600).fire(row.id,row.alarmKey!!)
        fun checkLive(timer:Boolean) {
            val n=nm.allNotifications.single()
            assertTrue(NotificationCompat.isRequestPromotedOngoing(n))
            assertTrue(n.hasPromotableCharacteristics())
            val open = Shadows.shadowOf(n.contentIntent).savedIntent
            assertEquals("app.qingji.OPEN",open.action)
            assertEquals(id,open.getStringExtra("task"))
            assertNull(n.fullScreenIntent)
            assertEquals(timer,n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
            assertFalse(n.extras.keySet().any { it.startsWith("miui.") })
            assertEquals("完成",n.actions.first().title)
        }
        checkLive(false)
        engine(600).snooze(row.id,row.alarmKey)
        engine(600).reconcile()
        val next = db.reminders().nextAlarm().first()!!
        checkLive(true)
        engine(601).complete(row.id,row.alarmKey)
        checkLive(true)
        engine(610).fire(next.id,next.alarmKey!!)
        checkLive(false)
        engine(610).complete(next.id,next.alarmKey)
        assertTrue(nm.allNotifications.isEmpty())
        assertEquals(TaskStatus.COMPLETED,db.dao().task(id)?.status)
    }

    @Test fun queuedMissedAlertIsSilentAndOnlyShownOnce() = runBlocking {
        alerts.choose(true)
        add()
        engine().reconcile()
        val row=db.reminders().nextAlarm().first()!!
        engine(616).reconcile(scanAll=true,recovery=true)
        engine(616).fire(row.id,row.alarmKey!!)
        engine(616).fire(row.id,row.alarmKey)
        val n=nm.allNotifications.single()
        assertEquals("已错过提醒",n.extras.getString(Notification.EXTRA_TEXT))
        assertNull(n.sound)
        assertFalse(NotificationCompat.isRequestPromotedOngoing(n))
        assertEquals("MISSED",db.reminders().get(row.id)!!.state)
    }

    @Test fun explicitWakeUsesSystemAlarmOnlyWithExactPermission() = runBlocking {
        alerts.choose(true)
        alerts.setWake(true)
        val fresh=TaskAlerts(app,db)
        add()
        val e=ReminderEngine(db,fresh,clock)
        e.reconcile()
        assertEquals(AlarmManager.RTC_WAKEUP,alarms.scheduledAlarms.single().type)
        assertTrue(alarms.scheduledAlarms.single().isAllowWhileIdle)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        e.reconcile(scanAll=true)
        assertEquals(AlarmManager.RTC,alarms.scheduledAlarms.single().type)
        assertEquals("INEXACT",db.reminders().nextAlarm().first()!!.alarmMode)
    }

    @Test fun remindersAtSameMinuteAreIndependentAndHistoryIsPrivate() = runBlocking {
        alerts.choose(true)
        val first = add()
        val second = add()
        engine().reconcile()
        val a = db.reminders().forTask(first).single()
        val b = db.reminders().forTask(second).single()
        engine(600).fire(a.id,a.alarmKey!!,a.resolvedAt)
        engine(600).fire(a.id,a.alarmKey)
        engine(600).fire(b.id,b.alarmKey!!)
        assertEquals(2, nm.allNotifications.size)
        assertEquals(2, alerts.history.value.size)
        engine(600).snooze(a.id,a.alarmKey)
        engine(600).complete(b.id,b.alarmKey)
        assertTrue(nm.allNotifications.single().extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        val repo=TaskRepository(db,clock)
        repo.trash(first,db.dao().task(first)!!.revision)
        engine(601).reconcile()
        assertTrue(nm.allNotifications.isEmpty())
        repeat(25) { alerts.trace(a, a.resolvedAt, "BLOCKED") }
        val saved=TaskAlerts(app,db).history.value
        assertEquals(20,saved.size)
        assertTrue(saved.all { it.contains("权限阻止") && !it.contains(first) && !it.contains("私人任务") && !it.contains("68.2") })
    }

    @Test fun refreshOnBootAndToggleRebuildOnlyFutureArmedAlarms() = runBlocking {
        alerts.choose(true)
        add()
        engine().reconcile()
        val row=db.reminders().nextAlarm().first()!!
        alerts.cancel(row, row.alarmKey!!)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        engine().reconcile(force=true,recovery=true)
        assertEquals(AlarmManager.RTC,alarms.scheduledAlarms.single().type)
        alerts.setWake(true)
        engine().reconcile(scanAll=true,recovery=true)
        assertTrue(alarms.scheduledAlarms.single().isAllowWhileIdle)
        assertEquals("EXACT_WAKE",db.reminders().nextAlarm().first()!!.alarmMode)
        alerts.choose(false)
        engine().reconcile(scanAll=true,recovery=true)
        assertFalse(TaskAlerts(app,db).wake.value)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun delayedBroadcastMarksMissedAndCancelsOnCompletion() = runBlocking {
        alerts.choose(true)
        val id=add()
        engine().reconcile()
        val row=db.reminders().nextAlarm().first()!!
        engine(620).fire(row.id,row.alarmKey!!,row.resolvedAt!!+1200000)
        assertEquals("已错过提醒",nm.allNotifications.single().extras.getString(Notification.EXTRA_TEXT))
        engine(621).reconcile(scanAll=true,recovery=true)
        TaskRepository(db,clock).setStatus(id,db.dao().task(id)!!.revision,TaskStatus.COMPLETED)
        engine(622).reconcile(scanAll=true)
        assertTrue(nm.allNotifications.isEmpty())
    }
    @Test fun cancelOnlyThisOccurrenceAndIgnoreStaleTap() = runBlocking {
        alerts.choose(true)
        val task=add(true)
        engine().reconcile()
        val first=db.reminders().nextAlarm().first()!!
        val due=engine(600)
        due.fire(first.id,first.alarmKey!!)
        val notice=nm.allNotifications.single()
        val intent=Shadows.shadowOf(notice.actions[1].actionIntent).savedIntent
        assertEquals("CANCEL",intent.action)
        due.snooze(first.id,first.alarmKey)
        due.cancelOccurrence(first.id,first.alarmKey)
        val later=db.reminders().nextAlarm().first()!!
        assertEquals("取消",nm.allNotifications.single().actions[1].title)
        due.cancelOccurrence(first.id,later.alarmKey!!)
        due.reconcile(force=true,recovery=true)
        engine(610).fire(later.id,later.alarmKey)
        assertEquals(TaskStatus.OPEN,db.dao().task(task)?.status)
        assertTrue(nm.allNotifications.isEmpty())
        assertNotEquals(task,db.reminders().nextAlarm().first()!!.taskId)
    }

    @Test fun parentCannotBypassBranchesViaNotification() = runBlocking {
        alerts.choose(true)
        val task=Journal(db).schedule(null,"工作","",false,day,time,null,1,emptySet(),alerts.session.value,
            Plan(branches=listOf(BranchDraft("未完成"))))
        engine().reconcile()
        val first=db.reminders().nextAlarm().first()!!
        val due=engine(600)
        due.fire(first.id,first.alarmKey!!)
        assertEquals("查看子任务",nm.allNotifications.single().actions.first().title)
        due.complete(first.id,first.alarmKey)
        assertEquals(TaskStatus.OPEN,db.dao().task(task)?.status)
        due.cancelOccurrence(first.id,first.alarmKey)
        due.reconcile(scanAll=true)
        assertTrue(nm.allNotifications.isEmpty())
        assertEquals(TaskStatus.OPEN,db.dao().task(task)?.status)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }
    @Test fun backgroundChecksOpenOnlySystemSettings() {
        val shadow=Shadows.shadowOf(app)
        alerts.backgroundSettings()
        val details=shadow.nextStartedActivity
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,details.action)
        assertEquals("package:${app.packageName}",details.dataString)
        alerts.backgroundSettings(batteryList=true)
        assertEquals(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,shadow.nextStartedActivity.action)
        assertNull(alerts.session.value)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }
}
