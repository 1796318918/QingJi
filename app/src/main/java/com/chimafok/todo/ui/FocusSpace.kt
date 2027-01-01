package com.chimafok.todo.ui

import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Edit
import androidx.activity.compose.BackHandler
import com.chimafok.todo.data.TaskRepository
import com.chimafok.todo.domain.TaskStatus
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.chimafok.todo.data.Entry
import com.chimafok.todo.reminders.*
import java.time.LocalTime
import kotlinx.coroutines.*
import kotlin.math.*

@Composable
private fun FocusControls(wide:Boolean,minutes:Int,choose:(Int)->Unit,custom:()->Unit,live:Boolean,paused:Boolean,mode:FocusMode,
                          finish:()->Unit,action:()->Unit) {
    val choices:@Composable ()->Unit = {
        AnimatedVisibility(!live && mode==FocusMode.COUNTDOWN) {
            Row(Modifier.width(if(wide) 286.dp else 310.dp).clip(CircleShape).background(Panel.copy(.78f))
                .border(1.dp,Rim,CircleShape).padding(4.dp)) {
                val options=listOf(15,25,45,0)
                for(n in options) {
                    val active=if(n==0) minutes !in options else minutes==n
                    val bg by animateColorAsState(if(active) PaperText.copy(.14f) else Color.Transparent,label="length")
                    Box(Modifier.weight(1f).height(42.dp).clip(CircleShape).background(bg)
                        .tap { if(n==0) custom() else choose(n) }, Alignment.Center) {
                        Text(when { n!=0->"$n 分"; active->"$minutes 分"; else->"自定义" },
                            fontSize=14.sp,color=if(active) Lime else Muted,maxLines=1)
                    }
                }
            }
        }
    }
    val actions:@Composable ()->Unit = {
        Row(horizontalArrangement=Arrangement.spacedBy(14.dp),verticalAlignment=Alignment.CenterVertically) {
            if(live) Box(Modifier.size(60.dp).clip(CircleShape).background(Panel.copy(.93f))
                .border(1.dp,Rim,CircleShape).tap("结束",finish).semantics { contentDescription="结束" },Alignment.Center) {
                Box(Modifier.size(15.dp).background(PaperText,androidx.compose.foundation.shape.RoundedCornerShape(3.dp)))
            }
            Row(Modifier.width(if(live) 154.dp else if(wide) 158.dp else 196.dp).height(60.dp).clip(CircleShape)
                .background(Citrus).tap(action=action),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
                if(live && !paused) Canvas(Modifier.size(20.dp)) {
                    for(ratio in listOf(.32f,.68f)) drawLine(Ink,Offset(size.width*ratio,size.height*.19f),
                        Offset(size.width*ratio,size.height*.81f),3.4.dp.toPx(),StrokeCap.Round)
                } else Icon(Icons.Default.PlayArrow,null,Modifier.size(24.dp),Ink)
                Spacer(Modifier.width(8.dp))
                Text(when { paused->"继续"; live->"暂停"; else->"开始专注" },
                    fontWeight=FontWeight.SemiBold,color=Ink,fontSize=17.sp)
            }
        }
    }
    if(wide) Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
        choices()
        if(!live && mode==FocusMode.COUNTDOWN) Spacer(Modifier.width(22.dp))
        actions()
    } else Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(20.dp)) {
        choices()
        actions()
    }
}

