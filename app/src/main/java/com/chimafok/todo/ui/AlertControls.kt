package com.chimafok.todo.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.*
import androidx.lifecycle.repeatOnLifecycle
import com.chimafok.todo.data.Entry
import com.chimafok.todo.data.ReminderEntity
import com.chimafok.todo.reminders.*
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun alarmLabel(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("M月d日 HH:mm",Locale.CHINA))

/** No timer continues in the background. The OS alarm and foreground use the same revision check. */
@Composable
internal fun ForegroundAlerts(epoch:Int,snack:SnackbarHostState) {
    val runtime = ReminderRuntime
    val next by remember { runtime.database.reminders().nextAlarm() }.collectAsStateWithLifecycle(null)
    val live by runtime.alerts.clock.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            runtime.alerts.posted.collect { title ->
                snack.currentSnackbarData?.dismiss()
                snack.showSnackbar("到点了 · $title")
            }
        }
    }
    LaunchedEffect(next,epoch,lifecycle) {
        val row = next ?: return@LaunchedEffect
        val at = row.resolvedAt ?: return@LaunchedEffect
        val key = row.alarmKey ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay((at - System.currentTimeMillis()).coerceAtLeast(0))
            if (System.currentTimeMillis() >= at) runtime.dispatch(android.content.Intent("DUE")
                .putExtra("id",row.id).putExtra("key",key))
        }
    }
    LaunchedEffect(live?.token,epoch,lifecycle) {
        val timer = live?.takeIf { it.paused==0L } ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Promotion may happen asynchronously. Read the actual flag, never infer it from posting.
            for (wait in listOf(1200L,3500L)) {
                delay(wait)
                runCatching { runtime.alerts.syncTimer() }
            }
            if(timer.mode!=FocusMode.STOPWATCH) {
                delay((timer.until-System.currentTimeMillis()).coerceAtLeast(0))
                runtime.alerts.stopTimer(timer.token)
            }
        }
    }
}

@Composable
internal fun NotificationAccess(channel:String,epoch:Int,content:@Composable () -> Unit) {
    val app = LocalContext.current
    val alerts = ReminderRuntime.alerts
    var refused by rememberSaveable { mutableStateOf(false) }
    var changed by remember { mutableIntStateOf(0) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        refused = !it
        changed++
    }
    val allowed = remember(epoch,changed) { alerts.enabled(channel) }
    if (allowed) content() else {
        Pill(if (refused) "打开系统设置" else "允许通知",true) {
            if (!refused && Build.VERSION.SDK_INT >= 33 &&
                app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                request.launch(Manifest.permission.POST_NOTIFICATIONS)
            else alerts.settings(channel)
        }
    }
}

@Composable
private fun AlertLine(title:String,value:String,highlight:Boolean=false,click:()->Unit) {
    Row(Modifier.fillMaxWidth().tap(action=click).heightIn(min=50.dp).padding(horizontal=16.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Text(title,Modifier.weight(1f),fontSize=16.sp)
        AnimatedContent(value,label="alertSetting") {
            Text(it,color=if (highlight) Lime else Muted,fontSize=15.sp)
        }
    }
}

@Composable
internal fun AlertSettings(vm:TodoViewModel) {
    val alerts = ReminderRuntime.alerts
    val session by alerts.session.collectAsStateWithLifecycle()
    val timer by alerts.clock.collectAsStateWithLifecycle()
    val wake by alerts.wake.collectAsStateWithLifecycle()
    val history by alerts.history.collectAsStateWithLifecycle()
    val next by remember { ReminderRuntime.database.reminders().nextAlarm() }.collectAsStateWithLifecycle(null)
    val failed by ReminderRuntime.failed.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var showLog by rememberSaveable { mutableStateOf(false) }
    val epoch = vm.foregroundEpoch
    val exact = remember(epoch,session) { alerts.exactAllowed() }
    val live = remember(epoch,session) { alerts.canPromote() }
    fun change(action:suspend ()->Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { action(); error = false }
            catch (e:CancellationException) { throw e }
            catch (_:Exception) { error = true }
            finally { busy = false }
        }
    }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text("到点提醒",Modifier.weight(1f),fontSize=22.sp,fontWeight=FontWeight.SemiBold)
        if (session!=null || timer!=null) Pill("全部停止") { change { ReminderRuntime.choose(false) } }
    }
    NotificationAccess(TaskAlerts.DUE,epoch) {
        if (session==null) {
            Pill("开启到点提醒",true,Modifier.fillMaxWidth()) { change { ReminderRuntime.choose(true) } }
        } else {
            Column(Modifier.fillMaxWidth().background(Subtle,Soft).padding(vertical=4.dp)) {
                AlertLine("声音与通知","已允许  ›",true) { alerts.settings(TaskAlerts.DUE) }
                if (Build.VERSION.SDK_INT >= 31) {
                    AlertLine("精确闹钟",if (exact) "已允许  ›" else "去允许  ›",exact) { alerts.settings(exact=true) }
                }
                Row(Modifier.fillMaxWidth().tap {
                    if (!exact && !wake) alerts.settings(exact=true)
                    else change { ReminderRuntime.setWake(!wake) }
                }.padding(horizontal=16.dp).heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("息屏准时提醒",Modifier.weight(1f),fontSize=16.sp)
                    Switch(checked=wake && exact,onCheckedChange=null,enabled=exact || wake)
                }
                AnimatedVisibility(wake && exact) {
                    val restricted = remember(epoch) { alerts.backgroundRestricted() }
                    val saving = remember(epoch) { alerts.powerSaving() }
                    val exempt = remember(epoch) { alerts.batteryExempt() }
                    Column {
                        AlertLine("后台与省电策略",when {
                            restricted -> "后台受限  ›"
                            saving -> "省电中  ›"
                            else -> "去检查  ›"
                        }) { alerts.backgroundSettings() }
                        AlertLine("电池优化", if (exempt) "已豁免  ›" else "去检查  ›",exempt) {
                            alerts.backgroundSettings(batteryList=true)
                        }
                    }
                }
                if (Build.VERSION.SDK_INT >= 36) {
                    AlertLine("实时动态",if (live) "已允许  ›" else "去设置  ›",live) { alerts.settings(live=true) }
                }
            }
            val status = next?.resolvedAt?.let { "下一次 · ${alarmLabel(it)}" } ?: "暂无待触发的提醒"
            Text(status + when {
                !exact || next?.alarmMode=="INEXACT" -> " · 可能延后"
                !wake -> " · 休眠可能延后"
                else -> ""
            },color=Muted,fontSize=15.sp)
        }
    }
    if (failed || error) Text("提醒同步失败，请检查权限",color=MaterialTheme.colorScheme.error)
    Column(Modifier.fillMaxWidth().background(Subtle,Soft)) {
        AlertLine("提醒记录",if (showLog) "收起" else "${history.size}  ›") { showLog=!showLog }
        AnimatedVisibility(showLog) {
            Column(Modifier.padding(start=16.dp,end=16.dp,bottom=14.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if (history.isEmpty()) Text("暂无提醒记录",color=Muted)
                history.forEach { line ->
                    Column {
                        Text(line.substringBefore(" | "),fontSize=15.sp)
                        Text(line.substringAfter(" | "),color=Muted,fontSize=14.sp)
                    }
                }
            }
        }
    }
    HorizontalDivider(color=Subtle)
    Text("专注倒计时",fontSize=21.sp,fontWeight=FontWeight.SemiBold)
    Text("点待办「⋮」开始倒计时",color=Muted)
    if (session==null && Build.VERSION.SDK_INT >= 36) {
        Pill(if (live) "实时动态 · 已允许" else "实时动态设置") { alerts.settings(live=true) }
    }
}

@Composable
internal fun TimerEditor(entry:Entry,epoch:Int,busy:Boolean,start:(Long)->Unit) {
    val alerts = ReminderRuntime.alerts
    val timer by alerts.clock.collectAsStateWithLifecycle()
    val task = entry.task
    var minutes by rememberSaveable { mutableIntStateOf(25) }
    val deadline = task.dueDate?.let { d -> task.dueTime?.let { d.atTime(it)
        .atZone(task.zoneId?.let(ZoneId::of) ?: ZoneId.systemDefault()).toInstant().toEpochMilli() } }
    val untilDue = deadline != null && deadline-System.currentTimeMillis() in 1000L..86_400_000L
    Text(task.title,maxLines=2,overflow=TextOverflow.Ellipsis,fontSize=22.sp,fontWeight=FontWeight.SemiBold)
    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        for (m in listOf(15,25,45)) Pill("$m 分",minutes==m) { minutes=m }
        if (untilDue) Pill("至 ${task.dueTime}",minutes==0) { minutes=0 }
    }
    if (minutes==0 && !untilDue) LaunchedEffect(Unit) { minutes=25 }
    Text("静音计时 · 到时自动结束",color=Muted)
    NotificationAccess(TaskAlerts.TIMER,epoch) {
        if (Build.VERSION.SDK_INT >= 36 && !alerts.canPromote()) {
            Pill("允许实时动态") { alerts.settings(live=true) }
        }
        if(timer!=null) Text("已有计时，请先结束",color=Muted)
        else Pill("开始倒计时",true,Modifier.fillMaxWidth()) {
            if (!busy) start(if (minutes==0 && deadline!=null) deadline else System.currentTimeMillis()+minutes*60_000L)
        }
    }
}

