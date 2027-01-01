package com.chimafok.todo.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.withTransaction
import com.chimafok.todo.data.*
import com.chimafok.todo.data.Entry
import com.chimafok.todo.domain.TaskStatus
import com.chimafok.todo.reminders.ReminderRuntime
import kotlinx.coroutines.*
import org.json.JSONObject
import java.time.*
import kotlin.math.*

@Composable
internal fun extras(kind:String):List<Extra> {
    val rows by remember(kind) { ReminderRuntime.database.extras().watch(kind) }.collectAsStateWithLifecycle(emptyList())
    return rows
}

@Composable
internal fun PickLine(item:Entry?,minutes:Int,focus:()->Unit,locate:(String)->Unit,edit:()->Unit) {
    val live by ReminderRuntime.alerts.clock.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope()
    var starting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    AnimatedContent(if(live==null) item else null,label="next") { next ->
        if(next!=null) Row(Modifier.fillMaxWidth().clip(Soft)
            .background(Brush.horizontalGradient(listOf(Lime.copy(.145f),Lime.copy(.035f))))
            .border(1.dp,Lime.copy(.18f),Soft).padding(5.dp),verticalAlignment=Alignment.CenterVertically) {
            Text("01",Modifier.clip(CircleShape).tap("今日重点",edit).padding(11.dp),color=Lime,fontSize=16.sp,fontWeight=FontWeight.Bold)
            Text(next.task.title,Modifier.weight(1f).tap { locate(next.task.id) }.padding(vertical=11.dp),
                fontSize=17.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(if(error) "请重试" else "$minutes′",color=Muted,fontSize=15.sp)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(46.dp).clip(CircleShape).background(Citrus).tap("开始专注") {
                if(!starting) {
                    starting=true
                    scope.launch {
                        try {
                            if(ReminderRuntime.alerts.clock.value==null)
                                ReminderRuntime.startCountdown(next.task.id,next.task.revision,System.currentTimeMillis()+minutes*60000L,total=minutes*60000L)
                            focus()
                        } catch(e:CancellationException){throw e}
                        catch(_:Exception){error=true}
                        finally {starting=false}
                    }
                }
            },Alignment.Center) { Icon(Icons.Default.PlayArrow,null,tint=Ink) }
        } else Spacer(Modifier.fillMaxWidth())
    }
}

@Composable
internal fun PickDialog(entries:List<Entry>,day:LocalDate,picks:List<String>,durations:Map<String,Int>,
                        close:()->Unit,plan:(List<String>)->Unit) {
    val db=ReminderRuntime.database
    val available=remember(entries,day) { eligiblePicks(entries,day) }
    val map=available.associateBy { it.task.id }
    var ids by remember { mutableStateOf(picks.filter { it in map }) }
    var minutes by remember { mutableStateOf(durations) }
    var editing by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val view=LocalView.current
    fun save(schedule:Boolean) {
        if(saving) return
        saving=true
        scope.launch {
            try {
                db.withTransaction {
                    savePicks(db,day,ids)
                    for(id in ids) if(minutes[id]!=durations[id]) db.extras().put(Extra("estimate",id,minutes.getValue(id).toString()))
                }
                com.chimafok.todo.TodayWidget.refresh(view.context)
                if(schedule) plan(ids) else close()
            } catch(e:CancellationException){throw e}
            catch(_:Exception){error=true}
            finally {saving=false}
        }
    }
    PlanPanel("今日重点   ${ids.size}/3",close) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f,false),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if(map.isEmpty()) item { Text("今天暂时没有可选任务",color=Muted) }
            items((ids+map.keys).distinct(),key={it}) { id ->
                val index=ids.indexOf(id)
                var drag by remember { mutableFloatStateOf(0f) }
                val task=map[id]?.task
                val tint=if(index>=0)Lime else Muted
                fun swap(direction:Int) {
                    val from=ids.indexOf(id)
                    val to=from+direction
                    if(from>=0 && to in ids.indices) {
                        ids=ids.toMutableList().apply { add(to,removeAt(from)) }
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
                Row(Modifier.animateItem().fillMaxWidth().clip(Soft)
                    .background(if(index>=0)Lime.copy(.10f) else Subtle.copy(.5f)),verticalAlignment=Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).tap {
                        if(index>=0) ids=ids-id else if(ids.size<3) ids=ids+id
                    }.padding(vertical=16.dp,horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text(if(index>=0) "0${index+1}" else if(ids.size<3)"＋" else "·",color=tint,modifier=Modifier.width(32.dp))
                        Text(task?.title ?: "任务已变更",maxLines=2,overflow=TextOverflow.Ellipsis,fontSize=16.sp)
                    }
                    Text("${minutes[id] ?: 25}′",Modifier.tap {editing=id}.padding(12.dp),color=tint)
                    if(index>=0 && ids.size>1) {
                        Column {
                            if(index>0) Text("↑",Modifier.tap("上移") {swap(-1)}.padding(horizontal=9.dp,vertical=4.dp))
                            if(index<ids.lastIndex) Text("↓",Modifier.tap("下移") {swap(1)}.padding(horizontal=9.dp,vertical=4.dp))
                        }
                        Text("≡",Modifier.pointerInput(id) {
                            detectDragGestures(onDragEnd={drag=0f},onDragCancel={drag=0f}) { change,offset ->
                                change.consume()
                                drag+=offset.y
                                if(abs(drag)>35.dp.toPx()) {swap(if(drag>0)1 else -1);drag=0f}
                            }
                        }.padding(horizontal=13.dp,vertical=15.dp),fontSize=22.sp,color=Muted)
                    }
                }
            }
        }
        if(error) Text("请重新选择有效任务",color=Lime)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            if(ids.isNotEmpty()) Pill("安排时间",false,Modifier.weight(1f)) { save(true) }
            Pill("保存",true,Modifier.weight(1f)) { save(false) }
        }
        editing?.let { id->EstimatePicker(minutes[id] ?: 25,{editing=null}) { minutes=minutes+(id to it);editing=null } }
    }
}