@Composable
internal fun FocusSpace(entries:List<Entry>,epoch:Int,close:()->Unit) {
    val context=androidx.compose.ui.platform.LocalContext.current.applicationContext
    val prefs=remember { context.getSharedPreferences("display",0) }
    var scene by remember { mutableStateOf(Scene.entries.firstOrNull { it.name==prefs.getString("scene",null) } ?: Scene.STARS) }
    var themes by remember { mutableStateOf(false) }
    val alerts=ReminderRuntime.alerts
    val live by alerts.clock.collectAsStateWithLifecycle()
    val timer=live
    val paused=(timer?.paused ?: 0)>0
    var minutes by rememberSaveable { mutableIntStateOf(25) }
    var picker by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var selectedMode by rememberSaveable { mutableStateOf(FocusMode.COUNTDOWN) }
    var selected by rememberSaveable { mutableStateOf("") }
    var idea by rememberSaveable { mutableStateOf(false) }
    var chooseTask by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var minimal by rememberSaveable { mutableStateOf(false) }
    val last by alerts.finished.collectAsStateWithLifecycle()
    val result=last.takeIf { timer==null }
    val ended=result!=null
    val scope=rememberCoroutineScope()
    val lowPower=remember(epoch) { alerts.powerSaving() }
    val id=timer?.taskId ?: result?.taskId ?: selected
    val task=entries.firstOrNull { it.task.id==id }?.task
    val free=id.isBlank()
    val valid=free || (task!=null && task.status!=TaskStatus.COMPLETED &&
        task.revision==(timer?.revision ?: result?.revision ?: task.revision))
    val canComplete=valid && task!=null && task.taskKind!="WEIGHT" && entries.none { it.task.parentId==id }
    val title=task?.title ?: if(free) "自由专注" else "任务已变更"
    val mode=timer?.mode ?: result?.mode ?: selectedMode
    val watch=mode==FocusMode.STOPWATCH
    fun clockValue():Long=when {
        timer==null -> 0L
        watch -> timer.elapsed()
        else -> timer.left()
    }
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val value by key(timer?.token) { produceState(clockValue(),timer?.token,epoch,lifecycle) {
        if(timer==null || paused) return@produceState
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while(isActive) {
                val ms=clockValue()
                value=ms
                if(!watch && ms<=0) {
                    alerts.stopTimer(timer.token)
                    break
                }
                delay(if(watch) 1000L-ms%1000L else (ms%1000L).takeIf { it>0 } ?: 1000L)
            }
        }
    } }
    val seconds=when {
        timer!=null && watch -> value/1000
        timer!=null -> (value+999)/1000
        ended || watch -> 0L
        mode==FocusMode.POMODORO -> 1500L
        else -> minutes*60L
    }
    val digits=clockDigits(seconds)
    var played by rememberSaveable { mutableStateOf<String?>(null) }
    val finish=remember { Animatable(if(ended && played==result?.sessionId) 1f else 0f) }
    LaunchedEffect(ended,timer?.token,lowPower) {
        if(timer==null) minimal=false
        if(result!=null && !lowPower && played!=result.sessionId) {
            played=result.sessionId
            finish.animateTo(1f,tween(760,easing=LinearEasing))
        } else finish.snapTo(if(ended) 1f else 0f)
    }
    fun leave() {
        if(result!=null) alerts.finished.compareAndSet(result,null)
        close()
    }
    BackHandler { leave() }
    fun change(block:suspend ()->Unit) {
        if(busy) return
        busy=true;error=null
        scope.launch {
            try { block() }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) { error="操作失败，请检查任务状态" }
            finally { busy=false }
        }
    }
    fun begin(kind:FocusMode=mode) {
        if(!valid) { error="请选择有效任务"; return }
        val round=when {
            timer!=null -> timer.round
            result==null -> 1
            kind==FocusMode.BREAK -> result.round
            kind==FocusMode.POMODORO && (result.mode==FocusMode.BREAK ||
                result.elapsed()+1000>=result.duration) -> result.round+1
            else -> result.round
        }
        val duration=when(kind) {
            FocusMode.COUNTDOWN -> result?.duration ?: (minutes*60_000L)
            FocusMode.STOPWATCH -> 0L
            FocusMode.POMODORO -> 25*60_000L
            FocusMode.BREAK -> (result?.breakMinutes ?: 5)*60_000L
        }
        change {
            ReminderRuntime.startCountdown(id,task?.revision ?: 0L,System.currentTimeMillis()+duration.coerceAtLeast(1200),
                duration,kind,round,timer?.token)
        }
    }
    val progress=when {
        ended -> 1f
        timer==null -> 0f
        watch -> (value%3_600_000L)/3_600_000f
        else -> 1f-value.toFloat()/timer.duration.coerceAtLeast(1L)
    }
    val controls:@Composable (Boolean)->Unit = { wide ->
        if(result!=null) {
            FocusSummary(result,wide,canComplete,valid,::begin,{
                change {
                    TaskRepository(ReminderRuntime.database).setStatus(result.taskId,result.revision,TaskStatus.COMPLETED)
                    leave()
                }
            },::leave)
        } else {
            FocusControls(wide,minutes,{ minutes=it },{picker=true},timer!=null,paused,mode,{
                if(timer!=null) alerts.stopTimer(timer.token)
            }) {
                if(timer!=null && !paused) alerts.pauseTimer(timer.token) else begin()
            }
        }
        error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(tone(0xFF070A0B,0xFFF3F6F1))) {
        val wide=maxWidth>maxHeight
        val w=maxWidth
        val h=maxHeight
        Crossfade(scene,Modifier.matchParentSize(),animationSpec=tween(480),label="clock style") { style ->
            val frozen=paused || lowPower || ended
            if(style==Scene.STARS) ParticleClock(digits,wide,frozen,Modifier.fillMaxSize(),finish.asState())
            else ArtClock(style,digits,frozen,progress,Modifier.fillMaxSize(),finish.asState())
        }
        if(minimal) Box(Modifier.matchParentSize().tap("显示控制") { minimal=false })
        val status=when {
            ended && !free -> title
            ended -> if(mode==FocusMode.BREAK) "休息结束" else "本轮结束"
            paused -> "已暂停"
            mode==FocusMode.BREAK -> "休息 · 第 ${timer?.round} 轮"
            timer!=null && mode==FocusMode.POMODORO -> "第 ${timer.round} 轮 · $title"
            timer!=null -> if(watch && free) "正计时" else title
            else -> "专注空间"
        }
        AnimatedVisibility(!minimal,Modifier.fillMaxWidth().align(Alignment.TopCenter),enter=fadeIn(),exit=fadeOut()) {
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=if(wide) 4.dp else 12.dp),
                verticalAlignment=Alignment.CenterVertically) {
                IconButton(::leave) { Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回",tint=PaperText) }
                if(timer==null && !ended) {
                    Box(Modifier.weight(1f),contentAlignment=Alignment.Center) {
                        FocusModes(selectedMode) { selectedMode=it;error=null }
                    }
                } else Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
                    Box(Modifier.size(7.dp).background(Lime,CircleShape))
                    Spacer(Modifier.width(9.dp))
                    Text(status,color=PaperText,fontSize=15.sp,fontWeight=FontWeight.Medium,letterSpacing=2.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                if(timer!=null) IconButton({ idea=true }) {
                    Icon(Icons.Default.Edit,"临时想法",Modifier.size(21.dp),tint=PaperText)
                }
                if(timer!=null) Box(Modifier.size(48.dp).clip(CircleShape).tap("隐藏控制") { minimal=true },Alignment.Center) {
                    Canvas(Modifier.size(18.dp)) {
                        for(i in 0..3) {
                            val x=if(i%2==0) 0f else size.width
                            val y=if(i<2) 0f else size.height
                            val corner=Offset(x,y)
                            drawLine(PaperText,corner,Offset(x*.44f+center.x*.56f,y),1.5.dp.toPx(),StrokeCap.Round)
                            drawLine(PaperText,corner,Offset(x,y*.44f+center.y*.56f),1.5.dp.toPx(),StrokeCap.Round)
                        }
                    }
                }
                Box {
                    IconButton({themes=true}) {
                        Canvas(Modifier.size(23.dp).semantics { contentDescription="切换主题" }) {
                            for(i in 0..2) {
                                val a=(i*2.0944f-1.571f)
                                drawCircle(if(i==0)Lime else PaperText,size.width*.235f,center+
                                    Offset(cos(a),sin(a))*size.width*.259f,style=Stroke(1.6.dp.toPx()))
                            }
                        }
                    }
                    DropdownMenu(expanded=themes,onDismissRequest={themes=false},containerColor=Panel) {
                        Scene.entries.forEach { style ->
                            DropdownMenuItem(text={Text(style.label,color=if(style==scene) Lime else PaperText)},
                                leadingIcon={ Box(Modifier.size(13.dp).background(when(style) {
                                    Scene.STARS->Lime
                                    Scene.SAND->Color(0xffe8ac59)
                                    Scene.AURORA->Color(0xff36d5ce)
                                    Scene.INK->Color(0xffdf5d48)
                                },CircleShape)) },onClick={
                                    scene=style
                                    prefs.edit().putString("scene",style.name).apply()
                                    themes=false
                                })
                        }
                    }
                }
            }
        }
        if(timer==null && !minimal) {
            // Short landscape screens leave the center free for the hourglass numerals.
            Box(Modifier.align(if(wide) Alignment.TopStart else Alignment.TopCenter)
                .padding(top=if(wide) 62.dp else 76.dp,start=if(wide) 12.dp else 0.dp)
                .widthIn(max=w*(if(wide) .24f else .76f)).clip(CircleShape).background(Panel.copy(.67f)).tap {
                    if(ended) {
                        selected=if(valid) id else ""
                        selectedMode=if(mode==FocusMode.BREAK) FocusMode.POMODORO else mode
                        alerts.finished.compareAndSet(result,null)
                    } else chooseTask=true
                    error=null
                }.heightIn(min=44.dp).padding(horizontal=16.dp),contentAlignment=Alignment.Center) {
                Text(when {
                    ended -> "选择模式"
                    !free -> title
                    !wide && mode==FocusMode.POMODORO -> "25 分专注 · 5 分休息  ＋"
                    else -> "绑定任务  ＋"
                },fontSize=15.sp,color=PaperText,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
        val filled=animateFloatAsState(progress.coerceIn(0f,1f),tween(650),label="progress")
        if(timer!=null && !minimal && !watch && scene!=Scene.SAND) Canvas(Modifier.align(Alignment.TopCenter)
            .padding(top=h*(if(wide) .685f else .584f)).width(minOf(w*.48f,290.dp)).height(6.dp)) {
            val end=Offset(size.width,center.y)
            val dot=Offset(size.width*filled.value,center.y)
            drawLine(PaperText.copy(.15f),Offset(0f,center.y),end,1.dp.toPx())
            drawLine(Lime,Offset(0f,center.y),dot,1.dp.toPx())
            drawCircle(Lime,2.3.dp.toPx(),dot)
        }
        AnimatedVisibility(!minimal,modifier=Modifier.align(Alignment.BottomCenter)
            .padding(bottom=if(wide || ended) h*.052f else h*.09f),
            enter=fadeIn()+slideInVertically(bounce()){it/3},exit=fadeOut()+slideOutVertically{it/3}) {
            Column(horizontalAlignment=Alignment.CenterHorizontally) { controls(wide && w>500.dp) }
        }
    }
    if(idea) CaptureIdea { idea=false }
    if(chooseTask) ChooseFocus(entries,{ chooseTask=false }) { selected=it; chooseTask=false;error=null }
    if(picker) ClockDialog(LocalTime.of(minutes/60,minutes%60),{ picker=false },true,focus=true) {
        minutes=it.hour*60+it.minute; picker=false
    }
}