@Composable
internal fun CountdownBar(entries:List<Entry>,open:()->Unit={}) {
    val alerts = ReminderRuntime.alerts
    val timer by alerts.clock.collectAsStateWithLifecycle()
    val session by alerts.session.collectAsStateWithLifecycle()
    AnimatedContent(timer?.token, label="session") { token ->
        val live = timer
        if (token == null || live == null) {
            if (session==null) Text("提醒已暂停",color=Muted,fontSize=15.sp,modifier=Modifier.padding(top=6.dp))
            else Spacer(Modifier.height(4.dp))
        } else {
            val lifecycle=LocalLifecycleOwner.current.lifecycle
            val watch=live.mode==FocusMode.STOPWATCH
            fun read()=if(watch) live.elapsed()/1000 else (live.left()+999)/1000
            val seconds by produceState(read(),live.token,lifecycle) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while(isActive) {
                        value=read()
                        if((!watch && value==0L) || live.paused>0) break
                        delay(1000)
                    }
                }
            }
            val name = entries.firstOrNull { it.task.id == live.taskId }?.task?.title ?: "专注中"
            Row(Modifier.fillMaxWidth().padding(top=12.dp).clip(Soft).background(Panel).tap(action=open).padding(16.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    Text(name,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=17.sp)
                    Rolling(clockDigits(seconds),size=28,color=Lime)
                    Text(when {
                        live.paused>0 -> "已暂停"
                        live.mode==FocusMode.BREAK -> "休息中"
                        live.mode==FocusMode.STOPWATCH -> "正计时"
                        live.mode==FocusMode.POMODORO -> "番茄 · 第 ${live.round} 轮"
                        live.local -> "应用内计时"
                        live.promoted -> "系统已提升显示"
                        live.requested -> "已请求实时动态"
                        else -> "普通计时通知"
                    },color=Muted,fontSize=15.sp)
                }
                Pill("结束") { alerts.stopTimer(live.token) }
            }
        }
    }
}
