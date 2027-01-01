package com.chimafok.todo.ui

import com.chimafok.todo.data.Entry
import com.chimafok.todo.data.FocusSlice
import java.time.*
import java.time.temporal.ChronoUnit

internal data class Period(val start:LocalDate,val end:LocalDate) {
    val dates:List<LocalDate> get() = List(ChronoUnit.DAYS.between(start,end).toInt()+1) { start.plusDays(it.toLong()) }
    val title:String get() = if(start==end) shortDay(start) else shortDay(start)+" – "+shortDay(end)
}

internal fun periodAt(day:LocalDate,range:Int):Period {
    val start=when(range) {
        1 -> day.minusDays(day.dayOfWeek.value-1L)
        2 -> day.withDayOfMonth(1)
        else -> day
    }
    return Period(start,when(range) {
        1 -> start.plusDays(6)
        2 -> start.plusMonths(1).minusDays(1)
        else -> start
    })
}

internal fun streakThrough(day:LocalDate,days:Set<LocalDate>):Int {
    var current=day
    var count=0
    while(current in days) {
        count++
        current=current.minusDays(1)
    }
    return count
}

internal data class InsightStats(
    val tasks:List<Entry>,val streak:Int,val tags:Map<String,Int>,
    val estimated:Int,val matchedMins:Long,val totalMins:Long,val sessions:Int,
    val byTask:Map<String,Long>,val byHour:LongArray
)

// Time is clipped to the selected local period. A resumed session keeps its original identity.
internal fun insightStats(
    period:Period,today:LocalDate,zone:ZoneId,entries:List<Entry>,completed:Map<LocalDate,List<Entry>>,
    slices:List<FocusSlice>,labels:Map<String,List<String>>,estimates:Map<String,Int>
):InsightStats {
    val days=period.dates.filter { it<=today }
    val tasks=days.flatMap { completed[it].orEmpty() }
    val tags=tasks.flatMap { labels[it.task.id].orEmpty().ifEmpty { listOf("无标签") } }
        .groupingBy { it }.eachCount()
    val index=entries.associateBy { it.task.id }
    val timed=tasks.filterNot { it.task.taskKind=="WEIGHT" }
    val estimate=timed.sumOf { estimates[it.task.id] ?: estimates[it.seriesId] ?: 25 }
    val ids=timed.map { it.task.id }.toSet()
    val sessions=mutableSetOf<String>()
    val byTask=mutableMapOf<String,Long>()
    val byHour=LongArray(24)
    val from=period.start.atStartOfDay(zone).toInstant().toEpochMilli()
    val until=minOf(period.end,today).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    for(slice in slices) {
        var pos=maxOf(from,slice.start)
        val end=minOf(until,slice.end)
        if(end<=pos) continue
        sessions+=slice.sessionId
        byTask[slice.taskId]=(byTask[slice.taskId] ?: 0L)+(end-pos)
        while(pos<end) {
            val current=Instant.ofEpochMilli(pos).atZone(zone)
            val next=current.truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant().toEpochMilli()
            val boundary=if(next>pos) minOf(next,end) else end
            byHour[current.hour]+=boundary-pos
            pos=boundary
        }
    }
    // Compare only completed root tasks with focus on those same tasks and their descendants.
    val matched=byTask.filterKeys { id ->
        generateSequence(id) { index[it]?.task?.parentId }.any { it in ids }
    }.values.sum()
    val named=byTask.entries.groupBy { (id,_) ->
        if(id.isBlank()) "自由专注" else index[id]?.task?.title ?: "已移除任务"
    }.mapValues { (_,rows) -> rows.sumOf { it.value } }
    return InsightStats(tasks,streakThrough(minOf(today,period.end),completed.keys),tags,estimate,
        matched/60000,byTask.values.sum()/60000,sessions.size,named,byHour)
}
