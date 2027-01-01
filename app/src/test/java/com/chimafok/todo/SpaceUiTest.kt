package com.chimafok.todo

import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.chimafok.todo.data.*
import com.chimafok.todo.domain.TaskStatus
import com.chimafok.todo.reminders.ReminderRuntime
import com.chimafok.todo.ui.Appearance
import com.chimafok.todo.ui.completions
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpaceUiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val fixtures=mutableListOf<String>()
    private val db get()=ReminderRuntime.database
    @After fun reset() {
        ReminderRuntime.alerts.stopTimer()
        Appearance.set(ui.activity,Appearance.NIGHT)
        runBlocking { for(id in fixtures) db.dao().task(id)?.let { TaskRepository(db).trash(id,it.revision) } }
    }
    private fun settle() { ui.waitForIdle(); ui.mainClock.advanceTimeBy(800); ui.waitForIdle() }
    private fun capture(name:String) { settle(); ui.runOnIdle { captureUi(name,ui.activity.window.decorView) } }

    @Test @Config(qualifiers="zh-rCN-w891dp-h411dp-land-xhdpi")
    fun landscapeClock() {
        showSpace("wide54")
        assertTrue(ui.activity.window.decorView.width>ui.activity.window.decorView.height)
        ui.onNodeWithText("开始专注").assertIsDisplayed()
    }

    private fun showSpace(name:String) {
        settle()
        ui.mainClock.autoAdvance=false
        try {
            ui.onNodeWithContentDescription("专注空间").performClick()
            val record=System.getenv("QING_RECORD")=="yes"
            fun frame(n:Int) {
                ui.mainClock.advanceTimeBy(32)
                if(record) ui.runOnIdle { captureUi("$name-$n",ui.activity.window.decorView) }
            }
            repeat(35,::frame)
            ui.runOnIdle { captureUi(name,ui.activity.window.decorView) }
            ui.onNodeWithContentDescription("25:00").assertExists()
            if(record) {
                // Deliberately record interactions on the idle face: the host's wall
                // clock advances while recording, independently of Compose frame time.
                val face=ui.onNodeWithContentDescription("25:00")
                face.performTouchInput { down(androidx.compose.ui.geometry.Offset(width*.24f,height*.43f)) }
                for(n in 35 until 58) {
                    face.performTouchInput { moveTo(androidx.compose.ui.geometry.Offset(width*(.24f+.023f*(n-35)),height*.43f)) }
                    frame(n)
                }
                face.performTouchInput { up() }
                for(n in 58 until 83) frame(n)
                ui.onNodeWithText("45 分").performClick()
                for(n in 83 until 110) frame(n)
                ui.onNodeWithText("15 分").performClick()
                for(n in 110 until 135) frame(n)
                ui.onNodeWithText("25 分").performClick()
                ui.mainClock.advanceTimeBy(680)
            }
        } finally { ui.mainClock.autoAdvance=true }
    }

    @Test fun widgetAndFocusCalendar() {
        val day=LocalDate.now()
        val zone=ZoneId.systemDefault()
        val rows=runBlocking {
            val journal=Journal(db)
            for(title in listOf("阅读二十分钟","整理实验笔记","夜跑三公里")) {
                fixtures+=journal.schedule(null,title,"",false,day,null,null,1,emptySet())
            }
            val task=requireNotNull(db.dao().task(fixtures.first()))
            TaskRepository(db).setStatus(task.id,task.revision,TaskStatus.COMPLETED)
            db.journal().snapshot()
        }
        assertEquals(1,completions(rows,zone)[day]?.size)
        ui.runOnIdle {
            val host=FrameLayout(ui.activity)
            val widget=TodayWidget.render(ui.activity,rows,310,158).apply(ui.activity,host)
            assertEquals("1 / 3",widget.findViewById<TextView>(R.id.widget_count).text.toString())
            assertEquals("整理实验笔记",widget.findViewById<TextView>(R.id.widget_name).text.toString())
            widget.measure(View.MeasureSpec.makeMeasureSpec(660,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(315,View.MeasureSpec.EXACTLY))
            widget.layout(0,0,660,315)
            captureUi("widget54",widget)
            val small=TodayWidget.render(ui.activity,rows,130,130).apply(ui.activity,host)
            val spec=View.MeasureSpec.makeMeasureSpec(280,View.MeasureSpec.EXACTLY)
            small.measure(spec,spec)
            small.layout(0,0,280,280)
            captureUi("small54",small)
        }
        showSpace("focus54")
        ui.onNodeWithText("开始专注").performClick()
        ui.waitUntil(5000) { ReminderRuntime.alerts.clock.value!=null }
        settle()
        capture("run54")
        ui.onNodeWithText("暂停").performClick()
        assertTrue(ReminderRuntime.alerts.clock.value!!.paused>0)
        ui.onNodeWithText("继续").performClick()
        ui.waitUntil(5000) { ReminderRuntime.alerts.clock.value?.paused==0L }
        settle()
        ui.onNodeWithContentDescription("结束").performClick()
        ui.onNodeWithContentDescription("返回").performClick()
        settle()
        ui.onNodeWithText("日历").assertDoesNotExist()
        ui.onNodeWithContentDescription("展开热力图").performClick()
        capture("calendar54")
        ui.onNodeWithText("完成 1 项").assertIsDisplayed()
        ui.onNodeWithText("整理实验笔记").assertIsDisplayed()
        ui.onNodeWithContentDescription("收起热力图").performClick()
        settle()
        ui.onNodeWithContentDescription("设置").performClick()
        settle()
        ui.onNodeWithText("浅色").performClick()
        assertTrue(Appearance.light)
        ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        ui.onNodeWithText("今日").performClick()
        capture("light54")
    }
}