private fun LocalTime.minuteOfDay()=hour*60+minute
private fun clockText(minute:Int)=if(minute==1440)"24:00" else LocalTime.ofSecondOfDay(minute*60L).toString()

@Composable
internal fun WeekOverview(entries:List<Entry>,day:LocalDate,today:LocalDate,minutes:Map<String,Int>,select:(LocalDate)->Unit) {
    val db=ReminderRuntime.database
    var unavailable by remember { mutableStateOf(false) }
    LaunchedEffect(day) {
        try { if(day.plusDays(6)>today) RecurringRepository(db).showDay(day.plusDays(6)) }
        catch(e:CancellationException){throw e}
        catch(_:Exception){unavailable=true}
    }
    val data=remember(entries,day,today,minutes) { List(7) { i ->
        val date=day.plusDays(i.toLong())
        val rows=entries.filter { it.onDay(date,today) && it.task.status!=TaskStatus.COMPLETED }
        Triple(date,rows.size,rows.sumOf { minutes[it.task.id] ?: 25 })
    } }
    val top=data.maxOf { it.third }.coerceAtLeast(1)
    Column(Modifier.fillMaxWidth().background(Panel,Soft).padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text(if(unavailable)"部分计划未加载" else "七天安排",fontSize=18.sp,fontWeight=FontWeight.Bold)
        for((date,count,total) in data) {
            val fill by animateFloatAsState(total.toFloat()/top,bounce(),label="week")
            Row(Modifier.fillMaxWidth().height(44.dp).clip(Soft).tap {select(date)},verticalAlignment=Alignment.CenterVertically) {
                Text(shortDay(date),Modifier.width(61.dp),color=if(date==day)Lime else PaperText)
                Box(Modifier.weight(1f).height(9.dp).background(Subtle,CircleShape)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(fill.coerceIn(0f,1f)).background(Citrus,CircleShape))
                }
                Text("  $count 项 · ${total}′",fontSize=15.sp,color=Muted)
            }
        }
    }
}

