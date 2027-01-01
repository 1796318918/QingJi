package com.chimafok.todo.ui

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import com.chimafok.todo.data.Entry
import com.chimafok.todo.data.Plan
import com.chimafok.todo.data.BranchDraft
import com.chimafok.todo.data.Weight
import com.chimafok.todo.data.taskLabels
import com.chimafok.todo.domain.*
import com.chimafok.todo.reminders.ReminderRuntime
import java.time.*
import kotlinx.coroutines.*
import com.chimafok.todo.reminders.TaskAlerts
import java.util.Locale

private fun RecurrenceFrequency?.label() = when (this) {
    null -> "不重复"
    RecurrenceFrequency.DAILY -> "每天"
    RecurrenceFrequency.WEEKLY -> "每周"
    RecurrenceFrequency.WEEKDAYS -> "每周"
    RecurrenceFrequency.MONTHLY -> "每月"
    RecurrenceFrequency.EVERY_N_DAYS -> "间隔天数"
}

@Composable
private fun SaveBar(enabled: Boolean, busy: Boolean, action: () -> Unit) {
    val bg by animateColorAsState(if (enabled) Lime else Subtle, label = "save")
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(CircleShape).background(bg)
        .then(if (enabled && !busy) Modifier.tap(action = action) else Modifier), Alignment.Center) {
        Text(if (busy) "保存中" else "保存", color = if (enabled) Ink else Muted,
            fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun QuickEditor(entry: Entry?, initial: LocalDate, today: LocalDate, busy: Boolean, epoch:Int,
    presetLong:Boolean, adding:Boolean, imported:(Int)->Unit,
    save: (String, String, Boolean, LocalDate, LocalTime?, RecurrenceFrequency?, Int, Set<DayOfWeek>, String?, Plan) -> Unit) {
    val task = entry?.task
    val alerts = ReminderRuntime.alerts
    val session by alerts.session.collectAsState()
    val scope = rememberCoroutineScope()
    var activating by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    var enableOnSave by rememberSaveable { mutableStateOf(false) }
    var notify by rememberSaveable(task?.id,session) { mutableStateOf<Boolean?>(if (task==null || enableOnSave) true else null) }
    LaunchedEffect(task?.id,session) {
        if (notify==null && task!=null) {
            val active = ReminderRuntime.database.reminders().forTask(task.id).any { it.enabled && alerts.accepts(it) }
            if (notify==null) notify=active
        }
    }
    val db = ReminderRuntime.database
    val repeating = entry?.repeating == true && initial >= today && task?.status != TaskStatus.COMPLETED
    val existing by produceState<com.chimafok.todo.data.SeriesRuleEntity?>(null, entry) {
        if (repeating) value = db.dao().latestRule(requireNotNull(entry?.seriesId))
    }
    if (repeating && existing == null) { LinearProgressIndicator(); return }
    var title by rememberSaveable { mutableStateOf(task?.title.orEmpty()) }
    var notes by rememberSaveable { mutableStateOf(task?.notes.orEmpty()) }
    var noteOpen by rememberSaveable { mutableStateOf(notes.isNotEmpty()) }
    var weight by rememberSaveable { mutableStateOf(task?.taskKind == "WEIGHT") }
    var longTerm by rememberSaveable { mutableStateOf(presetLong || task?.taskKind == "LONG") }
    var duration by rememberSaveable { mutableIntStateOf(when {
        task?.startDate != null -> 2
        task?.taskKind == "LONG" && task.dueDate != null -> 1
        else -> 0
    }) }
    var start by rememberSaveable { mutableStateOf(task?.startDate ?: minOf(today,initial)) }
    var until by rememberSaveable { mutableStateOf(existing?.endDate) }
    var calendar by remember { mutableIntStateOf(0) }
    var branches by rememberSaveable { mutableStateOf(arrayListOf<BranchDraft>().apply {
        if (adding) add(BranchDraft(""))
    }) }
    val child = task?.parentId != null
    var day by rememberSaveable { mutableStateOf(initial) }
    var time by rememberSaveable { mutableStateOf(task?.dueTime) }
    var dateOpen by remember { mutableStateOf(false) }
    var clockOpen by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var frequency by rememberSaveable { mutableStateOf(if (existing?.frequency == RecurrenceFrequency.WEEKLY)
        RecurrenceFrequency.WEEKDAYS else existing?.frequency) }
    var monthMask by rememberSaveable { mutableIntStateOf(existing?.monthMask ?: (1 shl (day.dayOfMonth-1))) }
    var legacyMonth by rememberSaveable { mutableStateOf(existing?.frequency==RecurrenceFrequency.MONTHLY && existing?.monthMask==null) }
    var interval by rememberSaveable { mutableStateOf((existing?.intervalDays ?: 2).toString()) }
    var mask by rememberSaveable { mutableIntStateOf(existing?.weekdayMask?.takeIf { it > 0 } ?: (1 shl day.dayOfWeek.ordinal)) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    val weekdays = DayOfWeek.entries.filter { mask and (1 shl it.ordinal) != 0 }.toSet()
    val undated = longTerm && duration==0
    var minutes by rememberSaveable { mutableStateOf<Int?>(null) }
    var labels by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var tagsOpen by remember { mutableStateOf(false) }
    var durationOpen by remember { mutableStateOf(false) }
    LaunchedEffect(task?.id) {
        if(task!=null) {
            val loaded=taskLabels(db)[task.id].orEmpty()
            if(labels==null) labels=ArrayList(loaded)
            val estimate=db.extras().get("estimate",task.id) ?: entry?.seriesId?.let { db.extras().get("estimate",it) }
            if(minutes==null) minutes=estimate?.value?.toIntOrNull()
        }
    }
    val actualTime = time.takeUnless { undated }
    val hasTime = actualTime != null || (!weight && branches.any { it.time!=null })
    val rangeOk = (!longTerm || duration!=2 || start<=day) && (frequency==null || until?.isBefore(day)!=true)
    val valid = rangeOk && (weight || branches.none { it.title.isBlank() }) &&
        (frequency!=RecurrenceFrequency.MONTHLY || monthMask!=0) && !activating && (notify!=null || session==null) && (weight || title.isNotBlank()) &&
        (frequency != RecurrenceFrequency.EVERY_N_DAYS || (interval.toIntOrNull() ?: 0) in 1..3650) &&
        (frequency != RecurrenceFrequency.WEEKDAYS || weekdays.isNotEmpty()) && (!repeating || day >= today)
    fun commit() {
        if (valid && !busy) {
            keyboard?.hide()
            save(if (weight) "记录体重" else title, notes, weight, day, time.takeUnless { longTerm && duration==0 }, frequency, interval.toIntOrNull() ?: 1, weekdays,
                session?.takeIf { hasTime && notify==true },
                Plan(longTerm,start.takeIf { longTerm && duration==2 },undated,until.takeIf { frequency!=null },
                    monthMask.takeIf { frequency==RecurrenceFrequency.MONTHLY && !legacyMonth },
                    if (weight) emptyList() else branches.map { if (longTerm) it else it.copy(date=null) },
                    labels=labels?.takeUnless { weight },minutes=minutes?.takeUnless { weight }))
        }
    }
    var automatic by rememberSaveable { mutableStateOf(task==null && !presetLong) }
    var prompt by rememberSaveable { mutableStateOf("") }
    if (task==null || (!weight && !child && entry?.seriesId==null)) {
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if (task==null) Pill("✦ 自动",automatic) { automatic=true }
            Pill("待办",!automatic && !weight && !longTerm) {
                automatic=false
                if (weight) { time=null; frequency=null }
                longTerm=false; weight=false
            }
            if(!automatic) Pill("长期",longTerm) {
                if (weight) time=null
                longTerm=true; weight=false; frequency=null; keyboard?.hide()
            }
            if (task==null && branches.isEmpty()) Pill("记录体重",!automatic && weight) {
                automatic=false
                if (!weight) {
                    keyboard?.hide()
                    weight=true; longTerm=false
                    frequency=RecurrenceFrequency.DAILY
                    time=LocalTime.of(8,0)
                }
            }
        }
    } else Text(when {
        repeating -> "编辑这次及以后"
        child -> "编辑子任务"
        else -> "编辑待办"
    },fontSize=22.sp,fontWeight=FontWeight.SemiBold)
    if (automatic) {
        val context=androidx.compose.ui.platform.LocalContext.current
        val localScope=rememberCoroutineScope()
        val model=remember { com.chimafok.todo.memo.MemoWorkspace(localScope,db,
            com.chimafok.todo.memo.FlashKey(context),transientInput=true) }
        var config by remember { mutableStateOf(false) }
        fun generate() {
            keyboard?.hide()
            if (model.current==null) model.open(com.chimafok.todo.data.Memo())
            model.update(requireNotNull(model.current).copy(body=prompt))
            model.analyze()
        }
        BasicTextField(prompt,{ if(it.length<=200000) prompt=it },
            Modifier.fillMaxWidth().focusRequester(focus).padding(vertical=12.dp),
            readOnly=model.busy,maxLines=4,textStyle=TextStyle(PaperText,24.sp,fontWeight=FontWeight.Medium),
            cursorBrush=SolidColor(Lime),decorationBox={ inner ->
                Box { if(prompt.isEmpty()) Text("记一件事，或问问清单…",color=Muted,fontSize=24.sp); inner() }
            })
        LaunchedEffect(Unit) { focus.requestFocus() }
        AnimatedVisibility(prompt.isEmpty() && !model.busy) {
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                for(example in listOf("今天先做什么","查找实验课任务","这周还有什么没做")) Pill(example) { prompt=example }
            }
        }
        model.error?.let { Text(it,color=Lime) }
        Pill(if(model.busy) "取消" else "解析",prompt.isNotBlank(),Modifier.fillMaxWidth()) {
            if(model.busy) model.cancel()
            else if(prompt.isNotBlank()) {
                if(model.key.configured() || com.chimafok.todo.memo.localCommand(prompt)!=null) generate() else config=true
            }
        }
        if(config) KeyDialog(model.key,true,true) { config=false; if(it) generate() }
        model.operation?.let { CommandReview(model,it,imported) }
        model.review?.let { result ->
            androidx.compose.ui.window.Dialog(onDismissRequest={model.back()},
                properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
                Surface(Modifier.fillMaxSize(),color=Ink,contentColor=PaperText) {
                    ReviewPage(model,result) { _,count -> imported(count) }
                }
            }
        }
        return
    }
    AnimatedVisibility(!weight, enter = expandVertically(bounce()) + fadeIn(), exit = shrinkVertically(bounce()) + fadeOut()) {
        BasicTextField(title, { if (it.length <= 200) title = it },
            Modifier.fillMaxWidth().focusRequester(focus).testTag("taskTitle").padding(vertical = 12.dp),
            singleLine = true, textStyle = TextStyle(PaperText, 24.sp, fontWeight = FontWeight.Medium),
            cursorBrush = SolidColor(Lime), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { commit() }),
            decorationBox = { inner -> Box { if (title.isEmpty()) Text("想做什么？", color = Muted, fontSize = 24.sp); inner() } })
        LaunchedEffect(Unit) { if (!adding) focus.requestFocus() }
    }
    AnimatedVisibility(longTerm) {
        FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            listOf("不限日期","截止日","起止日期").forEachIndexed { i,label ->
                Pill(label,duration==i) { duration=i; keyboard?.hide() }
            }
        }
    }
    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        if (longTerm && duration==2) Pill("从 "+shortDay(start)) { keyboard?.hide(); calendar=1 }
        if (!undated) {
            Pill(when {
                longTerm -> "至 "+shortDay(day)
                frequency!=null -> "从 "+shortDay(day)
                day==today -> "今天"
                else -> day.format(dateFmt)
            }) { keyboard?.hide(); dateOpen=true }
            if (frequency!=null) ClearableChip(until?.let { "至 "+shortDay(it) } ?: "无截止日","清除截止日",
                if (until==null) null else ({ until=null })) { keyboard?.hide(); calendar=2 }
            ClearableChip(time?.toString() ?: "时间","清除时间",if (time==null) null else ({ time=null })) {
                keyboard?.hide(); clockOpen=true
            }
        }
        if (!longTerm && !child && (repeating || (entry?.seriesId==null && task?.status!=TaskStatus.COMPLETED))) {
            Box {
                Pill(frequency.label(),frequency!=null) { keyboard?.hide(); menu=true }
                DropdownMenu(expanded=menu,onDismissRequest={ menu=false },containerColor=Subtle) {
                    val choices = listOf(RecurrenceFrequency.DAILY,RecurrenceFrequency.WEEKDAYS,
                        RecurrenceFrequency.MONTHLY)
                    if (!repeating) DropdownMenuItem({ Text("不重复") },{ frequency=null; menu=false })
                    choices.forEach { choice ->
                        DropdownMenuItem({ Text(choice.label()) },{
                            if (choice != frequency) {
                                mask=1 shl day.dayOfWeek.ordinal
                                monthMask=1 shl (day.dayOfMonth-1)
                                legacyMonth=false
                            }
                            frequency=choice; menu=false
                        })
                    }
                    DropdownMenuItem({ Text("指定时间段") },{
                        frequency=RecurrenceFrequency.DAILY
                        until=until ?: day.plusDays(6)
                        menu=false; calendar=2
                    })
                }
            }
        }
        if (!weight) {
            Pill(minutes?.let { "$it 分钟" } ?: "用时",minutes!=null) { keyboard?.hide(); durationOpen=true }
            Pill(labels?.takeIf { it.isNotEmpty() }?.let { "# "+it.first().take(8)+(if(it.size>1) " +"+(it.size-1) else "") } ?: "标签",!labels.isNullOrEmpty()) {
                keyboard?.hide(); tagsOpen=true
            }
            if(task==null) TemplateLibrary(day,imported)
        }
        if (!noteOpen) Pill("备注") { noteOpen=true }
    }
    if(tagsOpen) LabelPicker(labels.orEmpty(),{ tagsOpen=false }) { labels=ArrayList(it);tagsOpen=false }
    if(durationOpen) EstimatePicker(minutes ?: 25,{durationOpen=false}) { minutes=it;durationOpen=false }
    if (calendar==1) TodoDatePicker(start,{ calendar=0 }) { start=it; calendar=0 }
    if (calendar==2) TodoDatePicker(until ?: day.plusDays(6),{ calendar=0 }) { until=it; calendar=0 }
    AnimatedVisibility(!rangeOk) { Text("结束日期不能早于开始日期",color=MaterialTheme.colorScheme.error) }
    AnimatedVisibility(frequency==RecurrenceFrequency.WEEKDAYS) {
        NumberGrid(false,mask) { mask=mask xor it }
    }
    AnimatedVisibility(frequency==RecurrenceFrequency.MONTHLY) {
        NumberGrid(true,monthMask) { monthMask=monthMask xor it; legacyMonth=false }
    }
    if (!weight) BranchFields(branches,longTerm,day) { branches=ArrayList(it) }
    AnimatedVisibility(hasTime) {
        if (task?.status != TaskStatus.COMPLETED || branches.isNotEmpty()) {
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                NotificationAccess(TaskAlerts.DUE,epoch) {
                    if (session==null) {
                        Pill("开启到点提醒") {
                            if (!activating && !busy) {
                                activating=true
                                enableOnSave=true
                                scope.launch {
                                    try { ReminderRuntime.choose(true); failure=false }
                                    catch (e: CancellationException) { throw e }
                                    catch (_:Exception) { failure=true }
                                    finally { activating=false }
                                }
                            }
                        }
                    } else {
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Pill(if (notify==true) "到点提醒 ✓" else "到点提醒",notify==true) { notify = notify!=true }
                            if (notify==true && !alerts.exactAllowed()) {
                                Pill("允许精确闹钟") { alerts.settings(exact=true) }
                            }
                        }
                    }
                }
                if (failure) Text("开启失败，请检查权限",color=MaterialTheme.colorScheme.error)
                else if (session==null || !alerts.enabled(TaskAlerts.DUE)) Text("仅记录时间",color=Muted)
            }
        }
    }
    AnimatedVisibility(actualTime?.let { !longTerm && frequency==null && !day.atTime(it).isAfter(LocalDateTime.now()) } == true) {
        Pill("时间已过 · 改到明天") { day=today.plusDays(1) }
    }
    AnimatedVisibility(frequency == RecurrenceFrequency.EVERY_N_DAYS) {
        OutlinedTextField(interval, { if (it.length <= 4 && it.all(Char::isDigit)) interval = it },
            label = { Text("每隔几天") }, singleLine = true, shape = Soft,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    AnimatedVisibility(noteOpen) {
        OutlinedTextField(notes, { if (it.length <= 20000) notes = it }, Modifier.fillMaxWidth(),
            placeholder = { Text("备注") }, minLines = 2, maxLines = 5, shape = Soft)
    }
    SaveBar(valid, busy) { commit() }
    if (dateOpen) TodoDatePicker(day, { dateOpen = false }) { day = it; dateOpen = false }
    if (clockOpen) TodoTimePicker(time ?: LocalTime.now().plusHours(1).withSecond(0).withNano(0),
        { clockOpen = false }) { time = it; clockOpen = false }
}

internal fun kilograms(tenths: Int) = String.format(Locale.ROOT, "%.2f", tenths / 100.0)
internal fun parseWeight(text: String): Int? = if (text.matches(Regex("[0-9]{1,3}([.,][0-9]{1,2})?")))
    text.replace(',', '.').toBigDecimal().movePointRight(2).intValueExact().takeIf { it in 1..99999 } else null

@Composable
internal fun MeasureEditor(weights: List<Weight>, initial: LocalDate, today: LocalDate, busy: Boolean,
                           save: (LocalDate, Int?) -> Unit) {
    var day by rememberSaveable { mutableStateOf(initial) }
    val old = weights.find { it.day == day }
    var text by rememberSaveable(day, old) { mutableStateOf(old?.let { kilograms(it.tenths) }.orEmpty()) }
    val value = parseWeight(text)
    var picker by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    fun submit() { if (value != null && day <= today && !busy) { keyboard?.hide(); save(day, value) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("记录体重", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Pill(if (day == today) "今天" else day.format(dateFmt)) { keyboard?.hide(); picker = true }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center) {
        BasicTextField(text, { if (it.matches(Regex("[0-9]{0,3}([.,][0-9]{0,2})?"))) text = it },
            Modifier.width(198.dp).focusRequester(focus).testTag("weightInput"),
            textStyle = TextStyle(color = Lime, fontSize = 50.sp, fontWeight = FontWeight.SemiBold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center), singleLine = true,
            cursorBrush = SolidColor(Lime), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { submit() }),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.Center) {
                    if (text.isEmpty()) Text("0.00", color = Muted, fontSize = 50.sp)
                    inner()
                }
            })
        Text("kg", fontSize = 22.sp, color = Muted)
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    if (day > today) Text("请选择今天或更早的日期", color = Muted)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (old != null) Box(Modifier.size(52.dp).clip(CircleShape).tap { confirm = true }, Alignment.Center) {
            Icon(Icons.Default.Delete, "删除记录", tint = MaterialTheme.colorScheme.error)
        }
        Box(Modifier.weight(1f)) { SaveBar(value != null && day <= today, busy, ::submit) }
    }
    if (picker) TodoDatePicker(day, { picker = false }) { day = it; picker = false }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("删除这次记录？") },
        confirmButton = { TextButton(onClick = { confirm = false; save(day, null) }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
}
