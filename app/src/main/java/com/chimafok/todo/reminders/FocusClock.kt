package com.chimafok.todo.reminders

import com.chimafok.todo.data.focusIntervals
import com.chimafok.todo.data.intervalsJson
import com.chimafok.todo.reminders.TaskAlerts.Countdown
import org.json.JSONObject

enum class FocusMode(val label:String) {
    COUNTDOWN("倒计时"), STOPWATCH("正计时"), POMODORO("番茄"), BREAK("休息")
}

internal fun Countdown.snapshotJson()=JSONObject()
    .put("taskId",taskId).put("mode",mode.name).put("slices",slices.intervalsJson())

internal fun Countdown.runningJson()=snapshotJson()
    .put("revision",revision).put("until",until).put("duration",duration)
    .put("paused",paused).put("token",token).put("local",local).put("requested",requested)
    .put("sessionId",sessionId).put("start",start).put("round",round).toString()

internal fun readRunningClock(text:String):Countdown {
    val item=JSONObject(text)
    val token=item.getString("token")
    val until=item.getLong("until")
    val duration=item.getLong("duration")
    // Legacy 1.x active clocks had no pause history. Only accrue new time after upgrading.
    return Countdown(
        item.optString("taskId",item.optString("id")),item.getLong("revision"),until,token,
        item.optBoolean("requested"),false,duration,item.getLong("paused"),item.optBoolean("local",true),
        item.optString("sessionId",token),FocusMode.valueOf(item.optString("mode","COUNTDOWN")),
        item.optInt("round",1),item.optLong("start",System.currentTimeMillis()),
        item.optJSONArray("slices")?.focusIntervals().orEmpty()
    )
}