@Composable
internal fun PlanDayDialog(db:TodoDatabase,day:LocalDate,entries:List<Entry>,initialIds:List<String>,selectedOnly:Boolean=false,close:()->Unit) {
    val snapshot=remember(day) { entries }
    val available=remember(snapshot,day) {
        val list=eligiblePicks(snapshot,day)
        val timed=snapshot.filter { it.onDay(day,LocalDate.now()) && it.task.dueTime!=null && it.task.dueDate==day }
        (list+timed).distinctBy { it.task.id }
    }
    val all=snapshot.associateBy { it.task.id }
    val prefs=androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("display",0)
    val view=LocalView.current
    val scope=rememberCoroutineScope()
    val estimates=extras("estimate").estimates()
    val slots=extras("slot").slots(day)
    fun duration(e:Entry)=estimates[e.task.id] ?: estimates[e.seriesId] ?: 25
    fun lasting(e:Entry)=generateSequence(e) { all[it.task.parentId] }.last().task.taskKind=="LONG"
    fun locked(e:Entry)=selectedOnly && e.task.id !in initialIds || e.task.taskKind=="WEIGHT" || e.task.status==TaskStatus.COMPLETED
    val base=available.mapNotNull { e ->
        val t=e.task
        val start=if(lasting(e)) slots[t.id] ?: t.dueTime?.takeIf { t.dueDate==day } else t.dueTime
        start?.let { t.id to it.minuteOfDay() }
    }.toMap()
    var changes by remember { mutableStateOf(mapOf<String,Int>()) }
    var from by remember { mutableIntStateOf(prefs.getInt("from",480)) }
    var until by remember { mutableIntStateOf(prefs.getInt("until",1320)) }
    var editing by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val times=base+changes
    val ordered=times.keys.sortedBy { times[it] }
    val now by produceState(LocalDateTime.now()) { while(true){ value=LocalDateTime.now(); delay(30000) } }
    val limits=(times.values+from).min()
    val upper=max(until,ordered.maxOfOrNull { times.getValue(it)+duration(all.getValue(it)) } ?: 0).coerceAtMost(1440)
    val startLine=if(day==now.toLocalDate()) max(from,now.toLocalTime().minuteOfDay()+1) else from
    val free=available.filter { it.task.id !in times && !locked(it) }.sortedWith(
        compareBy<Entry> { initialIds.indexOf(it.task.id).takeIf { index->index>=0 } ?: Int.MAX_VALUE }
            .thenBy { it.task.dueDate ?: LocalDate.MAX })
    fun interval(id:String)=times.getValue(id) until (times.getValue(id)+duration(all.getValue(id)))
    val conflicts=ordered.filter { key->
        val a=interval(key)
        a.last>=1440 || ordered.any { other->other!=key && interval(other).first<=a.last && a.first<=interval(other).last }
    }.toSet()
    fun auto() {
        val requests=free.map { it.task.id to duration(it) }
        val placements=arrange(startLine,until,ordered.map(::interval),requests)
        changes=changes+placements
        notice=when {
            requests.isEmpty()->"没有待安排的任务"
            placements.size<requests.size->"剩余 ${requests.size-placements.size} 项没有空闲时段"
            else->"已安排 ${placements.size} 项，确认后生效"
        }
    }
    fun save() {
        if(saving || changes.isEmpty()) return
        saving=true
        val patch=changes
        scope.launch {
            try {
                db.withTransaction {
                    verifyRows(db,snapshot,patch.keys)
                    val ordinary=mutableMapOf<String,Pair<LocalDate,LocalTime?>>()
                    for((id,n) in patch) {
                        val time=LocalTime.ofSecondOfDay(n*60L)
                        val row=all.getValue(id)
                        if(lasting(row)) db.extras().put(Extra("slot",id,JSONObject().put("day",day.toString()).put("time",time.toString()).toString()))
                        else ordinary[id]=day to time
                    }
                    if(ordinary.isNotEmpty()) moveBatch(db,snapshot,ordinary)
                }
                prefs.edit().putInt("from",from).putInt("until",until).apply()
                close()
            } catch(e:CancellationException){throw e}
            catch(_:Exception){notice="任务有变化，请重新打开时间轴"}
            finally {saving=false}
        }
    }
    PlanPanel("时间轴 · "+shortDay(day),close) {
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
            Pill(clockText(from)) {editing="from"}
            Text("—",color=Muted)
            Pill(clockText(until)) {editing="until"}
            Pill("自动排程",false,Modifier.weight(1f)) { auto() }
        }
        val scroll=rememberScrollState()
        val tint=tone(0xffffa47a,0xff9e3a20)
        Column(Modifier.weight(1f).verticalScroll(scroll),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            var cursor=limits
            for(id in ordered) {
                val row=all.getValue(id)
                val time=times.getValue(id)
                if(time-cursor>=10) Text("空闲  ${time-cursor} 分钟",Modifier.padding(start=68.dp,top=3.dp,bottom=3.dp),color=Muted,fontSize=14.sp)
                cursor=max(cursor,time+duration(row))
                key(id) {
                    var offset by remember { mutableFloatStateOf(0f) }
                    var dragging by remember { mutableStateOf(false) }
                    val y by animateFloatAsState(if(dragging) offset else 0f,if(dragging)snap() else bounce(),label="drag")
                    val display=(time+(offset/12f).roundToInt()*5).coerceIn(0,1439)
                    val accent=if(id in conflicts)tint else if(id in changes)Lime else PaperText
                    Row(Modifier.fillMaxWidth().graphicsLayer { translationY=y*density;scaleX=if(dragging).97f else 1f },
                        verticalAlignment=Alignment.CenterVertically) {
                        Text(clockText(display),Modifier.width(64.dp),fontSize=16.sp,color=accent)
                        Row(Modifier.weight(1f).clip(Soft).background(if(id in changes)Lime.copy(.14f) else Subtle)
                            .then(if(locked(row)) Modifier else Modifier.tap { editing=id }).padding(start=15.dp),
                            verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(vertical=13.dp)) {
                                Text(row.task.title,fontSize=17.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Text((if(id in conflicts)"时间冲突  ·  " else "")+
                                    (base[id]?.takeIf { id in changes }?.let { clockText(it)+" → " } ?: "")+
                                    "${duration(row)} 分钟",color=accent,fontSize=14.sp)
                            }
                            if(!locked(row)) Text("≡",Modifier.pointerInput(id,time) {
                                detectDragGestures(onDragStart={dragging=true},onDragCancel={dragging=false;offset=0f},
                                    onDragEnd={
                                        val snapped=((time/5.0).roundToInt()*5+(offset/12).roundToInt()*5).coerceIn(0,1435)
                                        changes=changes+(id to snapped);dragging=false;offset=0f
                                    }) { change,delta->
                                    change.consume()
                                    val new=offset+delta.y/density
                                    if((offset/12).roundToInt()!=(new/12).roundToInt()) view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                    offset=new
                                }
                            }.padding(14.dp),color=Muted,fontSize=23.sp)
                        }
                    }
                }
            }
            if(cursor<upper) Text("空闲  ${upper-cursor} 分钟",Modifier.padding(start=68.dp),color=Muted)
            if(free.isNotEmpty()) Text("待安排",fontSize=19.sp,fontWeight=FontWeight.Bold,modifier=Modifier.padding(vertical=8.dp))
            for(row in free) Row(Modifier.fillMaxWidth().clip(Soft).background(Subtle).tap { editing=row.task.id }.padding(16.dp)) {
                Text(row.task.title,Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis)
                Text("${duration(row)}′  ＋",color=Lime)
            }
        }
        if(day==now.toLocalDate()) Row(verticalAlignment=Alignment.CenterVertically) {
            Text("现在  "+clockText(now.toLocalTime().minuteOfDay()),color=Lime,fontSize=15.sp)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f).height(2.dp).background(Subtle)) {
                val fraction=(now.toLocalTime().minuteOfDay()-limits).toFloat()/(upper-limits).coerceAtLeast(1)
                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f,1f)).background(Lime))
            }
        }
        if(notice.isNotBlank()) Text(notice,color=Muted)
        if(changes.isNotEmpty()) Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Pill("重置") { changes=emptyMap();notice="" }
            Pill("确认 ${changes.size} 项",true,Modifier.weight(1f)) { save() }
        }
        editing?.let { id->
            val value=when(id) { "from"->from; "until"->until; else->times[id] ?: startLine.coerceAtMost(1439) }
            TodoTimePicker(LocalTime.ofSecondOfDay(value*60L),{ editing=null }) {
                val n=it.minuteOfDay()
                when(id) {
                    "from"->if(n<until) { from=n; prefs.edit().putInt("from",n).apply() }
                    "until"->if(n>from) { until=n; prefs.edit().putInt("until",n).apply() }
                    else->changes=changes+(id to n)
                }
                editing=null
            }
        }
    }
}
