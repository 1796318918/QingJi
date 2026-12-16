@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.chimafok.todo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chimafok.todo.data.*
import com.chimafok.todo.data.Entry
import com.chimafok.todo.domain.*
import com.chimafok.todo.reminders.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.*

internal val Lime = Color(0xFFC4FA70)
internal val Ink = Color(0xFF0D0D0F)
internal val Panel = Color(0xFF1B1B1F)
internal val Muted = Color(0xFFADAEB6)
internal val Subtle = Color(0xFF2A2A30)
internal val Soft = RoundedCornerShape(24.dp)
internal val dateFmt = DateTimeFormatter.ofPattern("M月d日 · E", Locale.CHINA)
internal fun <T> bounce() = spring<T>(dampingRatio = .76f, stiffness = 540f)

internal fun Modifier.tap(label: String? = null, action: () -> Unit) = composed {
    val view = LocalView.current
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) .945f else 1f, spring(.68f, 930f), label = "press")
    graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(source, ripple(), role = Role.Button, onClickLabel = label) {
            view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            action()
        }
}

@Composable
internal fun Pill(text: String, selected: Boolean = false, modifier: Modifier = Modifier, click: () -> Unit) {
    val bg by animateColorAsState(if (selected) Lime else Subtle, label = "pill")
    val fg by animateColorAsState(if (selected) Ink else Color.White, label = "label")
    Box(modifier.clip(CircleShape).background(bg).tap(action = click)
        .heightIn(min = 48.dp).padding(horizontal = 15.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 15.sp, color = fg, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun Rolling(value: String, modifier: Modifier = Modifier, size: Int = 24, color: Color = Color.White) {
    AnimatedContent(value, modifier, transitionSpec = {
        (slideInVertically(bounce()) { it / 2 } + fadeIn(tween(160))) togetherWith
            (slideOutVertically { -it / 2 } + fadeOut(tween(120)))
    }, label = "number") {
        Text(it, color = color, fontSize = size.sp, lineHeight = (size + 6).sp,
            fontWeight = FontWeight.SemiBold, letterSpacing = (-.5).sp)
    }
}

private sealed interface Sheet {
    data class Edit(val day: LocalDate, val entry: Entry? = null, val longTerm:Boolean=false, val addChild:Boolean=false) : Sheet
    data class Measure(val day: LocalDate) : Sheet
    data class Timer(val entry: Entry) : Sheet
    data class Remove(val entry: Entry) : Sheet
    data object Options : Sheet
}

@Composable
fun QingApp(vm: TodoViewModel) {
    val db = ReminderRuntime.database
    val journal = remember { Journal(db) }
    val loaded by remember { db.journal().entries() }.collectAsStateWithLifecycle(initialValue = null)
    val entries = loaded.orEmpty()
    val weights by remember { db.journal().weights() }.collectAsStateWithLifecycle(emptyList())
    val today by produceState(LocalDate.now(), vm.foregroundEpoch) {
        while (isActive) { value = LocalDate.now(); delay(15_000) }
    }
    var chosen by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val day = chosen ?: today
    LaunchedEffect(day,today) {
        if (day > today) {
            try { RecurringRepository(db).showDay(day) }
            catch (e:CancellationException) { throw e }
            catch (_:Exception) { ReminderRuntime.failed.value=true }
        }
    }
    var page by rememberSaveable { mutableIntStateOf(0) }
    val memos=vm.memos
    var sheet by remember { mutableStateOf<Sheet?>(if (vm.externalDocumentFlow) Sheet.Options else null) }
    var optionsOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (optionsOpen) sheet = Sheet.Options }
    val scope = rememberCoroutineScope()
    val tactile = LocalHapticFeedback.current
    val snack = remember { SnackbarHostState() }
    ForegroundAlerts(vm.foregroundEpoch,snack)
    var listVisit by rememberSaveable { mutableIntStateOf(0) }
    var highlight by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(vm.reminderTarget, loaded) {
        val target = vm.reminderTarget ?: return@LaunchedEffect
        val rows = loaded ?: return@LaunchedEffect
        val task = rows.find { it.task.id == target.id }?.task
            ?.takeIf { it.status != TaskStatus.COMPLETED && it.revision == target.revision }
        val map = rows.associateBy { it.task.id }
        val root = generateSequence(task) { it.parentId?.let { id -> map[id]?.task } }.lastOrNull()
        val date = if (root?.taskKind == "LONG") maxOf(today,root.startDate ?: today) else root?.dueDate ?: today
        chosen = date.takeUnless { it == today }
        memos.flush()
        memos.cancel()
        page = 0
        optionsOpen = false
        sheet = if (target.weigh && task?.taskKind == "WEIGHT") Sheet.Measure(date) else null
        listVisit++
        highlight = task?.id
        vm.dismissReminderDetail()
    }
    LaunchedEffect(listVisit) {
        if (highlight != null) { delay(1650); highlight = null }
    }
    BackHandler(sheet == null && (page!=0 || chosen != null)) {
        if (page!=0) page=0 else chosen = null
    }
    fun feedback() = tactile.performHapticFeedback(HapticFeedbackType.Confirm)
    fun change(block: suspend () -> Unit) {
        scope.launch {
            try { block(); feedback() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { snack.showSnackbar("操作未完成，请重试") }
        }
    }
    fun toggle(entry: Entry) {
        val task = entry.task
        if (task.taskKind == "WEIGHT") sheet = Sheet.Measure(task.dueDate ?: today)
        else change {
            if (task.status != TaskStatus.COMPLETED) delay(240)
            TaskRepository(db).setStatus(task.id, task.revision,
                if (task.status != TaskStatus.COMPLETED) TaskStatus.COMPLETED
                else if (task.categoryId == ASSIGNMENTS_ID) TaskStatus.NOT_STARTED else TaskStatus.OPEN)
        }
    }
    Scaffold(containerColor = Ink, contentColor = Color.White, snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            AnimatedVisibility(page!=1 || memos.current==null) {
                Dock(page,sheet is Sheet.Edit || sheet is Sheet.Measure,{ next ->
                    if (next==0) chosen=null
                    page=next
                }) {
                    when (page) {
                        1 -> memos.open(Memo())
                        2 -> sheet=Sheet.Measure(today)
                        else -> sheet=Sheet.Edit(day)
                    }
                }
            }
        }) { padding ->
        AnimatedContent(page,Modifier.padding(padding).fillMaxSize(),transitionSpec = {
            val direction=if (targetState>initialState) 1 else -1
            (fadeIn(tween(200)) + slideInHorizontally(bounce()) { direction * it / 6 }) togetherWith
                (fadeOut(tween(150)) + slideOutHorizontally { -direction * it / 6 })
        }, label = "pages") { graph ->
            if (graph==1) MemoPage(memos,{ sheet=Sheet.Options }) { id,count ->
                feedback()
                scope.launch {
                    if(id.isBlank()) { snack.showSnackbar("已记录体重"); return@launch }
                    val task=db.dao().task(id)
                    val date=if (task?.taskKind=="LONG") maxOf(today,task.startDate ?: today) else task?.dueDate ?: today
                    snack.currentSnackbarData?.dismiss()
                    if (snack.showSnackbar("已添加 $count 项","查看待办",duration=SnackbarDuration.Short)==SnackbarResult.ActionPerformed) {
                        chosen=date.takeUnless { it==today }
                        listVisit++; highlight=id; page=0
                    }
                }
            }
            else if (graph==2) Trends(weights, today, { sheet = Sheet.Measure(it) }, { sheet = Sheet.Options })
            else key(listVisit) { Agenda(entries, today, day, highlight, { chosen = it.takeUnless { d -> d == today } },
                { sheet = Sheet.Options }, ::toggle, { sheet = Sheet.Edit(it.task.dueDate ?: day, it) },
                { sheet = Sheet.Edit(it.task.dueDate ?: day,it,addChild=true) },
                { sheet = Sheet.Remove(it) }, { sheet = Sheet.Edit(day) },
                { sheet = Sheet.Edit(day,longTerm=true) }, { sheet = Sheet.Timer(it) }) }
        }
    }
    sheet?.let { page ->
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        fun close() { optionsOpen = false; sheet = null }
        fun submit(work: suspend () -> Unit) {
            if (busy) return
            busy = true
            scope.launch {
                try {
                    work()
                    feedback()
                    state.hide()
                    close()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message?.takeIf { it.length <= 35 } ?: "未能保存，请检查后重试" }
                finally { busy = false }
            }
        }
        ModalBottomSheet(onDismissRequest = { close() }, sheetState = state, containerColor = Panel,
            contentColor = Color.White, shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)
                .padding(bottom = 28.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                AnimatedVisibility(error != null) { Text(error.orEmpty(), color = MaterialTheme.colorScheme.error) }
                when (page) {
                    is Sheet.Timer -> TimerEditor(page.entry, vm.foregroundEpoch,busy) { until ->
                        submit {
                            ReminderRuntime.startCountdown(page.entry.task.id,page.entry.task.revision,until)
                        }
                    }
                    is Sheet.Edit -> QuickEditor(page.entry, page.day, today, busy,vm.foregroundEpoch,page.longTerm,page.addChild, { count ->
                        close(); feedback()
                        scope.launch { snack.showSnackbar("已添加 $count 项") }
                    }) { title, notes, weigh, date, time, freq, interval, days, session, plan ->
                        submit {
                            val saved = journal.schedule(page.entry, title, notes, weigh, date, time, freq, interval, days, session, plan)
                            if (session != null) scope.launch {
                                val message = try {
                                    val next = ReminderRuntime.verify(saved)
                                    when {
                                        !ReminderRuntime.alerts.notificationsAllowed() -> "通知已关闭，请检查设置"
                                        next?.resolvedAt == null -> "已保存，暂无待触发的提醒"
                                        next.alarmMode == "INEXACT" -> "普通提醒 · ${alarmLabel(next.resolvedAt)} · 可能延后"
                                        next.alarmMode == "EXACT_WAKE" -> "息屏提醒 · ${alarmLabel(next.resolvedAt)}"
                                        else -> "已设提醒 · ${alarmLabel(next.resolvedAt)}"
                                    }
                                } catch (e:CancellationException) { throw e }
                                catch (_:Exception) { "待办已保存，提醒安排失败" }
                                snack.currentSnackbarData?.dismiss()
                                snack.showSnackbar(message)
                            }
                            if (page.entry?.task?.parentId == null) {
                                val target = when {
                                    plan.longTerm -> maxOf(day,plan.start ?: day).let { if (!plan.undated && it > date) today else it }
                                    freq != null -> db.dao().task(saved)?.dueDate ?: date
                                    else -> date
                                }
                                chosen = target.takeUnless { it == today }
                            }
                        }
                    }
                    is Sheet.Measure -> MeasureEditor(weights, page.day, today, busy) { date, value ->
                        submit { journal.record(date, value) }
                    }
                    is Sheet.Remove -> {
                        if (entries.any { it.task.parentId == page.entry.task.id }) Text("子任务也会一并删除",color=Muted)
                        Text("删除「${page.entry.task.title}」？", fontSize = 21.sp, maxLines = 2)
                        Pill(if (page.entry.repeating) "仅删除这次" else "确认删除", false, Modifier.fillMaxWidth()) {
                            submit { journal.remove(page.entry, false) }
                        }
                        if (page.entry.repeating) Pill("删除这次并停止重复", false, Modifier.fillMaxWidth()) {
                            submit { journal.remove(page.entry, true) }
                        }
                        Pill("取消", true, Modifier.fillMaxWidth()) { scope.launch { state.hide(); close() } }
                    }
                    Sheet.Options -> {
                        SideEffect { optionsOpen = true }
                        SettingsPanel(vm)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPanel(vm: TodoViewModel) {
    AlertSettings(vm)
    HorizontalDivider(color=Subtle)
    FlashSettings(vm.memos.key)
    HorizontalDivider(color = Subtle)
    BackupSettings(vm)
}

@Composable
private fun Dock(page: Int, open: Boolean, select: (Int) -> Unit, add: () -> Unit) {

    val angle by animateFloatAsState(if (open) 45f else 0f, bounce(), label = "add")
    BoxWithConstraints(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal=16.dp,vertical=14.dp)) {
    val width=((maxWidth-86.dp)/3).coerceAtMost(107.dp)
    val position by animateDpAsState(width*page,bounce(),label="tab")
    Row(Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.clip(CircleShape)
            .background(Brush.verticalGradient(listOf(Color(0xFF25252B),Panel)))
            .border(1.dp,Rim,CircleShape).padding(5.dp)) {
            Box(Modifier.offset { IntOffset(position.roundToPx(),0) }.size(width,50.dp)
                .background(Brush.linearGradient(listOf(Color(0xFF3C4432),Color(0xFF292F26))),CircleShape)
                .border(1.dp,Lime.copy(.14f),CircleShape))
            Row {
                listOf("今日","备忘录","趋势").forEachIndexed { i, label ->
                    val active = page==i
                    val tint by animateColorAsState(if (active) Lime else Muted, label = "tab tint")
                    val scale by animateFloatAsState(if (active) 1.08f else .95f, bounce(), label = "tab icon")
                    Row(Modifier.size(width,50.dp).clip(CircleShape).tap { select(i) },
                        Arrangement.Center, Alignment.CenterVertically) {
                        if(width>=87.dp) {
                            val icon=Modifier.size(19.dp).graphicsLayer { scaleX=scale; scaleY=scale }
                            if(i==1) Icon(Icons.Default.Edit,null,icon,tint)
                            else Icon(androidx.compose.ui.res.painterResource(if(i==0) com.chimafok.todo.R.drawable.ic_completed
                                else com.chimafok.todo.R.drawable.ic_trend),null,icon,tint)
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(label,color=tint,fontSize=15.sp,maxLines=1)
                    }
                }
            }
        }
        Box(Modifier.size(64.dp).shadow(12.dp,CircleShape,ambientColor=Lime,spotColor=Lime)
            .background(Lime.copy(.15f),CircleShape).border(1.dp,Lime.copy(.38f),CircleShape)
            .padding(4.dp).clip(CircleShape).background(Citrus).border(1.dp,Rim,CircleShape)
            .tap("新增", add), Alignment.Center) {
            Icon(Icons.Default.Add, "新增", Modifier.size(32.dp).graphicsLayer { rotationZ = angle }, Ink)
        }
    }
}
}
