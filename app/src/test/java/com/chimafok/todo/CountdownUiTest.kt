package com.chimafok.todo

import android.Manifest
import android.app.NotificationManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.chimafok.todo.data.Journal
import com.chimafok.todo.reminders.ReminderRuntime
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CountdownUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private var fixtureId: String? = null

    @After fun removeFixture() = runBlocking {
        // The process-wide Room owner is shared by Compose tests in this sandbox.
        val db = ReminderRuntime.database
        fixtureId?.let { id ->
            db.dao().task(id)?.let { task -> com.chimafok.todo.data.TaskRepository(db).trash(id, task.revision) }
        }
        Unit
    }

    @Test fun timerIsIndependentFromOptInAndCanBeStopped() {
        val app = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = Shadows.shadowOf(app.getSystemService(NotificationManager::class.java))
        val alerts = ReminderRuntime.alerts
        assertNull(alerts.session.value)
        fixtureId = runBlocking {
            Journal(ReminderRuntime.database).schedule(null,"整理书桌","",false,
                LocalDate.now(),null,null,1,emptySet())
        }
        ui.waitUntil(8000) { ui.onAllNodesWithText("整理书桌").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("整理书桌").performClick()
        ui.onNodeWithText("倒计时").assertDoesNotExist()
        ui.onNodeWithContentDescription("更多").performClick()
        ui.onNodeWithText("倒计时").performClick()
        ui.onNodeWithText("15 分").performClick()
        ui.onNodeWithText("开始倒计时").performClick()
        ui.waitUntil(8000) { ui.onAllNodes(isRoot()).fetchSemanticsNodes().size == 1 && alerts.clock.value != null }
        ui.mainClock.advanceTimeBy(700)
        ui.onNodeWithContentDescription("返回").performClick()
        ui.mainClock.advanceTimeBy(700)
        ui.onNodeWithText("普通计时通知").assertIsDisplayed()
        ui.runOnIdle { captureUi("focus",ui.activity.window.decorView) }
        assertEquals(1,manager.allNotifications.size)
        assertTrue(alerts.clock.value!!.until - System.currentTimeMillis() in 850_000L..900_000L)
        assertNull(alerts.session.value)
        val intent = Shadows.shadowOf(manager.allNotifications.single().contentIntent).savedIntent
        fun tapNotice() {
            ui.runOnUiThread {
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                    .callActivityOnNewIntent(ui.activity,android.content.Intent(intent))
            }
            ui.waitForIdle()
            ui.mainClock.advanceTimeBy(900)
            ui.onNodeWithText("今天").assertIsDisplayed()
            ui.onNodeWithText("编辑待办").assertDoesNotExist()
            ui.onNodeWithText("删除").assertDoesNotExist()
            ui.onNodeWithText("普通计时通知").assertIsDisplayed()
        }
        ui.onNodeWithText("趋势").performClick()
        tapNotice()
        ui.onNodeWithContentDescription("设置").performClick()
        tapNotice()
        ui.onNodeWithText("全部").performClick()
        tapNotice()
        ui.onNodeWithText("结束").performClick()
        assertNull(alerts.clock.value)
        assertTrue(manager.allNotifications.isEmpty())
        ui.onNodeWithContentDescription("设置").performClick()
        ui.onNodeWithText("开启到点提醒").performClick()
        ui.waitUntil(8000) { ui.onAllNodesWithText("全部停止").fetchSemanticsNodes().isNotEmpty() }
        assertNotNull(alerts.session.value)
        ui.onNodeWithText("息屏准时提醒").assertExists()
        ui.onNodeWithText("提醒记录").performScrollTo().performClick()
        ui.onNodeWithText("暂无提醒记录").assertExists()
        ui.onNodeWithText("提醒记录").performClick()
        ui.mainClock.advanceTimeBy(750)
        val panel = org.robolectric.shadows.ShadowDialog.getLatestDialog()?.window?.decorView
        if (panel != null) ui.runOnIdle { captureUi("alerts",panel) }
        ui.onNodeWithText("全部停止").performScrollTo().performClick()
        ui.waitUntil(8000) { alerts.session.value == null }
    }
}
