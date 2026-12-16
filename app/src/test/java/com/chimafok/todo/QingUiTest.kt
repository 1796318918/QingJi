package com.chimafok.todo

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.chimafok.todo.data.*
import com.chimafok.todo.reminders.ReminderRuntime
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QingUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun capture(name:String) = ui.runOnIdle { captureUi(name,ui.activity.window.decorView) }

    @Test fun todayEntryAndChart() {
        ui.onNodeWithText("今天").assertIsDisplayed()
        ui.onNodeWithContentDescription("新增").performClick()
        ui.onNodeWithText("待办").performClick()
        ui.onNodeWithText("时间").performClick()
        ui.onNodeWithTag("time_dial").assertIsDisplayed()
        ui.onNodeWithTag("time_hour_input").assertDoesNotExist()
        ui.onNodeWithTag("time_input_mode").performClick()
        ui.onNodeWithTag("time_hour_input").assertIsDisplayed()
        ui.onNodeWithTag("time_dial_mode").performClick()
        ui.onNodeWithTag("time_dial").assertIsDisplayed()
        ui.onNodeWithTag("cancel_time").performClick()
        ui.onNodeWithText("记录体重").performClick()
        ui.onNodeWithText("仅记录时间，不发送提醒").assertDoesNotExist()
        ui.onNode(hasText("允许通知") or hasText("开启到点提醒")).assertExists()
        ui.onNodeWithContentDescription("清除时间").performClick()
        ui.onNodeWithText("保存").performClick()
        ui.waitUntil(8000) { ui.onAllNodes(isRoot()).fetchSemanticsNodes().size == 1 }
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(600)
        val database = ReminderRuntime.database
        val journal = database.journal()
        val repo = Journal(database)
        val day = LocalDate.now()
        runBlocking {
            val weight = database.dao().allTasks().first { it.dueDate == day && it.taskKind=="WEIGHT" }
            repo.schedule(Entry(weight, database.dao().occurrence(weight.id)?.seriesId, true),
                "记录体重", "", true, day, java.time.LocalTime.of(8,0),
                com.chimafok.todo.domain.RecurrenceFrequency.DAILY, 1, emptySet())
            for ((label,time) in listOf("整理工作计划" to "09:30", "取快递" to "14:00",
                    "沿河慢跑" to "19:00", "晨间拉伸" to "07:30", "读书 20 分钟" to "07:00")) {
                repo.schedule(null,label,"",false,day,java.time.LocalTime.parse(time),null,1,emptySet())
            }
            val tasks = TaskRepository(database)
            database.dao().allTasks().filter { it.dueTime?.hour == 7 && it.deletedAt == null }.forEach {
                tasks.setStatus(it.id,it.revision,com.chimafok.todo.domain.TaskStatus.COMPLETED)
            }
        }
        ui.waitUntil(8000) { ui.onAllNodesWithText("2 / 6").fetchSemanticsNodes().isNotEmpty() }
        ui.mainClock.advanceTimeBy(1000)
        capture("today")
        val weighing = runBlocking {
            database.dao().allTasks().first { it.taskKind=="WEIGHT" && it.dueDate==day }
        }
        fun deliver(action:String) {
            val tap = android.content.Intent(action)
                .putExtra("task",weighing.id).putExtra("revision",weighing.revision)
            ui.runOnUiThread {
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                    .callActivityOnNewIntent(ui.activity,tap)
            }
            ui.waitForIdle()
            ui.mainClock.advanceTimeBy(550)
        }
        ui.onNodeWithText("趋势").performClick()
        deliver("app.qingji.OPEN")
        ui.onNodeWithText("今天").assertIsDisplayed()
        ui.onNodeWithTag("weightInput").assertDoesNotExist()
        capture("landing")
        deliver("app.qingji.WEIGH")
        ui.onNodeWithTag("weightInput").assertIsDisplayed().performTextReplacement("68.6")
        ui.onNodeWithText("保存").performClick()
        ui.waitUntil(8000) { ui.onAllNodes(isRoot()).fetchSemanticsNodes().size == 1 }
        ui.onNodeWithText("趋势").performClick()
        ui.onNodeWithText("68.6").assertIsDisplayed()
        ui.waitForIdle()
        runBlocking {
            for (i in 1..32) journal.save(Weight(LocalDate.now().minusDays(i.toLong()), 686 + i/2 + (4 * kotlin.math.sin(i*.97) + 2 * kotlin.math.sin(i*1.53)).toInt(), 1L))
        }
        ui.onNodeWithText("7天").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("全部").performClick()
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(1200)
        capture("trend")
        ui.onNodeWithText("历史记录").performScrollTo().performClick()
        ui.onNodeWithText("今日").performClick()
        ui.onNodeWithText("3 / 6").assertIsDisplayed()
        ui.onAllNodesWithContentDescription("完成任务")[0].performClick()
        ui.waitUntil(8000) { ui.onAllNodesWithText("4 / 6").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("已完成   4").performClick()
        ui.onAllNodesWithContentDescription("撤销完成")[0].performClick()
        ui.waitUntil(8000) { ui.onAllNodesWithText("3 / 6").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("设置").performClick()
        ui.onNodeWithText("测试通知").assertDoesNotExist()
        ui.onNodeWithText("到点提醒").assertIsDisplayed()
        ui.onNodeWithText("专注倒计时").assertIsDisplayed()
        ui.onNodeWithTag("export_backup").assertExists()
    }
}

internal fun captureUi(name: String, view: android.view.View) {
    val folder = System.getenv("QING_PREVIEW_DIR") ?: return
    val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
    view.draw(android.graphics.Canvas(bitmap))
    java.io.File(folder, "$name.png").outputStream().use {
        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
    }
    bitmap.recycle()
}
