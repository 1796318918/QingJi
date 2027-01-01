package com.chimafok.todo

import android.os.Bundle
import android.content.Intent
import android.content.Context
import android.content.res.Configuration
import java.util.Locale
import androidx.activity.viewModels
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.chimafok.todo.ui.QingApp
import com.chimafok.todo.ui.TodoViewModel
import com.chimafok.todo.ui.theme.TodoTheme

class MainActivity : ComponentActivity() {
    private val todoViewModel: TodoViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.getBoolean("externalDocumentFlow") == true) {
            todoViewModel.externalDocumentFlow = true
            todoViewModel.destination = com.chimafok.todo.ui.Destination.SETTINGS
        }
        todoViewModel.externalImageFlow = savedInstanceState?.getBoolean("externalImageFlow") == true
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        if (savedInstanceState == null) openNotification(intent)
        setContent {
            com.chimafok.todo.i18n.LocalizedContent {
                val light=com.chimafok.todo.ui.Appearance.light
                androidx.compose.runtime.SideEffect {
                    androidx.core.view.WindowCompat.getInsetsController(window,window.decorView).apply {
                        isAppearanceLightStatusBars=light
                        isAppearanceLightNavigationBars=light
                    }
                }
                TodoTheme { QingApp(todoViewModel) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        com.chimafok.todo.i18n.I18n.refreshSystem()
        todoViewModel.onForeground()
    }

    override fun onStop() {
        todoViewModel.memos.flush()
        super.onStop()
    }

    override fun onRestart() {
        super.onRestart()
        if (!todoViewModel.externalDocumentFlow && !todoViewModel.externalImageFlow) todoViewModel.goHome()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("externalImageFlow", todoViewModel.externalImageFlow)
        outState.putBoolean("externalDocumentFlow", todoViewModel.externalDocumentFlow)
        super.onSaveInstanceState(outState)
    }

    private fun openNotification(source: Intent) {
        todoViewModel.widgetAdd=source.action=="app.qingji.NEW"
        if (source.action in setOf("app.qingji.HEAT","app.qingji.TIMELINE","app.qingji.FOCUS","app.qingji.PLAY") &&
            isWidgetLaunch(this,source)) {
            todoViewModel.openWidget(requireNotNull(source.action).substringAfterLast('.'),
                source.getStringExtra("task"),source.getLongExtra("revision",-1L),source.getStringExtra("day"))
            return
        }
        val weigh = source.action == "app.qingji.WEIGH"
        if (source.action == "app.qingji.OPEN" || weigh) {
            todoViewModel.openReminder(source.getStringExtra("task"),
                source.getLongExtra("revision", -1), weigh)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        todoViewModel.goHome()
        openNotification(intent)
    }
}
