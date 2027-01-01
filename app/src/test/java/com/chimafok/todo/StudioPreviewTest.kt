package com.chimafok.todo

import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.chimafok.todo.data.*
import com.chimafok.todo.domain.TaskStatus
import com.chimafok.todo.reminders.ReminderRuntime
import com.chimafok.todo.ui.*
import java.time.*
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StudioPreviewTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun capture(name:String,dialog:Boolean=false) {
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(900)
        ui.waitForIdle()
        ui.runOnIdle {
            val view=if(dialog) requireNotNull(ShadowDialog.getLatestDialog()?.window?.decorView) else ui.activity.window.decorView
            captureUi("v2-$name",view)
        }
    }
    @Test fun dailyFlow() {
        val db=ReminderRuntime.database
        val today=LocalDate.now()
        val journal=Journal(db)
        val rows=runBlocking {
            suspend fun add(title:String,hour:Int?,minutes:Int,label:String,long:Boolean=false)=
                journal.schedule(null,title,"",false,if(long)today.plusDays(5) else today,hour?.let { LocalTime.of(it,0) },
                    null,1,emptySet(),plan=Plan(longTerm=long,minutes=minutes,labels=listOf(label)))
            val a=add("整理实验报告",14,45,"课程")
            val b=add("去图书馆还书",17,20,"生活")
            add("背一组单词",null,25,"学习")
            val c=add("完成论文初稿",null,60,"毕业设计",true)
            val d=add("晨跑",8,30,"运动")
            TaskRepository(db).setStatus(d,requireNotNull(db.dao().task(d)).revision,TaskStatus.COMPLETED)
            savePicks(db,today,listOf(a,b,c))
            for(i in 0..6) {
                val t=today.minusDays(i.toLong()).atTime(8,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                val end=t+listOf(55,90,50,75,25,110,60)[i]*60000
                db.extras().put(Extra("focus","test-$i","""{"taskId":"$a","mode":"COUNTDOWN","slices":[[$t,$end]]}"""))
                journal.record(today.minusDays(i.toLong()),listOf(6511,6531,6530,6552,6547,6575,6610)[i])
            }
            db.memos().save(Memo(title="下周实验课",body="- [ ] 查找参考文献\n- [ ] 确认提交日期"))
            db.memos().save(Memo(title="阅读清单",body="周末去书店看看新书。"))
            db.journal().snapshot()
        }
        ui.waitUntil(8000) { ui.onAllNodesWithText("整理实验报告").fetchSemanticsNodes().size>=2 }
        capture("home")
        ui.onNodeWithContentDescription("今日重点").performClick()
        capture("picks",true)
        ui.onNodeWithText("安排时间").performClick()
        ui.waitUntil(8000) { ui.onAllNodesWithText("自动排程").fetchSemanticsNodes().isNotEmpty() }
        capture("time",true)
        ui.onNodeWithText("返回").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("备忘录").performClick()
        capture("notes")
        ui.onNodeWithText("趋势").performClick()
        capture("weight")
        ui.onNodeWithText("专注").performClick()
        capture("stats")
        ui.onNodeWithText("生成周报").performClick()
        ui.waitUntil(5000) {ui.onAllNodesWithContentDescription("图片预览").fetchSemanticsNodes().isNotEmpty()}
        capture("report",true)
        val family=WidgetFamily(ui.activity,rows,runBlocking { db.extras().list("estimate").estimates() },
            runBlocking { db.extras().list("picks").pickIds(today) },emptyMap())
        ui.runOnIdle {
            val specs=listOf(Triple("next",family.next(),330 to 330),Triple("focus",family.focus(),330 to 330),
                Triple("heat",family.heat(350,155),700 to 310),Triple("timeline",family.timeline(320),700 to 640),
                Triple("today",TodayWidget.render(ui.activity,rows,350,155),700 to 310))
            for((name,views,size) in specs) {
                val view=views.apply(ui.activity,FrameLayout(ui.activity))
                // The launcher can run a second measure pass after autosizing the timer.
                repeat(2) {
                    view.measure(View.MeasureSpec.makeMeasureSpec(size.first,View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(size.second,View.MeasureSpec.EXACTLY))
                    view.layout(0,0,size.first,size.second)
                }
                if (name=="focus") {
                    for (id in listOf(R.id.widget_time, R.id.widget_play)) {
                        val label=view.findViewById<android.widget.TextView>(id)
                        val bounds=android.graphics.Rect()
                        label.getDrawingRect(bounds)
                        (view as android.view.ViewGroup).offsetDescendantRectToMyCoords(label,bounds)
                        check(label.text.isNotBlank() && label.visibility==View.VISIBLE && bounds.height()>0 &&
                            bounds.top>=0 && bounds.bottom<=size.second) { "Focus widget: $bounds" }
                    }
                }
                captureUi("v2-w-$name",view)
            }
        }
    }
}
