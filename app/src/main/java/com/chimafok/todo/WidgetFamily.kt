package com.chimafok.todo

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import com.chimafok.todo.data.Entry
import com.chimafok.todo.data.eligiblePicks
import com.chimafok.todo.data.onDay
import com.chimafok.todo.domain.TaskStatus
import com.chimafok.todo.reminders.FocusMode
import com.chimafok.todo.reminders.ReminderRuntime
import com.chimafok.todo.ui.*
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

class NextWidget : TodayWidget()
class HeatWidget : TodayWidget()
class TimelineWidget : TodayWidget()
class FocusWidget : TodayWidget()

// MainActivity is exported. Do not start a session from arbitrary app intents.
internal fun isWidgetLaunch(app:Context,intent:Intent):Boolean {
    val signature=app.getSharedPreferences("display",0).getString("widgetLaunch",null) ?: return false
    return signature==intent.getStringExtra("widgetLaunch")
}

internal class WidgetFamily(
    private val app:Context, private val entries:List<Entry>,
    private val minutes:Map<String,Int>, private val picks:List<String>, private val slots:Map<String,LocalTime>
) {
    private val today=LocalDate.now()
    private val available by lazy { eligiblePicks(entries,today) }
    private val index by lazy { entries.associateBy { it.task.id } }
    private val timeFormat=DateTimeFormatter.ofPattern("HH:mm",Locale.ROOT)
    private val launchKey by lazy {
        val prefs=app.getSharedPreferences("display",0)
        prefs.getString("widgetLaunch",null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("widgetLaunch",it).apply()
        }
    }
    private fun launch(action:String, row:Entry?=null):PendingIntent {
        val task=row?.task
        val tap=Intent(app,MainActivity::class.java).setAction("app.qingji.$action")
            .setData(Uri.Builder().scheme("qingji").authority("board").appendPath(action)
                .appendPath(task?.id.orEmpty()).appendPath(task?.revision.toString()).appendPath(today.toString()).build())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("task",task?.id).putExtra("revision",task?.revision ?: 0L)
            .putExtra("widgetLaunch",launchKey).putExtra("day",today.toString())
        return PendingIntent.getActivity(app,0,tap,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    private fun panel(layout:Int,action:String,row:Entry?=null)=RemoteViews(app.packageName,layout).apply {
        setInt(R.id.widget_panel,"setBackgroundResource",if(Appearance.light) R.drawable.widget_day else R.drawable.widget_night)
        setOnClickPendingIntent(R.id.widget_panel,launch(action,row))
    }
    private fun duration(row:Entry)=minutes[row.task.id] ?: minutes[row.seriesId] ?: 25
    private fun start(row:Entry):LocalTime? {
        val root=generateSequence(row) { index[it.task.parentId] }.last()
        if(root.task.taskKind!="LONG") return row.task.dueTime
        return slots[row.task.id] ?: row.task.dueTime?.takeIf { row.task.dueDate==today }
    }
    fun next():RemoteViews {
        val byId=available.associateBy { it.task.id }
        val picked=picks.firstNotNullOfOrNull { byId[it] }
        val row=picked ?: available.minByOrNull { start(it) ?: LocalTime.MAX }
        val active=ReminderRuntime.alerts.clock.value?.left()?.let { it>0 } == true
        return panel(R.layout.widget_next,"OPEN",row).apply {
            setTextViewText(R.id.widget_day,if(picked!=null) "下一件  ·  重点" else "下一件")
            setTextViewText(R.id.widget_name,row?.task?.title ?: "安排一件事")
            setTextViewText(R.id.widget_time,if(row!=null) "${duration(row)} 分钟" else "新增待办")
            setTextViewText(R.id.widget_play,if(row!=null) "▶" else "＋")
            setTextColor(R.id.widget_day,Lime.toArgb())
            setTextColor(R.id.widget_name,PaperText.toArgb())
            setTextColor(R.id.widget_time,Muted.toArgb())
            setTextColor(R.id.widget_play,Lime.toArgb())
            setContentDescription(R.id.widget_play,when { row==null -> "新增待办"; active -> "查看专注"; else -> "开始专注" })
            setOnClickPendingIntent(R.id.widget_play,when {
                row==null -> launch("NEW")
                active -> launch("FOCUS")
                else -> launch("PLAY",row)
            })
        }
    }
    private val counts by lazy { completions(entries,ZoneId.systemDefault()).mapValues { it.value.size } }
    fun heat(width:Int,height:Int):RemoteViews {
        val n=(width*7/(height-50).coerceAtLeast(72)).coerceIn(14,26)
        val begin=today.minusDays(today.dayOfWeek.value-1L).minusWeeks(n-1L)
        val bitmap=Bitmap.createBitmap(n*24,168,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        var total=0
        for(i in 0 until n*7) {
            val day=begin.plusDays(i.toLong())
            if(day>today) break
            val count=counts[day] ?: 0
            total+=count
            val x=i/7*24f+2
            val y=i%7*24f+2
            val tint=when(count) { 0->0f; 1->.24f; 2->.46f; in 3..4->.72f; else->1f }
            paint.color=lerp(Subtle,Lime,tint).toArgb()
            canvas.drawRoundRect(x,y,x+20,y+20,5f,5f,paint)
            if(day==today) {
                paint.style=Paint.Style.STROKE
                paint.strokeWidth=2.5f
                paint.color=PaperText.toArgb()
                canvas.drawRoundRect(x,y,x+20,y+20,5f,5f,paint)
            }
        }
        return panel(R.layout.widget_heat,"HEAT").apply {
            setTextViewText(R.id.widget_day,"最近 $n 周")
            setTextViewText(R.id.widget_count,"完成 $total 项")
            setTextColor(R.id.widget_day,PaperText.toArgb())
            setTextColor(R.id.widget_count,Lime.toArgb())
            setImageViewBitmap(R.id.widget_grid,bitmap)
            setContentDescription(R.id.widget_grid,"今日完成 ${counts[today] ?: 0} 项，查看热力图")
        }
    }
    private val schedule by lazy {
        val fixed=entries.filter { it.onDay(today,today) && it.task.dueDate==today && it.task.dueTime!=null }
        (available+fixed).distinctBy { it.task.id }.mapNotNull { e -> start(e)?.let { it to e } }.sortedBy { it.first }
    }
    fun timeline(height:Int):RemoteViews = panel(R.layout.widget_timeline,"TIMELINE").apply {
        val count=((height-56)/38).coerceIn(1,10)
        val first=schedule.indexOfFirst { it.second.task.status!=TaskStatus.COMPLETED }.coerceAtLeast(0)
        val offset=first.coerceAtMost((schedule.size-count).coerceAtLeast(0))
        setTextViewText(R.id.widget_day,"今日安排  ${today.monthValue}/${today.dayOfMonth}")
        setTextColor(R.id.widget_day,PaperText.toArgb())
        setTextViewText(R.id.widget_count,"${schedule.size} 项   ›")
        setTextColor(R.id.widget_count,Lime.toArgb())
        setTextColor(R.id.widget_summary,Lime.toArgb())
        setViewVisibility(R.id.widget_summary,if(schedule.isEmpty()) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_items,if(schedule.isEmpty()) View.GONE else View.VISIBLE)
        removeAllViews(R.id.widget_items)
        for((time,row) in schedule.drop(offset).take(count)) {
            val done=row.task.status==TaskStatus.COMPLETED
            addView(R.id.widget_items,RemoteViews(app.packageName,R.layout.widget_time_row).apply {
                setTextViewText(R.id.widget_time,time.format(timeFormat))
                setTextViewText(R.id.widget_check,if(done) "✓" else "●")
                setTextViewText(R.id.widget_name,row.task.title)
                setTextViewText(R.id.widget_duration,if(done || row.task.taskKind=="WEIGHT") "" else "${duration(row)}′")
                setTextColor(R.id.widget_time,if(done) Muted.toArgb() else Lime.toArgb())
                setTextColor(R.id.widget_check,if(done) Muted.toArgb() else Lime.toArgb())
                setTextColor(R.id.widget_name,if(done) Muted.toArgb() else PaperText.toArgb())
                setTextColor(R.id.widget_duration,Muted.toArgb())
            })
        }
    }
    fun focus():RemoteViews {
        val now=System.currentTimeMillis()
        val timer=ReminderRuntime.alerts.clock.value?.takeIf { it.left(now)>0 }
        val paused=timer!=null && timer.paused>0
        val stopwatch=timer?.mode==FocusMode.STOPWATCH
        val active=stopwatch && !paused
        val title=timer?.let { index[it.taskId]?.task?.title ?: it.mode.label } ?: "自由专注"
        return panel(R.layout.widget_focus,if(timer==null) "PLAY" else "FOCUS").apply {
            setTextColor(R.id.widget_day,Muted.toArgb())
            setTextColor(R.id.widget_time,PaperText.toArgb())
            setTextColor(R.id.widget_elapsed,PaperText.toArgb())
            setTextColor(R.id.widget_play,Lime.toArgb())
            setTextViewText(R.id.widget_day,title)
            setViewVisibility(R.id.widget_time,if(active) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.widget_elapsed,if(active) View.VISIBLE else View.GONE)
            if(active && timer!=null) {
                setChronometer(R.id.widget_elapsed,SystemClock.elapsedRealtime()-timer.elapsed(now),null,true)
            } else {
                // A launcher chronometer runs below zero after a countdown expires. Show its
                // finish time instead, without waking the device to stop a second clock.
                val text=when {
                    timer==null -> "25:00"
                    paused -> {
                        val secs=(if(stopwatch) timer.elapsed(now) else timer.left(now))/1000L
                        String.format(Locale.ROOT,"%02d:%02d",secs/60,secs%60)
                    }
                    else -> Instant.ofEpochMilli(timer.until).atZone(ZoneId.systemDefault()).format(timeFormat)
                }
                setTextViewText(R.id.widget_time,text)
            }
            setTextViewText(R.id.widget_play,when {
                timer==null -> "▶   开始"
                paused -> "已暂停"
                active -> "正计时"
                else -> "预计结束"
            })
        }
    }
}
