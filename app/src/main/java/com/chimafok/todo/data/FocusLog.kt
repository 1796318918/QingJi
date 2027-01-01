package com.chimafok.todo.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

data class FocusSlice(
    val taskId:String, val start:Long, val end:Long, val sessionId:String, val mode:String
)

internal fun List<Pair<Long,Long>>.intervalsJson()=JSONArray().also { list ->
    for((start,end) in this) list.put(JSONArray().put(start).put(end))
}

internal fun JSONArray.focusIntervals():List<Pair<Long,Long>> = List(length()) { index ->
    val interval=getJSONArray(index)
    val start=interval.getLong(0)
    val end=interval.getLong(1)
    require(interval.length()==2 && start>0 && end>start && end<=253402300799999L)
    // A corrupt imported timestamp must never produce years of day buckets.
    require(end-start<=366L*86_400_000)
    start to end
}

fun focusSlices(rows:List<Extra>):List<FocusSlice> = rows.filter { it.kind=="focus" }.flatMap { row ->
    runCatching {
        val json=JSONObject(row.value)
        val mode=json.getString("mode")
        require(mode=="COUNTDOWN" || mode=="STOPWATCH" || mode=="POMODORO")
        val task=json.getString("taskId")
        json.getJSONArray("slices").focusIntervals().map { (start,end) ->
            FocusSlice(task,start,end,row.id,mode)
        }
    }.getOrDefault(emptyList())
}

// Split on local midnights, including 23/25-hour days. Round only after summing each day.
fun focusMinutes(rows:List<Extra>,zone:ZoneId=ZoneId.systemDefault()):Map<LocalDate,Int> {
    val totals=mutableMapOf<LocalDate,Long>()
    for(slice in focusSlices(rows)) {
        var position=slice.start
        while(position<slice.end) {
            val day=Instant.ofEpochMilli(position).atZone(zone).toLocalDate()
            val stop=minOf(slice.end,day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
            totals[day]=(totals[day] ?: 0L)+(stop-position)
            position=stop
        }
    }
    return totals.mapValues { (_,ms) -> (ms/60_000L).toInt() }
}
