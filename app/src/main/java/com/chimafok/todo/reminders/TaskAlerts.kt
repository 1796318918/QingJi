package com.chimafok.todo.reminders

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.chimafok.todo.MainActivity
import com.chimafok.todo.R
import com.chimafok.todo.data.*
import com.chimafok.todo.domain.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Two independent system channels. No custom RemoteViews, overlays or OEM extras. */
class TaskAlerts(private val app: Context, private val db: TodoDatabase) : ReminderGateway {
    companion object {
        const val DUE = "qingji.due"
        const val TIMER = "qingji.countdown"
        const val TIMER_ID = 4602
        const val DUE_ID = 4601
        private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    }
    private val prefs = app.getSharedPreferences("local_alert_choice", Context.MODE_PRIVATE)
    val session = MutableStateFlow(prefs.getString("session", null))
    val clock = MutableStateFlow<Countdown?>(null)
    val posted = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity=8)
    val notices get() = app.getSystemService(NotificationManager::class.java)
    private val alarms get() = app.getSystemService(AlarmManager::class.java)

    // Before the first opt-in only. Never clear a new alarm on process recreation.
    fun migrate() {
        if (prefs.getBoolean("retired",false)) return
        AndroidReminderGateway(app).clearLegacyWork()
        check(prefs.edit().putBoolean("retired",true).commit())
    }

    fun allowed() = (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED) && notices.areNotificationsEnabled()
    fun enabled(channel: String) = allowed() && notices.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
    override fun notificationsAllowed() = session.value != null && enabled(DUE)
    override fun exactAllowed() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    private val power get() = app.getSystemService(android.os.PowerManager::class.java)
    fun batteryExempt() = power.isIgnoringBatteryOptimizations(app.packageName)
    fun backgroundRestricted() = Build.VERSION.SDK_INT >= 28 &&
        app.getSystemService(ActivityManager::class.java).isBackgroundRestricted
    fun powerSaving() = power.isPowerSaveMode

    fun backgroundSettings(batteryList:Boolean=false) {
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${app.packageName}"))
        val candidates = if (batteryList)
            listOf(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),details)
        else listOf(details)
        for (target in candidates + Intent(Settings.ACTION_SETTINGS)) {
            if (runCatching { app.startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }
    }

    val wake = MutableStateFlow(prefs.getBoolean("wake",false))

    fun setWake(enabled:Boolean) {
        check(!enabled || (notificationsAllowed() && exactAllowed()))
        check(prefs.edit().putBoolean("wake",enabled).commit())
        wake.value = enabled
    }

    override fun alarmMode() = when {
        !exactAllowed() -> "INEXACT"
        wake.value -> "EXACT_WAKE"
        else -> "EXACT"
    }

    fun choose(enabled: Boolean) {
        if (enabled) {
            ensureChannel(DUE)
            check(enabled(DUE)) { "请允许待办通知" }
        }
        val value = if (enabled) session.value ?: UUID.randomUUID().toString() else null
        check(prefs.edit().putString("session",value).commit())
        session.value = value
        if (!enabled) {
            setWake(false)
            if (Build.VERSION.SDK_INT >= 34) runCatching { alarms.cancelAll() }
            runCatching { notices.activeNotifications.filter { it.id == DUE_ID }.forEach { notices.cancel(it.tag,it.id) } }
        }
    }

    override suspend fun accepts(reminder: ReminderEntity): Boolean {
        val prefix = (session.value ?: return false) + "/"
        if (reminder.id.startsWith(prefix)) return true
        val sid = db.dao().occurrence(reminder.taskId)?.seriesId ?: return false
        return db.reminders().templatesFor(sid).any {
            it.enabled && it.id.startsWith(prefix) && occurrenceReminderId(reminder.taskId,it.id) == reminder.id
        }
    }

    private fun ensureChannel(id: String) {
        if (notices.getNotificationChannel(id) != null) return
        val timer = id == TIMER
        notices.createNotificationChannel(NotificationChannel(id, if (timer) "专注倒计时" else "待办到点",
            if (timer) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_HIGH).apply {
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            if (timer) { setSound(null,null); enableVibration(false); setShowBadge(false) } else enableVibration(true)
        })
    }

    private fun action(name: String, id: String, key: String) =
        Intent(app,TaskAlertReceiver::class.java).setAction(name)
            // Urgent delivery in the broadcast queue only. No screen or launch flags.
            .apply { if (name == "DUE") addFlags(Intent.FLAG_RECEIVER_FOREGROUND) }
            .setData(Uri.Builder().scheme("qingji").authority(app.packageName).appendPath(name).appendPath(id).appendPath(key).build())
            .putExtra("id",id).putExtra("key",key)
    private fun broadcast(name: String,id: String,key: String) =
        PendingIntent.getBroadcast(app,0,action(name,id,key),FLAGS)
    private fun open(task: TaskEntity, weigh:Boolean = false) = PendingIntent.getActivity(app,0,
        Intent(app, MainActivity::class.java).setAction(if (weigh) "app.qingji.WEIGH" else "app.qingji.OPEN")
            .setData(Uri.Builder().scheme("qingji").authority(app.packageName).appendPath("open")
                .appendPath(task.id).appendPath(task.revision.toString()).build())
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra("task",task.id).putExtra("revision",task.revision), FLAGS)

    override fun schedule(reminder: ReminderEntity,key:String,triggerAt:Long): String {
        val op = broadcast("DUE",reminder.id,key)
        // Only opt-in exact reminders may wake the CPU. No display or keyguard API.
        if (exactAllowed()) try {
            if (wake.value) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,triggerAt,op)
                return "EXACT_WAKE"
            }
            alarms.setExact(AlarmManager.RTC,triggerAt,op)
            return "EXACT"
        } catch (_: SecurityException) { /* User may have just revoked precise timing. */ }
        alarms.set(AlarmManager.RTC,triggerAt,op)
        return "INEXACT"
    }
    override fun cancel(reminder: ReminderEntity,key:String) = cancelRemoved(reminder.taskId,reminder.id,key)
    override fun cancelRemoved(taskId:String,reminderId:String,key:String) {
        val pending = PendingIntent.getBroadcast(app,0,action("DUE",reminderId,key),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) ?: return
        alarms.cancel(pending)
        pending.cancel()
    }
    override fun dismiss(reminderId:String) { notices.cancel(reminderId,DUE_ID) }

    private fun base(channel: String, task: TaskEntity) = NotificationCompat.Builder(app,channel)
        .setSmallIcon(R.drawable.ic_notification).setContentIntent(open(task)).setLocalOnly(true)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setOnlyAlertOnce(true)
        .setContentTitle(if (task.taskKind == "WEIGHT") "记录体重" else task.title.take(100))

    // Reuse the platform eligibility check for the active task and its snooze.
    // Only the selected candidate is posted. A plain reminder stays actionable.
    private fun liveCandidate(build:(Boolean,Boolean)->Notification):Notification {
        if (canPromote()) {
            try {
                val plain = build(true,false)
                if (NotificationCompat.hasPromotableCharacteristics(plain)) return plain
                if (Build.VERSION.SDK_INT == 36) {
                    val tinted = build(true,true)
                    if (NotificationCompat.hasPromotableCharacteristics(tinted)) return tinted
                }
            } catch (_: RuntimeException) { /* fall back to a standard notification */ }
        }
        return build(false,false)
    }

    private fun postTask(row:ReminderEntity, task:TaskEntity, key:String, countdown:Boolean,group:Boolean=false) {
        val weight = task.taskKind == "WEIGHT"
        val at = requireNotNull(row.resolvedAt)
        fun build(live:Boolean,tint:Boolean):Notification {
            val b = base(DUE,task)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setColorized(tint).setOngoing(live || countdown)
                .setRequestPromotedOngoing(live)
                .setShortCriticalText(if (countdown) "稍后" else "待处理")
                .setContentText(if (countdown) "稍后提醒" else "待办时间到了")
                .setOnlyAlertOnce(countdown)
                .setTimeoutAfter(if(countdown) (at-System.currentTimeMillis()).coerceAtLeast(1000L) else 600_000L)
            when {
                weight -> b.addAction(0,"立即记录",open(task,weigh=true))
                group -> b.addAction(0,"查看子任务",open(task))
                else -> b.addAction(0,"完成",broadcast("DONE",row.id,key))
            }
            if (countdown) {
                b.setSilent(true).setWhen(at).setShowWhen(true)
                    .setUsesChronometer(true).setChronometerCountDown(true)
            }
            b.addAction(0,"取消",broadcast("CANCEL",row.id,key))
            val more=Intent(app,DelayActivity::class.java)
                .setData(action("DELAY",row.id,key).data)
                .putExtra("id",row.id).putExtra("key",key)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            b.addAction(0,"⋯",PendingIntent.getActivity(app,0,more,FLAGS))
            return b.build()
        }
        val notice = liveCandidate(::build)
        try {
            notices.notify(row.id,DUE_ID,notice)
        } catch (e:RuntimeException) {
            if (!NotificationCompat.isRequestPromotedOngoing(notice)) throw e
            notices.notify(row.id,DUE_ID,build(false,false))
        }
    }

    @Synchronized override fun waiting(reminder:ReminderEntity,task:TaskEntity,key:String) {
        postTask(reminder,task,key,true)
    }

    @Synchronized override fun missed(reminder:ReminderEntity,task:TaskEntity,key:String) {
        val notice = base(DUE,task).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentText("已错过提醒").setWhen(requireNotNull(reminder.resolvedAt))
            .setSilent(true).setAutoCancel(true).addAction(0,"取消",broadcast("CANCEL",reminder.id,key)).build()
        notices.notify(reminder.id,DUE_ID,notice)
    }

    override fun show(reminder:ReminderEntity,task:TaskEntity,key:String) =
        present(reminder,task,key,countdown=false,group=false)

    @Synchronized override fun present(reminder:ReminderEntity,task:TaskEntity,key:String,countdown:Boolean,group:Boolean) {
        if (countdown) return postTask(reminder,task,key,true,group)
        check(notificationsAllowed())
        ensureChannel(DUE)
        // Prevent a process restart between notify() and the Room commit replaying sound.
        val fingerprint = UUID.nameUUIDFromBytes("${reminder.id}/$key".toByteArray()).toString()
        val recent = prefs.getString("sent","").orEmpty().split(',').filter(String::isNotEmpty)
        if (fingerprint in recent) return
        check(prefs.edit().putString("sent",(recent.takeLast(31)+fingerprint).joinToString(",")).commit())
        try {
            postTask(reminder,task,key,false,group)
        } catch (error:RuntimeException) {
            prefs.edit().putString("sent",recent.joinToString(",")).commit()
            throw error
        }
        posted.tryEmit(if (task.taskKind == "WEIGHT") "记录体重" else task.title.take(36))
    }

    // Private, bounded diagnostic timeline. No task IDs, labels or other task data.
    val history = MutableStateFlow(prefs.getString("history","").orEmpty().lines().filter(String::isNotBlank))
    override fun trace(reminder: ReminderEntity, receivedAt: Long?, result:String) {
        val fmt = DateTimeFormatter.ofPattern("HH:mm:ss", java.util.Locale.ROOT).withZone(ZoneId.systemDefault())
        fun time(value:Long) = fmt.format(Instant.ofEpochMilli(value))
        val at = reminder.resolvedAt ?: return
        val now = System.currentTimeMillis()
        val source = when {
            receivedAt != null -> "广播 ${time(receivedAt)}"
            result == "BLOCKED" -> "权限检查"
            result == "MISSED" -> "逾期检查"
            now - at > 1000 -> "前台补发"
            else -> "前台"
        }
        val status = when(result) {
            "BLOCKED" -> "权限阻止"
            "MISSED" -> "静默提交"
            "ERROR" -> "提交失败"
            else -> "已提交"
        }
        val lag = ((receivedAt ?: now) - at) / 1000
        val delay = if (lag > 0) " · 延后 ${lag}秒" else ""
        val mode = when(reminder.alarmMode) {
            "EXACT_WAKE" -> "息屏精确"
            "EXACT" -> "精确"
            else -> "普通"
        }
        val date = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
        val environment = if (receivedAt == null || lag < 5) "" else runCatching {
            when {
                backgroundRestricted() -> " · 后台受限"
                power.isDeviceIdleMode -> " · 休眠"
                powerSaving() -> " · 省电"
                !power.isInteractive -> " · 息屏"
                else -> ""
            }
        }.getOrDefault("")
        val line = "${date.monthValue}/${date.dayOfMonth} ${time(at)} · $mode$delay | $source · $status ${time(now)}$environment"
        history.value = listOf(line) + history.value.take(19)
        prefs.edit().putString("history",history.value.joinToString("\n")).apply()
    }

    data class Countdown(val taskId:String,val revision:Long,val until:Long,val token:String,
                         val requested:Boolean,val promoted:Boolean,
                         val duration:Long=0L,val paused:Long=0L,val local:Boolean=false,
                         val sessionId:String=token,val mode:FocusMode=FocusMode.COUNTDOWN,val round:Int=1,
                         val start:Long=System.currentTimeMillis(),val slices:List<Pair<Long,Long>> = emptyList()) {
        fun left(now:Long=System.currentTimeMillis())=if(paused>0) paused else (until-now).coerceAtLeast(0L)
        private fun active(now:Long)=if(paused>0 || start==0L) 0L else (minOf(now,until)-start).coerceAtLeast(0)
        fun elapsed(now:Long=System.currentTimeMillis())=slices.sumOf { it.second-it.first }+active(now)
        fun seal(now:Long):Countdown {
            val active=active(now)
            return copy(start=0,slices=if(active>0) slices+(start to start+active) else slices)
        }
        val breakMinutes get()=if(round%4==0) 15 else 5
    }

    val finished=MutableStateFlow<Countdown?>(null)
    private val writer=CoroutineScope(Dispatchers.IO+SupervisorJob())
    private val saving=Mutex()

    // Keep the running snapshot outside backups. A terminal transition replaces it with
    // an outbox entry in the same edit. Retrying the Room upsert uses the same session id.
    private fun saveActive(timer:Countdown) {
        prefs.edit().putString("focus",timer.runningJson()).apply()
        finished.value=null
        clock.value=timer
        if(timer.local) runCatching { notices.cancel(TIMER_ID) }
    }

    suspend fun flushFocus()=withContext(Dispatchers.IO) {
        saving.withLock {
            for((key,value) in prefs.all) if(key.startsWith("focus.pending.") && value is String) {
                db.extras().put(Extra("focus",key.removePrefix("focus.pending."),value))
                prefs.edit().remove(key).apply()
            }
        }
    }

    private fun retryFocus() {
        writer.launch { runCatching { flushFocus() } }
    }

    @Synchronized fun pauseTimer(token:String) {
        val live=clock.value?.takeIf { it.token==token && it.paused==0L } ?: return
        val now=System.currentTimeMillis()
        val left=if(live.mode==FocusMode.STOPWATCH) 1L else live.left(now)
        if(live.mode!=FocusMode.STOPWATCH && left<1000) return stopTimer(token)
        saveActive(live.seal(now).copy(token=UUID.randomUUID().toString(),paused=left,local=true,promoted=false,requested=false))
    }

    fun canPromote() = Build.VERSION.SDK_INT >= 36 && runCatching { notices.canPostPromotedNotifications() }.getOrDefault(false)

    /** User-started sessions only. Android runs the chronometer without wakeups. */
    @Synchronized fun startTimer(task:TaskEntity,until:Long,total:Long=0L,
                                 mode:FocusMode=FocusMode.COUNTDOWN,round:Int=1,resumeToken:String?=null,
                                 replace:Boolean=true):Countdown {
        val old=clock.value
        check(replace || resumeToken!=null || old==null || old.left()==0L) { "已有计时，请先结束" }
        val previous=if(resumeToken==null) null else requireNotNull(old?.takeIf {
            it.token==resumeToken && it.paused>0 && task.id==it.taskId && task.revision==it.revision && it.mode==mode
        })
        val now=System.currentTimeMillis()
        val stopwatch=mode==FocusMode.STOPWATCH
        // Durations begin here, after the task lookup. Only an absolute deadline includes that delay.
        val deadline=when {
            stopwatch -> Long.MAX_VALUE
            previous!=null -> now+previous.paused
            total>0 -> now+total
            else -> until
        }
        val remaining=deadline-now
        require((stopwatch || remaining in 1000L..86_400_000L) && task.status!=TaskStatus.COMPLETED && task.deletedAt==null)
        val token=UUID.randomUUID().toString()
        val duration=if(stopwatch) 0L else previous?.duration ?: maxOf(total,remaining)
        val next=Countdown(task.id,task.revision,deadline,token,false,false,duration,
            sessionId=previous?.sessionId ?: token,mode=mode,round=previous?.round ?: round,start=now,slices=previous?.slices.orEmpty())
        if(previous==null && old!=null) stopTimer(old.token,present=false)
        val notify=runCatching { ensureChannel(TIMER); enabled(TIMER) }.getOrDefault(false)
        if(!notify) return next.copy(local=true).also(::saveActive)
        val label=when(mode) {
            FocusMode.STOPWATCH -> "正计时"
            FocusMode.BREAK -> "休息中"
            FocusMode.POMODORO -> "番茄 · 第 ${next.round} 轮"
            else -> "专注中"
        }
        val info=if(stopwatch) label else {
            val finish=Instant.ofEpochMilli(deadline).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
            "$label · $finish 结束"
        }
        fun build(request:Boolean,tint:Boolean=false) = base(TIMER,task).setCategory(NotificationCompat.CATEGORY_STATUS)
            .setColorized(tint)
            .setContentText(info).setSilent(true).setOngoing(true)
            .setWhen(if(stopwatch) now-next.elapsed(now) else deadline)
            .setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(!stopwatch)
            .setTimeoutAfter(if(stopwatch) 0L else remaining).setShortCriticalText(if(mode==FocusMode.BREAK) "休息中" else "专注中")
            .setRequestPromotedOngoing(request)
            .setDeleteIntent(broadcast("STOP",task.id,token))
            .addAction(0,"结束",broadcast("STOP",task.id,token))
            .addExtras(android.os.Bundle().apply {
                putString("q.task",task.id); putLong("q.rev",task.revision); putString("q.token",token)
                putBoolean("q.localSnapshot",true)
                putLong("q.until",deadline); putLong("q.duration",duration); putBoolean("q.requested",request)
            }).build()
        val notification=runCatching {
            liveCandidate(::build).also { notices.notify(TIMER_ID,it) }
        }.getOrElse { return next.copy(local=true).also(::saveActive) }
        return next.copy(requested=notification.extras.getBoolean("q.requested")).also(::saveActive)
    }

    @Synchronized fun syncTimer() {
        if(prefs.all.keys.any { it.startsWith("focus.pending.") }) retryFocus()
        val raw=prefs.getString("focus",null)
        val saved=raw?.let { runCatching { readRunningClock(it) }.getOrNull() }
        val n=if(saved?.local==true) null else runCatching {
            notices.activeNotifications.firstOrNull { it.id==TIMER_ID }?.notification
        }.getOrNull()
        val promoted=n!=null && Build.VERSION.SDK_INT>=36 && n.flags and Notification.FLAG_PROMOTED_ONGOING!=0
        val e=n?.extras
        // 1.x timer with a notification but no durable snapshot.
        val live=saved?.copy(promoted=promoted && e?.getString("q.token")==saved.token)
            ?: if(e!=null && e.containsKey("q.token") && !e.getBoolean("q.localSnapshot") &&
                e.getString("q.token")!=prefs.getString("focus.legacyToken",null)) {
            Countdown(e.getString("q.task").orEmpty(),e.getLong("q.rev"),e.getLong("q.until"),
                e.getString("q.token").orEmpty(),e.getBoolean("q.requested"),promoted,
                e.getLong("q.duration",e.getLong("q.until")-System.currentTimeMillis()))
        } else null
        // Migrate once. Subsequent foreground checks must not restart the recorded slice.
        if(live!=null && (saved==null || raw?.contains("\"sessionId\"")!=true)) {
            prefs.edit().putString("focus",live.runningJson()).putString("focus.legacyToken",live.token).apply()
        }
        clock.value=live
        if(live!=null && live.left()==0L) stopTimer(live.token)
        else if(live==null && raw!=null) prefs.edit().remove("focus").apply()
    }

    @Synchronized fun stopTimer(token:String?=null,present:Boolean=token!=null) {
        if(token!=null && clock.value?.token!=token) return
        val ended=clock.value?.seal(System.currentTimeMillis())
        val change=prefs.edit().remove("focus")
        val record=ended?.takeIf { it.mode!=FocusMode.BREAK && it.slices.isNotEmpty() }
        if(record!=null) change.putString("focus.pending."+record.sessionId,record.snapshotJson().toString())
        change.apply()
        if(record!=null) retryFocus()
        runCatching { notices.cancel(TIMER_ID) }
        finished.value=if(present) ended else null
        clock.value=null
    }

    fun settings(channel:String? = null, exact:Boolean = false, live:Boolean = false) {
        val packageUri = Uri.parse("package:${app.packageName}")
        val intent = when {
            exact && Build.VERSION.SDK_INT >= 31 -> Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,packageUri)
            live && Build.VERSION.SDK_INT >= 36 -> Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
            channel != null && allowed() && notices.getNotificationChannel(channel) != null ->
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID,channel)
            else -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        }.putExtra(Settings.EXTRA_APP_PACKAGE,app.packageName)
        for (target in listOf(intent,Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,packageUri))) {
            if (runCatching { app.startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }
    }
}
