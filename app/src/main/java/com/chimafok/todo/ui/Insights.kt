package com.chimafok.todo.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chimafok.todo.data.*
import com.chimafok.todo.data.Entry
import com.chimafok.todo.reminders.ReminderRuntime
import java.time.*
import java.util.Locale

@Composable
internal fun Insights(entries:List<Entry>,weights:List<Weight>,today:LocalDate,focus:Boolean) {
    val db=ReminderRuntime.database
    val records by remember { db.extras().watch("focus") }.collectAsStateWithLifecycle(emptyList())
    val estimates by remember { db.extras().watch("estimate") }.collectAsStateWithLifecycle(emptyList())
    val labels by remember { watchLabels(db) }.collectAsStateWithLifecycle(emptyMap())
    val zone=ZoneId.systemDefault()
    val done=remember(entries,zone) { completions(entries,zone) }
    val slices=remember(records) { focusSlices(records) }
    val minutes=remember(records,zone) { focusMinutes(records,zone) }
    var range by rememberSaveable { mutableIntStateOf(1) }
    var anchor by rememberSaveable(today) { mutableStateOf(today) }
    var calendar by rememberSaveable { mutableStateOf(false) }
    var preview by rememberSaveable { mutableStateOf(false) }
    val period=periodAt(anchor,range)
    val stats=remember(period,entries,slices,labels,estimates,today,zone) {
        insightStats(period,today,zone,entries,done,slices,labels,estimates.estimates())
    }
    val dates=if(range==0) periodAt(anchor,1).dates else period.dates
    val selected=done[anchor].orEmpty()
    fun move(delta:Long) {
        val next=when(range) {
            1->anchor.plusWeeks(delta)
            2->anchor.plusMonths(delta)
            else->anchor.plusDays(delta)
        }
        if(next.year>=1) anchor=minOf(today,next)
    }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(22.dp,10.dp,22.dp,28.dp),
        verticalArrangement=Arrangement.spacedBy(14.dp)) {
        item {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf("日","周","月").forEachIndexed { i,s -> Pill(s,i==range) { range=i } }
                Spacer(Modifier.weight(1f))
                Pill(if(range==1) "生成周报" else "生成日报") { preview=true }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().clip(Soft).background(Panel).padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text(period.title,Modifier.weight(1f).clip(CircleShape).tap("选择日期") { calendar=true }.padding(vertical=10.dp),
                        fontSize=17.sp,fontWeight=FontWeight.Medium)
                    IconButton({move(-1)}) { Icon(Icons.Default.KeyboardArrowLeft,"上一段") }
                    IconButton({move(1)},enabled=period.end<today) { Icon(Icons.Default.KeyboardArrowRight,"下一段") }
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Rolling(if(focus) stats.totalMins.toString() else stats.tasks.size.toString(),size=46,color=Lime)
                    Text(if(focus) "  分钟" else "  项完成",fontSize=18.sp)
                    Spacer(Modifier.weight(1f))
                    Text(if(focus) "${stats.sessions} 次" else "连续 ${stats.streak} 天",color=Muted,fontSize=15.sp)
                }
                DailyBars(dates,anchor,today,focus,if(focus) minutes else done.mapValues { it.value.size }) { anchor=it }
                Text("${shortDay(anchor)}  ·  完成 ${selected.size} 项  ·  专注 ${minutes[anchor] ?: 0} 分钟",
                    color=Muted,fontSize=15.sp)
            }
        }
        if(focus) {
            val hour=stats.byHour.indices.maxByOrNull { stats.byHour[it] } ?: 0
            val peak=if(stats.sessions==0) "—" else String.format(Locale.ROOT,"%02d–%02d 时",hour,hour+1)
            val avg=if(stats.sessions==0) "—" else "${stats.totalMins/stats.sessions} 分钟"
            item { InsightPair("单次平均",avg,"常用时段",peak) }
            if(stats.byTask.isNotEmpty()) item {
                Breakdown("专注分布",stats.byTask) { ms -> if(ms<60000) "不足 1 分钟" else "${ms/60000} 分钟" }
            }
        } else {
            item {
                Column(verticalArrangement=Arrangement.spacedBy(9.dp)) {
                    Text("已完成待办",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                    InsightPair("预计用时","${stats.estimated} 分钟","同期专注","${stats.matchedMins} 分钟")
                }
            }
            if(stats.tags.isNotEmpty()) item {
                Breakdown("标签分布",stats.tags.mapValues { it.value.toLong() }) { "$it 项" }
            }
        }
        item { Text("${shortDay(anchor)}  ·  已完成",fontSize=18.sp,fontWeight=FontWeight.SemiBold) }
        if(selected.isEmpty()) item { Text("当天暂无完成记录",color=Muted) }
        items(selected.sortedByDescending { it.task.completedAt },key={ it.task.id }) { e ->
            Row(Modifier.fillMaxWidth().animateItem().background(Panel,Soft).padding(16.dp),verticalAlignment=Alignment.CenterVertically) {
                Icon(Icons.Default.Check,null,tint=Lime)
                Spacer(Modifier.width(12.dp))
                Text(e.task.title,Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(Instant.ofEpochMilli(requireNotNull(e.task.completedAt)).atZone(zone).toLocalTime().withSecond(0).withNano(0).toString(),
                    color=Muted)
            }
        }
    }
    if(calendar) TodoDatePicker(anchor,{calendar=false}) { calendar=false;anchor=minOf(today,it) }
    if(preview) ReportPreview(anchor,range==1,today,done,minutes,weights) { preview=false }
}

