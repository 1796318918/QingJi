package com.chimafok.todo.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class Appearance(val label:String) {
    NIGHT("深色"), DAY("浅色"), SYSTEM("跟随系统");

    companion object {
        var current by mutableStateOf(NIGHT)
            private set
        var light by mutableStateOf(false)
            private set

        var accent by mutableIntStateOf(0)
            private set

        fun load(context: Context) {
            accent=context.getSharedPreferences("display",0).getInt("accent",0).coerceIn(0,5)
            val choice=context.getSharedPreferences("display",0).getString("theme",null)
            current=entries.firstOrNull { it.name==choice } ?: NIGHT
            light=current==DAY || current==SYSTEM &&
                context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_NO
        }

        fun set(context:Context,mode:Appearance) {
            context.getSharedPreferences("display",0).edit().putString("theme",mode.name).apply()
            load(context)
            com.chimafok.todo.TodayWidget.refresh(context)
        }
    }
}

internal fun tone(dark:Long,light:Long) = Color(if(Appearance.light) light else dark)
internal val PaperText get() = tone(0xFFFFFFFF,0xFF19201D)
private val nights=longArrayOf(0xFFC4FA70,0xFF86D3FF,0xFFC1ADFF,0xFFFFCF70,0xFFFF997B,0xFFFFA0CE)
private val days=longArrayOf(0xFF326829,0xFF12608C,0xFF6943A7,0xFF875607,0xFFA2391F,0xFFA32765)
internal fun accentAt(i:Int)=tone(nights[i],days[i])
internal val Lime get() = accentAt(Appearance.accent)

@Composable
internal fun Palette(current:Int,choose:(Int)->Unit) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        listOf("青柠绿","冰川蓝","薰衣草紫","琥珀金","珊瑚橙","玫瑰粉").forEachIndexed { i,label ->
            Box(Modifier.weight(1f).height(48.dp).clip(CircleShape).tap(label) { choose(i) },Alignment.Center) {
                val radius by androidx.compose.animation.core.animateDpAsState(if(i==current) 36.dp else 28.dp,bounce(),label="accent")
                Box(Modifier.size(radius).background(accentAt(i),CircleShape),Alignment.Center) {
                    if(current==i) Text("✓",color=Ink)
                }
            }
        }
    }
}
internal val Ink get() = tone(0xFF0D0D0F,0xFFF5F6F1)
internal val Panel get() = tone(0xFF1B1B1F,0xFFFFFFFF)
internal val Muted get() = tone(0xFFADAEB6,0xFF626A65)
internal val Subtle get() = tone(0xFF2A2A30,0xFFE7EBE4)

@Composable
internal fun ThemeChooser() {
    val app=LocalContext.current.applicationContext
    Text("外观",fontSize=20.sp)
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Appearance.entries.forEach {
            Pill(it.label,Appearance.current==it) { Appearance.set(app,it) }
        }
    }
    Palette(Appearance.accent) {
        app.getSharedPreferences("display",0).edit().putInt("accent",it).apply()
        Appearance.load(app)
        com.chimafok.todo.TodayWidget.refresh(app)
    }
}
