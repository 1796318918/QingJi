package com.chimafok.todo

import android.app.PendingIntent
import android.appwidget.*
import android.content.*
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.chimafok.todo.data.*
import com.chimafok.todo.data.Entry
import com.chimafok.todo.domain.TaskStatus
import com.chimafok.todo.reminders.ReminderRuntime
import com.chimafok.todo.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

open class TodayWidget:AppWidgetProvider() {
    override fun onReceive(context:Context,intent:Intent) {
        val pending=goAsync()
        val app=context.applicationContext
        scope.launch {
            try {
                if(intent.action==CHECK && intent.getStringExtra("day")==LocalDate.now().toString()) {
                    val id=intent.getStringExtra("task")
                    if(id!=null) runCatching {
                        TaskRepository(ReminderRuntime.database).setStatus(id,intent.getLongExtra("revision",-1),TaskStatus.COMPLETED)
                    }
                }
                update(app)
            } finally { pending.finish() }
        }
    }

    companion object {
        private const val CHECK="app.qingji.CHECK"
        private const val FLAGS=PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        private val scope=CoroutineScope(Dispatchers.IO+SupervisorJob())
        private val mutex=Mutex()
        fun refresh(context:Context) { scope.launch { update(context.applicationContext) } }
        suspend fun update(app:Context) = mutex.withLock {
            val manager=AppWidgetManager.getInstance(app) ?: return@withLock
            val groups=listOf(TodayWidget::class.java, NextWidget::class.java, HeatWidget::class.java,
                TimelineWidget::class.java, FocusWidget::class.java).associateWith {
                manager.getAppWidgetIds(ComponentName(app,it))
            }.filterValues { it.isNotEmpty() }
            if(groups.isEmpty()) return@withLock
            val db=ReminderRuntime.database
            val entries=db.journal().snapshot()
            val plans=groups.containsKey(NextWidget::class.java) || groups.containsKey(TimelineWidget::class.java)
            val family=WidgetFamily(app,entries,if(plans) db.extras().list("estimate").estimates() else emptyMap(),
                if(plans) db.extras().list("picks").pickIds(LocalDate.now()) else emptyList(),
                if(plans) db.extras().list("slot").slots(LocalDate.now()) else emptyMap())
            for((provider,ids) in groups) for(id in ids) runCatching {
                val options=manager.getAppWidgetOptions(id)
                val width=options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,250)
                val height=options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,155)
                manager.updateAppWidget(id,when(provider) {
                    NextWidget::class.java -> family.next()
                    HeatWidget::class.java -> family.heat(width,height)
                    TimelineWidget::class.java -> family.timeline(height)
                    FocusWidget::class.java -> family.focus()
                    else -> render(app,entries,width,height)
                })
            }
        }

        internal fun render(app:Context,entries:List<Entry>,width:Int,height:Int):RemoteViews {
            val today=LocalDate.now()
            val rows=entries.filter { it.onDay(today,today) }
            val todo=rows.filter { it.task.status!=TaskStatus.COMPLETED }
            val parents=entries.mapNotNull { it.task.parentId }.toSet()
            val done=rows.size-todo.size
            val compact=width<190 || height<90
            val count=((height-50)/32).coerceIn(1,8)
            val dark=!Appearance.light
            fun open(action:String="OPEN",item:Entry?=null):PendingIntent {
                val task=item?.task
                val launch=Intent(app,MainActivity::class.java).setAction("app.qingji.$action")
                    .setData(Uri.Builder().scheme("qingji").authority("widget").appendPath(action).appendPath(task?.id.orEmpty()).build())
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("task",task?.id).putExtra("revision",task?.revision ?: -1L)
                return PendingIntent.getActivity(app,0,launch,FLAGS)
            }
            if(compact) return RemoteViews(app.packageName,R.layout.widget_compact).apply {
                val image=android.graphics.Bitmap.createBitmap(288,288,android.graphics.Bitmap.Config.ARGB_8888)
                val canvas=android.graphics.Canvas(image)
                val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    style=android.graphics.Paint.Style.STROKE
                    strokeCap=android.graphics.Paint.Cap.ROUND
                    strokeWidth=21f
                    color=PaperText.copy(.13f).toArgb()
                }
                canvas.drawCircle(144f,144f,127f,paint)
                paint.color=Lime.toArgb()
                canvas.drawArc(17f,17f,271f,271f,-90f,360f*done/rows.size.coerceAtLeast(1),false,paint)
                setImageViewBitmap(R.id.widget_ring,image)
                setTextViewText(R.id.widget_count,"$done/${rows.size}")
                setTextViewTextSize(R.id.widget_count,android.util.TypedValue.COMPLEX_UNIT_SP,if(rows.size>99) 13f else if(rows.size>9) 16f else 21f)
                setTextColor(R.id.widget_day,Muted.toArgb())
                setTextColor(R.id.widget_count,PaperText.toArgb())
                setInt(R.id.widget_panel,"setBackgroundResource",if(dark) R.drawable.widget_night else R.drawable.widget_day)
                setOnClickPendingIntent(R.id.widget_panel,open())
            }
            return RemoteViews(app.packageName,R.layout.today_widget).apply {
                setInt(R.id.widget_panel,"setBackgroundResource",if(dark) R.drawable.widget_night else R.drawable.widget_day)
                setOnClickPendingIntent(R.id.widget_panel,open())
                setOnClickPendingIntent(R.id.widget_add,open("NEW"))
                setTextViewText(R.id.widget_day,"今天  ${today.monthValue}/${today.dayOfMonth}")
                setTextViewText(R.id.widget_count,"$done / ${rows.size}")
                setTextColor(R.id.widget_day,PaperText.toArgb())
                for(id in listOf(R.id.widget_add,R.id.widget_count,R.id.widget_summary)) setTextColor(id,Lime.toArgb())
                val summary=todo.isEmpty()
                setTextViewText(R.id.widget_summary,when {
                    rows.isEmpty()->"暂无待办"
                    todo.isEmpty()->"全部完成 ✓"
                    else->"$done / ${rows.size} 完成"
                })
                setViewVisibility(R.id.widget_summary,if(summary) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.widget_items,if(summary) View.GONE else View.VISIBLE)
                removeAllViews(R.id.widget_items)
                for(entry in todo.take(count)) {
                    val task=entry.task
                    val group=task.id in parents
                    val weight=task.taskKind=="WEIGHT"
                    val link=open(if(weight) "WEIGH" else "OPEN",entry)
                    val check=if(group || weight) link else PendingIntent.getBroadcast(app,0,
                        Intent(app,TodayWidget::class.java).setAction(CHECK).setData(Uri.Builder().scheme("qingji")
                            .authority("done").appendPath(task.id).appendPath(task.revision.toString()).appendPath(today.toString()).build())
                            .putExtra("day",today.toString()).putExtra("task",task.id).putExtra("revision",task.revision),FLAGS)
                    addView(R.id.widget_items,RemoteViews(app.packageName,R.layout.today_widget_task).apply {
                        setTextViewText(R.id.widget_check,if(group) "›" else if(weight) "◉" else "○")
                        setContentDescription(R.id.widget_check,if(group || weight) "打开${task.title}" else "完成${task.title}")
                        setTextViewText(R.id.widget_name,task.title)
                        setTextViewText(R.id.widget_time,task.dueTime?.toString() ?: if(task.taskKind=="LONG") "长期" else "")
                        setTextColor(R.id.widget_check,Lime.toArgb())
                        setTextColor(R.id.widget_name,PaperText.toArgb())
                        setTextColor(R.id.widget_time,Muted.toArgb())
                        setOnClickPendingIntent(R.id.widget_row,link)
                        setOnClickPendingIntent(R.id.widget_check,check)
                    })
                }
            }
        }
    }
}