@Composable
private fun DailyBars(days:List<LocalDate>,selected:LocalDate,today:LocalDate,focus:Boolean,counts:Map<LocalDate,Int>,onDay:(LocalDate)->Unit) {
    val peak=days.maxOf { counts[it] ?: 0 }.coerceAtLeast(1)
    val monthly=days.size>7
    val scroll=rememberLazyListState()
    LaunchedEffect(monthly,days.first(),selected) {
        if(monthly) {
            val i=days.indexOf(selected)
            if(scroll.layoutInfo.visibleItemsInfo.none { it.index==i })
                scroll.scrollToItem((i-4).coerceAtLeast(0))
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width=if(monthly) 40.dp else maxWidth/7
        LazyRow(state=scroll) {
            items(days,key={it.toEpochDay()}) { day ->
                val n=counts[day] ?: 0
                val size by animateDpAsState(if(n>0) 100.dp*(n.toFloat()/peak).coerceAtLeast(.045f) else 3.dp,bounce(),label="每日")
                val color by animateColorAsState(when {
                    day>today -> Subtle.copy(.4f)
                    day==selected -> Lime
                    n>0 -> Lime.copy(.48f)
                    else -> Subtle
                },label="每日色")
                val label=if(focus) "专注 $n 分钟" else "完成 $n 项"
                Column(Modifier.width(width).clip(Soft).then(if(day<=today) Modifier.tap("$day $label") { onDay(day) } else Modifier)
                    .padding(vertical=6.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    Box(Modifier.height(104.dp),contentAlignment=Alignment.BottomCenter) {
                        Box(Modifier.width(18.dp).height(size).background(color,CircleShape))
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(if(monthly) day.dayOfMonth.toString() else "一二三四五六日"[day.dayOfWeek.value-1].toString(),
                        color=if(day==selected) Lime else Muted,fontWeight=if(day==selected) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
private fun InsightPair(first:String,left:String,second:String,right:String) {
    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        for((title,value) in listOf(first to left,second to right)) {
            Column(Modifier.weight(1f).background(Panel,Soft).padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(title,color=Muted,fontSize=15.sp)
                Rolling(value,size=21)
            }
        }
    }
}

@Composable
private fun Breakdown(title:String,values:Map<String,Long>,format:(Long)->String) {
    var all by remember(title) { mutableStateOf(false) }
    val sorted=remember(values) { values.entries.sortedByDescending { it.value } }
    Column(Modifier.fillMaxWidth().background(Panel,Soft).padding(16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        Text(title,fontSize=18.sp,fontWeight=FontWeight.SemiBold)
        val top=sorted.first().value.coerceAtLeast(1)
        for((name,count) in if(all) sorted else sorted.take(4)) {
            Column(verticalArrangement=Arrangement.spacedBy(5.dp)) {
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(name,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(format(count),color=Muted)
                }
                val fraction by animateFloatAsState(count.toFloat()/top,bounce(),label="占比")
                Box(Modifier.fillMaxWidth().height(5.dp).background(Subtle,CircleShape)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(.01f,1f)).background(Lime,CircleShape))
                }
            }
        }
        if(sorted.size>4) Pill(if(all) "收起" else "全部 ${sorted.size}") { all=!all }
    }
}
