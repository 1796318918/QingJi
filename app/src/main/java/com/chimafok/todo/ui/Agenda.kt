package com.chimafok.todo.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import com.chimafok.todo.data.onDay
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import com.chimafok.todo.data.Entry
import com.chimafok.todo.domain.TaskStatus
import java.time.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

@Composable
internal fun Heading(title: String, settings: () -> Unit, extra: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 34.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        extra()
        Box(Modifier.size(48.dp).clip(CircleShape).background(Panel).tap(action = settings), Alignment.Center) {
            Icon(Icons.Default.Settings, "设置", tint = Color.White, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
internal fun Agenda(entries: List<Entry>, today: LocalDate, day: LocalDate, highlight:String?, select: (LocalDate) -> Unit,
                    settings: () -> Unit, toggle: (Entry) -> Unit, edit: (Entry) -> Unit, addChild:(Entry)->Unit,
                    remove: (Entry) -> Unit, add: () -> Unit, addLong: () -> Unit, timer: (Entry) -> Unit) {
    var picker by rememberSaveable { mutableStateOf(false) }
    var completed by rememberSaveable { mutableStateOf(false) }
    var all by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val byId = remember(entries) { entries.associateBy { it.task.id } }
    val children = remember(entries) { entries.groupBy { it.task.parentId } }
    var branches by remember(day,all) {
        mutableStateOf(generateSequence(highlight) {
            byId[it]?.task?.parentId
        }.toSet())
    }
    val current = remember(entries, day, today, all) {
        val roots=children[null].orEmpty()
        if (!all) roots.filter { it.onDay(day,today) }
        else roots.groupBy { it.seriesId to (if(it.seriesId==null) it.task.id else null) }.values.map { series ->
            series.filter { it.task.status!=TaskStatus.COMPLETED }.minByOrNull {
                kotlin.math.abs((it.task.dueDate ?: today).toEpochDay()-today.toEpochDay())
            } ?: series.maxBy { it.task.dueDate ?: LocalDate.MIN }
        }
    }
    val (done, todo) = current.partition { it.task.status == TaskStatus.COMPLETED }
    val (long, regular) = todo.partition { it.task.taskKind == "LONG" }
    fun flatten(group:List<Entry>):List<Pair<Entry,Int>> = buildList {
        fun visit(row:Entry, depth:Int) {
            add(row to depth)
            if (row.task.id in branches) children[row.task.id].orEmpty().forEach { visit(it,depth+1) }
        }
        group.forEach { visit(it,0) }
    }
    val dailyRows = flatten(regular)
    val longRows = flatten(long)
    val list = rememberLazyListState()
    LaunchedEffect(day, all) {
        expanded = null
        val normal = dailyRows.indexOfFirst { it.first.task.id == highlight }
        val lasting = longRows.indexOfFirst { it.first.task.id == highlight }
        val index = when {
            normal >= 0 -> 2 + normal
            lasting >= 0 -> 3 + dailyRows.size.coerceAtLeast(1) + lasting
            else -> -1
        }
        if (index < 0) list.animateScrollToItem(0)
        else {
            val layout = snapshotFlow { list.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
            val row = layout.visibleItemsInfo.find { it.key == "task-$highlight" }
            if (row == null || row.offset + row.size > layout.viewportEndOffset) list.animateScrollToItem(index)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(22.dp, 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item("top") {
            Heading(if (all) "全部" else if (day == today) "今天" else day.format(dateFmt).substringBefore(" ·"), settings) {
                Text(if (all) "今天" else "全部", Modifier.clip(CircleShape).tap {
                    if (all) select(today)
                    all = !all
                }.padding(horizontal = 16.dp, vertical = 14.dp), color = Muted, fontSize = 16.sp)
            }
            CountdownBar(entries)
            AnimatedVisibility(!all) {
                Column {
                    Row(Modifier.clip(CircleShape).tap { picker = true }.padding(vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(day.format(dateFmt), color = Muted, fontSize = 16.sp)
                        Icon(Icons.Default.KeyboardArrowDown, "选择日期", tint = Muted)
                    }
                    Spacer(Modifier.height(14.dp))
                    WeekRail(today,day,select)
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                ProgressTrack(done.size.toFloat() / current.size.coerceAtLeast(1),Modifier.weight(1f))
                Spacer(Modifier.width(16.dp))
                Rolling("${done.size} / ${current.size}", size = 16, color = if (done.isEmpty()) Muted else Lime)
            }
        }
        fun LazyListScope.rows(rows: List<Pair<Entry,Int>>) {
            items(rows, key = { "task-" + it.first.task.id }) { (entry,depth) ->
                val task = entry.task
                val kids = children[task.id].orEmpty()
                val indent = (depth.coerceAtMost(4) * 22).dp
                val branch = if (depth == 0) Modifier else Modifier.drawBehind {
                    val x = (indent - 12.dp).toPx()
                    drawLine(Lime.copy(.34f),Offset(x,-5.dp.toPx()),Offset(x,size.height+5.dp.toPx()),1.dp.toPx())
                }.padding(start=indent)
                val isOpen = task.id in branches
                val stamp = when {
                    task.taskKind == "LONG" -> task.dueDate?.let {
                        val range = task.startDate?.let { d -> shortDay(d)+" – " }.orEmpty()
                        range + shortDay(it) + if (it < today && task.status != TaskStatus.COMPLETED) " · 已逾期" else " 截止"
                    }
                    depth > 0 && task.dueDate == byId[task.parentId]?.task?.dueDate -> null
                    all || task.dueDate != day -> task.dueDate?.let(::shortDay)
                    else -> null
                }
                TaskTile(entry, stamp, kids, isOpen, {
                    branches = if (isOpen) branches - task.id else branches + task.id
                }, task.id == highlight, expanded == task.id,
                    { expanded = if (expanded == task.id) null else task.id },
                    { toggle(entry) }, { edit(entry) }, { addChild(entry) }, { remove(entry) }, { timer(entry) },
                    Modifier.animateItem(fadeInSpec = tween(180), placementSpec = bounce(), fadeOutSpec = tween(160)).then(branch))
            }
        }
        item("today-heading") { SectionLine(if (all) "All" else if (day == today) "Today" else day.dayOfWeek
            .getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH),regular.size,false) }
        if (regular.isEmpty()) item("empty") {
            Row(Modifier.fillMaxWidth().animateItem().clip(Soft).background(Panel).tap(action=add)
                .padding(18.dp), horizontalArrangement = Arrangement.Center, verticalAlignment=Alignment.CenterVertically) {
                Icon(if (done.isEmpty()) Icons.Default.Add else Icons.Default.Check,null,Modifier.size(21.dp),Lime)
                Spacer(Modifier.width(8.dp))
                Text(if (done.isEmpty()) "添加待办" else "已全部完成", color=Muted,fontSize=16.sp)
            }
        }
        rows(dailyRows)
        item("long-heading") { SectionLine("Long-term",long.size,true) }
        if (long.isEmpty()) item("long-empty") {
            Row(Modifier.fillMaxWidth().clip(Soft).border(1.dp,Subtle,Soft).tap(action=addLong)
                .padding(16.dp),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                Icon(Icons.Default.Add,null,Modifier.size(21.dp),Muted)
                Spacer(Modifier.width(8.dp))
                Text("添加长期任务",color=Muted,fontSize=16.sp)
            }
        }
        rows(longRows)
        if (done.isNotEmpty()) item("done-label") {
            val angle by animateFloatAsState(if (completed) 180f else 0f, bounce(), label = "chevron")
            Row(Modifier.fillMaxWidth().animateItem().clip(Soft).tap { completed = !completed }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("已完成   ${done.size}", color = Muted, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Icon(Icons.Default.KeyboardArrowDown, null, Modifier.graphicsLayer { rotationZ = angle }, Muted)
            }
        }
        if (completed) rows(flatten(done.asReversed()))
    }
    if (picker) TodoDatePicker(day, { picker = false }) { select(it); picker = false }
}

internal fun shortDay(date:LocalDate) =
    (if (date.year == LocalDate.now().year) "" else "${date.year}/") + "${date.monthValue}/${date.dayOfMonth}"

@Composable
private fun SectionLine(label:String, count:Int, accent:Boolean) {
    val tone = if (accent) Lime else Color.White
    Row(Modifier.fillMaxWidth().padding(top=if(accent) 13.dp else 0.dp,bottom=3.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Text(label, color=tone, fontSize=19.sp, fontWeight=FontWeight.SemiBold)
        Text(count.toString(),color=Muted,fontSize=15.sp)
        Box(Modifier.weight(1f).height(1.dp)
            .background(Brush.horizontalGradient(listOf(tone.copy(.3f),tone.copy(.03f)))))
    }
}

@Composable
private fun TaskTile(entry: Entry, date: String?, kids:List<Entry>, opened:Boolean, branch:()->Unit, highlighted:Boolean, expanded: Boolean, expand: () -> Unit,
                     toggle: () -> Unit, edit: () -> Unit, addChild: () -> Unit, remove: () -> Unit, timer: () -> Unit, modifier: Modifier) {
    val task = entry.task
    val weight = task.taskKind == "WEIGHT"
    val done = task.status == TaskStatus.COMPLETED
    var checking by remember(done) { mutableStateOf(false) }
    val group = kids.isNotEmpty()
    val rotation by animateFloatAsState(if (opened) 180f else 0f,bounce(),label="branch")
    fun check() {
        if (group) { if (!opened) branch() }
        else if (!checking) {
            if (!weight && !done) checking = true
            toggle()
        }
    }
    val state = rememberSwipeToDismissBoxState(positionalThreshold = { it * .42f })
    val settled = state.settledValue
    LaunchedEffect(settled) {
        if (settled != SwipeToDismissBoxValue.Settled) {
            if (settled == SwipeToDismissBoxValue.EndToStart) edit() else check()
            state.reset()
        }
    }
    val checked = done || checking
    val emphasis by animateFloatAsState(when {
        highlighted -> 1f
        expanded -> .36f
        else -> 0f
    },tween(if (highlighted) 180 else 420),label="focus")
    val surface = if (weight && !done) Color(0xFF242C1C) else Color(0xFF202024)
    val rim = if (weight && !done) Lime.copy(.23f) else Color.White.copy(.09f)
    val corner = lerp(surface,Lime,.16f*emphasis)
    val edge = lerp(rim,Lime,.76f*emphasis)
    val tilt by animateFloatAsState(if (expanded) 90f else 0f,bounce(),label="more")
    val textColor by animateColorAsState(if (checked) Muted else Color.White, label = "checked")
    LaunchedEffect(checking) {
        if (checking) { delay(700); checking = false }
    }
    SwipeToDismissBox(state, modifier = modifier.testTag("row-${task.id}").clip(Soft), backgroundContent = {
        val editing = state.dismissDirection == SwipeToDismissBoxValue.EndToStart
        Box(Modifier.fillMaxSize().background(if (editing) Color(0xFF323045) else Color(0xFF35422A))
            .padding(horizontal = 22.dp), if (editing) Alignment.CenterEnd else Alignment.CenterStart) {
            Icon(when {
                editing -> Icons.Default.Edit
                group -> Icons.Default.KeyboardArrowDown
                done -> Icons.Default.Refresh
                else -> Icons.Default.Check
            }, null, tint=if (editing) Color.White else Lime)
        }
    }) {
        Column(Modifier.fillMaxWidth().clip(Soft)
            .background(Brush.linearGradient(listOf(corner, if (weight && !done) Color(0xFF191F18) else Panel)))
            .border(1.dp,Brush.linearGradient(listOf(edge,edge.copy(alpha=edge.alpha*.26f))),Soft)) {
            Row(Modifier.fillMaxWidth().heightIn(min = if (task.parentId != null) 59.dp else 76.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(CircleShape).semantics {
                    contentDescription = when {
                        group -> if (opened) "收起子任务" else "展开子任务"
                        weight -> "录入体重"
                        done -> "撤销完成"
                        else -> "完成任务"
                    }
                    if (!weight && !group) toggleableState = ToggleableState(checked)
                }.tap { if(group) branch() else check() }, Alignment.Center) {
                    if (group) Icon(Icons.Default.KeyboardArrowDown,null, Modifier.graphicsLayer { rotationZ=rotation }, Lime)
                    else CompletionMark(checked,checking,weight)
                }
                Row(Modifier.weight(1f).clip(Soft).then(if (group) Modifier.tap(action=branch) else Modifier)
                    .padding(vertical = if (task.parentId != null) 10.dp else 17.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(task.title, fontSize = 18.sp, lineHeight = 25.sp, fontWeight = FontWeight.Medium,
                            color = textColor, textDecoration = if (checked) TextDecoration.LineThrough else null,
                            maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                        if (group || date != null) Text(listOfNotNull(
                            if (group) "${kids.count { it.task.status == TaskStatus.COMPLETED }} / ${kids.size}" else null,
                            date).joinToString("  ·  "), color=if (group) Lime else Muted,fontSize=14.sp)
                    }
                    task.dueTime?.let {
                        val tint = if ((weight || highlighted) && !done) Lime else Color(0xFFC4C4CD)
                        Text(it.toString(),color=tint,modifier=Modifier.padding(start=6.dp)
                            .background(tint.copy(alpha=.075f),CircleShape)
                            .padding(horizontal=10.dp,vertical=5.dp),fontSize=15.sp,fontWeight=FontWeight.Medium)
                    }
                }
                Box(Modifier.size(44.dp, 48.dp).clip(CircleShape).tap("更多", expand), Alignment.Center) {
                    Icon(Icons.Default.MoreVert, "更多", tint = if(expanded) Lime else Muted, modifier = Modifier.size(21.dp).graphicsLayer { rotationZ=tilt })
                }
            }
            AnimatedVisibility(expanded, enter = expandVertically(bounce()) + fadeIn(), exit = shrinkVertically(bounce()) + fadeOut()) {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (task.notes.isNotBlank()) Text(task.notes, color = Muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!done) Pill("倒计时",true,click=timer)
                        Pill("编辑", click = edit)
                        if (!weight) Pill("加子任务", click = addChild)
                        Pill("删除", click = remove)
                        if (entry.repeating) Text("重复",Modifier.padding(vertical=13.dp), color = Muted)
                    }
                }
            }
        }
    }
}
