package com.chimafok.todo.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.chimafok.todo.data.Entry
import com.chimafok.todo.data.focusMinutes
import androidx.compose.runtime.saveable.rememberSaveable
import com.chimafok.todo.domain.TaskStatus
import java.time.*

internal fun completions(entries:List<Entry>,zone:ZoneId):Map<LocalDate,List<Entry>> =
    entries.filter { it.task.parentId==null && it.task.status==TaskStatus.COMPLETED && it.task.completedAt!=null }
        .groupBy { Instant.ofEpochMilli(requireNotNull(it.task.completedAt)).atZone(zone).toLocalDate() }

private fun heat(count:Int): Color =
    lerp(Subtle,Lime,when(count) { 0->0f; 1->.24f; 2->.46f; in 3..4->.72f; else->1f })

@Composable
internal fun HeatCalendar(entries:List<Entry>,today:LocalDate,day:LocalDate,select:(LocalDate)->Unit) {
    val zone=ZoneId.systemDefault()
    val year=day.year
    val done=remember(entries,zone,year) { completions(entries,zone).filterKeys { it.year==year } }
    val hours=extras("focus")
    val minutes=remember(hours,zone,year) { focusMinutes(hours,zone).filter { it.key.year==year && it.value>0 } }
    var focus by rememberSaveable { mutableStateOf(false) }
    val counts=if(focus) minutes else done.mapValues { it.value.size }
    val jan=LocalDate.of(year,1,1)
    val monday=jan.minusDays(jan.dayOfWeek.value-1L)
    val weeks=((jan.plusYears(1).toEpochDay()-monday.toEpochDay()+6)/7).toInt()
    val index=((day.toEpochDay()-monday.toEpochDay())/7).toInt()
    Column(Modifier.fillMaxWidth().background(Panel,Soft).padding(14.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("$year 年",fontWeight=FontWeight.SemiBold,fontSize=17.sp)
            Text("  ·  ${counts.size} 天",color=Muted,fontSize=14.sp)
            Spacer(Modifier.weight(1f))
            Text(if(focus)"专注 ${counts.values.sum()} 分" else "完成 ${counts.values.sum()} 项",color=Lime,fontSize=15.sp)
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Pill("任务",!focus,Modifier.weight(1f)) {focus=false}
            Pill("专注",focus,Modifier.weight(1f)) {focus=true}
        }
        Row {
            Column(Modifier.width(22.dp)) {
                Spacer(Modifier.height(20.dp))
                for(label in "一三五日") Text(label.toString(),Modifier.height(if(label=='日') 20.dp else 40.dp),
                    fontSize=12.sp,lineHeight=18.sp,color=Muted)
            }
            val scroll=rememberLazyListState((index-7).coerceAtLeast(0))
            LaunchedEffect(index,year) {
                val visible=scroll.layoutInfo.visibleItemsInfo
                if(visible.none { it.index==index && it.offset>=0 && it.offset+it.size<=scroll.layoutInfo.viewportEndOffset })
                    scroll.scrollToItem((index-6).coerceAtLeast(0))
            }
            LazyRow(Modifier.weight(1f),state=scroll) {
                items(weeks) { column ->
                    val start=monday.plusWeeks(column.toLong())
                    val end=start.plusDays(6)
                    Column(Modifier.width(20.dp)) {
                        Text(if(end.dayOfMonth<=7 && end.year==year) end.monthValue.toString() else "",
                            modifier=Modifier.height(20.dp),fontSize=12.sp,color=Muted)
                        repeat(7) { i ->
                            val date=start.plusDays(i.toLong())
                            if(date.year!=year) Spacer(Modifier.size(20.dp)) else {
                                val n=counts[date] ?: 0
                                val shape=RoundedCornerShape(4.dp)
                                Box(Modifier.size(20.dp).semantics { contentDescription=if(focus) "$date 专注 $n 分钟" else "$date 完成 $n 项" }
                                    .clickable { select(date) }.padding(1.5.dp)
                                    .background(heat(if(focus && n>0) ((n-1)/25+1).coerceAtMost(5) else n).copy(alpha=if(date>today) .42f else 1f),shape)
                                    .then(if(date==day) Modifier.border(1.5.dp,PaperText,shape) else Modifier))
                            }
                        }
                    }
                }
            }
        }
        Text("${shortDay(day)}   ·   ${done[day].orEmpty().size} 项完成   ·   ${minutes[day] ?: 0} 分钟",color=Lime,fontSize=15.sp)
        for(e in done[day].orEmpty().take(3)) Text("✓   ${e.task.title}",color=PaperText,maxLines=1)
        if(done[day].orEmpty().size>3) Text("另有 ${done[day].orEmpty().size-3} 项",color=Muted)
    }
}
