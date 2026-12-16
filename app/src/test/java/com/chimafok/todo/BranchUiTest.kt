package com.chimafok.todo

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.chimafok.todo.data.*
import com.chimafok.todo.domain.TaskStatus
import com.chimafok.todo.reminders.ReminderRuntime
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="zh-rCN-w400dp-h890dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BranchUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val db get() = ReminderRuntime.database
    private val day = LocalDate.now()
    private fun settle() {
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(1050)
        ui.waitForIdle()
    }
    private fun save() {
        ui.onNodeWithText("保存").performScrollTo().performClick()
        ui.waitUntil(8000) { ui.onAllNodes(isRoot()).fetchSemanticsNodes().size==1 }
        settle()
    }

    @After fun cleanup() = runBlocking {
        val tasks = TaskRepository(db)
        db.dao().allTasks().filter { it.deletedAt==null && it.parentId==null && it.title in setOf("联络客户","整理书房") }
            .forEach { tasks.trash(it.id,it.revision) }
    }

    @Test fun createExpandSwipeAndEdit() {
        val root=runBlocking {
            Journal(db).schedule(null,"整理书房","",false,day,null,null,1,emptySet(),
                plan=Plan(longTerm=true,start=day.minusDays(1),branches=listOf(
                    BranchDraft("分类书籍"),BranchDraft("收纳文件",LocalTime.of(18,30)),BranchDraft("清理桌面"))))
        }
        ui.onNodeWithContentDescription("新增").performClick()
        ui.onNodeWithText("待办").performClick()
        ui.onNodeWithTag("taskTitle").performTextInput("联络客户")
        ui.onNodeWithText("＋ 子任务").performClick()
        ui.onNodeWithTag("child-0").performTextInput("确认需求")
        ui.onNodeWithText("＋ 子任务").performClick()
        ui.onNodeWithTag("child-1").performTextInput("发送报价")
        save()
        ui.onNodeWithText("Today").assertIsDisplayed()
        ui.onNodeWithText("Long-term").assertIsDisplayed()
        ui.onNodeWithText("联络客户").performClick()
        settle()
        ui.onNodeWithText("确认需求").assertIsDisplayed()
        ui.onNodeWithText("确认需求").performClick()
        ui.onNodeWithText("删除").assertDoesNotExist()
        ui.onNodeWithText("联络客户").performClick()
        settle()
        ui.onNodeWithText("整理书房").performClick()
        settle()
        ui.onNodeWithText("分类书籍").assertIsDisplayed()
        val first=runBlocking { db.journal().children(root).first() }
        ui.onNodeWithTag("row-${first.id}").performTouchInput { swipeRight() }
        settle()
        ui.waitUntil(6000) { runBlocking { db.dao().task(first.id)?.status==TaskStatus.COMPLETED } }
        settle()
        ui.runOnIdle { captureUi("branches",ui.activity.window.decorView) }
        ui.onNodeWithText("1 / 3",substring=true).assertExists()
        val second=runBlocking { db.journal().children(root)[1] }
        ui.onNodeWithTag("row-${second.id}").performTouchInput { swipeLeft() }
        settle()
        ui.onNodeWithText("编辑子任务").assertIsDisplayed()
        val panel=org.robolectric.shadows.ShadowDialog.getLatestDialog()?.window?.decorView
        if (panel!=null) ui.runOnIdle { captureUi("time-chip",panel) }
        ui.onNodeWithContentDescription("清除时间").performClick()
        settle()
        ui.onNodeWithContentDescription("清除时间").assertDoesNotExist()
        save()
        ui.waitUntil(4000) { runBlocking { db.dao().task(second.id)!!.revision>second.revision } }
        Assert.assertNull(runBlocking { db.dao().task(second.id)?.dueTime })
    }
}
