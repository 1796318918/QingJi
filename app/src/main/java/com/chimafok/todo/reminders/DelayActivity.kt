package com.chimafok.todo.reminders

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.chimafok.todo.ui.ClockDialog
import com.chimafok.todo.ui.theme.TodoTheme
import java.time.LocalTime
import kotlinx.coroutines.launch

class DelayActivity:ComponentActivity() {
    private var applying=false
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val id=intent.getStringExtra("id") ?: return finish()
        val key=intent.getStringExtra("key") ?: return finish()
        setContent {
            TodoTheme {
                ClockDialog(LocalTime.of(1,0),{ if(!applying) finish() },true) { value ->
                    if(!applying) {
                        applying=true
                        lifecycleScope.launch {
                            try {
                                ReminderRuntime.postpone(id,key,value.hour*60+value.minute)
                                finish()
                            } catch(e:Exception) {
                                applying=false
                                Toast.makeText(this@DelayActivity,"延后失败，请重试",Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        }
    }
}
