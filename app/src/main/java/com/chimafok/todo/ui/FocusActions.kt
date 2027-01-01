package com.chimafok.todo.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import com.chimafok.todo.data.Entry
import com.chimafok.todo.data.Memo
import com.chimafok.todo.data.eligiblePicks
import com.chimafok.todo.reminders.FocusMode
import com.chimafok.todo.reminders.ReminderRuntime
import com.chimafok.todo.reminders.TaskAlerts.Countdown
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.*

internal fun clockDigits(seconds:Long):String {
    val s=seconds.coerceIn(0L,359999L)
    return if(s>=3600) String.format(Locale.ROOT,"%d:%02d:%02d",s/3600,s/60%60,s%60)
        else String.format(Locale.ROOT,"%02d:%02d",s/60,s%60)
}

@Composable
internal fun FocusModes(mode:FocusMode,select:(FocusMode)->Unit) {
    Row(Modifier.widthIn(max=306.dp).clip(CircleShape).background(Panel.copy(.85f))
        .border(1.dp,Rim,CircleShape).padding(3.dp)) {
        for(option in listOf(FocusMode.COUNTDOWN,FocusMode.STOPWATCH,FocusMode.POMODORO)) {
            val active=mode==option
            val bg by animateColorAsState(if(active) Subtle else Panel.copy(.01f),label="mode")
            Box(Modifier.weight(1f).heightIn(min=46.dp).clip(CircleShape).background(bg)
                .semantics { selected=active }.tap { select(option) },Alignment.Center) {
                Text(option.label,color=if(active) Lime else Muted,fontSize=15.sp,
                    fontWeight=FontWeight.Medium,maxLines=1)
            }
        }
    }
}

@Composable
internal fun FocusSummary(ended:Countdown,wide:Boolean,canFinish:Boolean,canRepeat:Boolean,
                          next:(FocusMode)->Unit,mark:()->Unit,leave:()->Unit) {
    val work=ended.mode==FocusMode.POMODORO
    val rest=ended.mode==FocusMode.BREAK
    val done=ended.elapsed()+1000>=ended.duration
    val stats=when {
        rest -> "休息结束"
        work -> "第 ${ended.round} 轮  ·  "+clockDigits(ended.elapsed()/1000)
        else -> "本轮专注  "+clockDigits(ended.elapsed()/1000)
    }
    val choices:@Composable ()->Unit = {
        if(work && done && canRepeat) Pill("休息 ${ended.breakMinutes} 分",true) { next(FocusMode.BREAK) }
        if(canRepeat) Pill(if(rest) "下一轮" else "再来一轮",!canFinish && !(work && done)) {
            next(if(rest) FocusMode.POMODORO else ended.mode)
        }
        if(canFinish && !rest) Pill("完成任务",!work || !done,click=mark)
        Pill("查看下一件",click=leave)
    }
    if(wide) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=10.dp),
        horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally),verticalAlignment=Alignment.CenterVertically) {
        Text(stats,color=PaperText,fontSize=16.sp,modifier=Modifier.padding(end=6.dp))
        choices()
    } else Column(Modifier.fillMaxWidth().padding(horizontal=14.dp),horizontalAlignment=Alignment.CenterHorizontally,
        verticalArrangement=Arrangement.spacedBy(14.dp)) {
        Text(stats,color=PaperText,fontSize=20.sp,fontWeight=FontWeight.Medium)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally),
            verticalArrangement=Arrangement.spacedBy(8.dp)) { choices() }
    }
}

@Composable
internal fun CaptureIdea(close:()->Unit) {
    val app=androidx.compose.ui.platform.LocalContext.current
    val scope=rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    Dialog({ if(!busy) close() }) {
        val focus=remember { FocusRequester() }
        Surface(Modifier.fillMaxWidth(),color=Panel,shape=Soft,contentColor=PaperText) {
            Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Text("临时想法",fontSize=21.sp,fontWeight=FontWeight.SemiBold)
                BasicTextField(text,{ if(it.length<=Memo.BODY) text=it },
                    Modifier.fillMaxWidth().heightIn(min=76.dp).focusRequester(focus),
                    readOnly=busy,maxLines=6,textStyle=TextStyle(PaperText,18.sp),
                    cursorBrush=SolidColor(Lime),decorationBox={ inner ->
                        Box { if(text.isEmpty()) Text("先记下来…",color=Muted,fontSize=18.sp);inner() }
                    })
                if(failed) Text("保存失败，请重试",color=Lime)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Pill("取消") { if(!busy) close() }
                    Pill("存入备忘录",text.isNotBlank() && !busy,Modifier.weight(1f)) {
                        if(!busy && text.isNotBlank()) {
                            busy=true
                            scope.launch {
                                try {
                                    ReminderRuntime.database.memos().save(Memo(body=text.trim()))
                                    android.widget.Toast.makeText(app,"已存入备忘录",android.widget.Toast.LENGTH_SHORT).show()
                                    close()
                                } catch(e:CancellationException) { throw e }
                                catch(_:Exception) { failed=true }
                                finally { busy=false }
                            }
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}

@Composable
internal fun ChooseFocus(entries:List<Entry>,close:()->Unit,choose:(String)->Unit) {
    val today=LocalDate.now()
    val choices=remember(entries,today) {
        val names=entries.associate { it.task.id to it.task.title }
        eligiblePicks(entries,today).map { row ->
            val t=row.task
            val prefix=t.parentId?.let { names[it] }?.let { "$it  /  " }.orEmpty()
            t.id to prefix+t.title
        }
    }
    Dialog(close) {
        Surface(Modifier.fillMaxWidth().heightIn(max=456.dp),color=Panel,shape=Soft,contentColor=PaperText) {
            LazyColumn(contentPadding=PaddingValues(14.dp)) {
                item {
                    Text("绑定任务",Modifier.padding(10.dp),fontSize=21.sp,fontWeight=FontWeight.SemiBold)
                    Text("自由专注",Modifier.fillMaxWidth().clip(Soft).tap { choose("") }.padding(14.dp),color=Lime)
                }
                items(choices,key={ it.first }) { pair ->
                    Text(pair.second,Modifier.fillMaxWidth().clip(Soft).tap { choose(pair.first) }.padding(14.dp),
                        fontSize=16.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
            }
        }
    }
}
