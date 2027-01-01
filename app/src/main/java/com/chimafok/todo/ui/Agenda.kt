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
import androidx.activity.compose.BackHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chimafok.todo.data.*
import com.chimafok.todo.reminders.ReminderRuntime
import com.chimafok.todo.data.isOverdueOnce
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
            Icon(Icons.Default.Settings, "设置", tint = PaperText, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
internal fun Agenda(entries: List<Entry>, today: LocalDate, day: LocalDate, highlight:String?, select: (LocalDate) -> Unit,
                    settings: () -> Unit, toggle: (Entry) -> Unit, edit: (Entry) -> Unit, addChild:(Entry)->Unit,
                    remove: (Entry) -> Unit, add: () -> Unit, addLong: () -> Unit, timer: (Entry) -> Unit,focus:()->Unit,
                    locate:(String)->Unit,source:(String)->Unit,initialView:String?) {
    val db=ReminderRuntime.database
    var heatOpen by rememberSaveable { mutableStateOf(initialView=="HEAT") }
    var plan by rememberSaveable { mutableStateOf(initialView=="TIMELINE") }
    var showWeek by rememberSaveable { mutableStateOf(false) }
    var choose by rememberSaveable { mutableStateOf(false) }
    var modeMenu by remember { mutableStateOf(false) }
    var multi by rememberSaveable { mutableStateOf<String?>(null) }
    var find by rememberSaveable { mutableStateOf(false) }
    val labels by remember { watchLabels(db) }.collectAsStateWithLifecycle(emptyMap())
    val tagColors=extras("tagColor")
    val tags by remember { db.dao().tags() }.collectAsStateWithLifecycle(emptyList())
    val hues=remember(tags,tagColors) { tags.associate { label->
        label.name to tagColors.find { it.id==label.id }?.value?.toIntOrNull()?.coerceIn(0,5)
    } }
    val durations=extras("estimate")
    val minutes=remember(durations,entries) {
        val raw=durations.estimates()
        raw+entries.mapNotNull { e ->
            if(e.task.id !in raw) raw[e.seriesId]?.let { e.task.id to it } else null
        }
    }
    val planned=extras("slot").slots(day)
    val picks=extras("picks").pickIds(today)
    val priorities=remember(entries,today,picks) {
        val available=eligiblePicks(entries,today).associateBy { it.task.id }
        picks.mapNotNull { available[it] }
    }
    var picker by rememberSaveable { mutableStateOf(false) }
    var completed by rememberSaveable { mutableStateOf(false) }
    var all by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(all || showWeek || heatOpen) {
        if(all) { all=false;select(today) } else { heatOpen=false;showWeek=false }
    }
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
    val overdue = remember(entries,day,today,all) {
        if (all || day != today) emptyList()
        else children[null].orEmpty().filter { it.isOverdueOnce(today) }
    }
    var showOverdue by rememberSaveable(day,all,overdue.isEmpty()) { mutableStateOf(false) }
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
    val completedRows=flatten(done.asReversed())
    val list = rememberLazyListState()
    LaunchedEffect(day, all) {
        expanded = null
        val normal = dailyRows.indexOfFirst { it.first.task.id == highlight }
        val lasting = longRows.indexOfFirst { it.first.task.id == highlight }
        val finished=completedRows.indexOfFirst { it.first.task.id==highlight }
        if(finished>=0) completed=true
        val index = when {
            normal >= 0 -> 2 + normal
            lasting >= 0 -> 3 + dailyRows.size.coerceAtLeast(1) + lasting
            finished>=0 -> 4 + dailyRows.size.coerceAtLeast(1)+longRows.size.coerceAtLeast(1)+
                (if(overdue.isEmpty()) 0 else 1 + if(showOverdue) flatten(overdue).size else 0) + finished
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
                Box(Modifier.size(44.dp).clip(CircleShape).tap(action=focus),Alignment.Center) {
                    Icon(androidx.compose.ui.res.painterResource(com.chimafok.todo.R.drawable.ic_clock),"专注空间",tint=Lime)
                }
                Text(if (all) "今天" else "全部", Modifier.clip(CircleShape).tap {
                    if (all) select(today)
                    all = !all
                }.padding(horizontal = 16.dp, vertical = 14.dp), color = Muted, fontSize = 16.sp)
            }
            if(all) Row(Modifier.fillMaxWidth().padding(top=12.dp).clip(Soft).background(Panel)
                .tap("搜索待办和备忘录") { multi=null;find=true }.padding(15.dp),
                horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                Icon(Icons.Default.Search,null,tint=Muted)
                Text("搜索、筛选与多选",color=Muted)
            }
            CountdownBar(entries,focus)
            AnimatedVisibility(!all) {
                Column {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        val turn by animateFloatAsState(if(heatOpen) 180f else 0f,bounce(),label="heat")
                        Row(Modifier.clip(CircleShape).tap { showWeek=false;heatOpen=!heatOpen }.padding(vertical=11.dp),
                            verticalAlignment=Alignment.CenterVertically) {
                            Text(day.format(dateFmt),color=Muted,fontSize=16.sp)
                            Icon(Icons.Default.KeyboardArrowDown,if(heatOpen) "收起热力图" else "展开热力图",
                                Modifier.graphicsLayer { rotationZ=turn },tint=Muted)
                        }
                        Spacer(Modifier.weight(1f))
                        if (day!=today) Text("今天",Modifier.clip(CircleShape).tap { select(today) }.padding(8.dp),color=Lime)
                        Box {
                            IconButton({modeMenu=true}) { Icon(Icons.Default.List,"安排视图",tint=if(showWeek)Lime else Muted) }
                            DropdownMenu(modeMenu,{modeMenu=false},containerColor=Panel) {
                                listOf("清单","时间轴","七天概览").forEachIndexed { i,title ->
                                    DropdownMenuItem(text={Text(title,color=PaperText)},onClick={
                                        modeMenu=false;heatOpen=false;showWeek=i==2;plan=i==1
                                    })
                                }
                            }
                        }
                        IconButton({picker=true}) { Icon(Icons.Default.DateRange,"选择日期",tint=Muted,modifier=Modifier.size(20.dp)) }
                    }
                    Spacer(Modifier.height(6.dp))
                    AnimatedContent(heatOpen,transitionSpec={
                        (fadeIn(tween(160,80)) togetherWith fadeOut(tween(100))).using(SizeTransform { _,_->bounce() })
                    },label="activity") { opened ->
                        if(opened) HeatCalendar(entries,today,day,select)
                        else WeekRail(today,day,select)
                    }
                    AnimatedVisibility(showWeek,enter=expandVertically(bounce())+fadeIn(),exit=shrinkVertically(bounce())+fadeOut()) {
                        WeekOverview(entries,day,today,minutes) { showWeek=false;select(it) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp), verticalAlignment = Alignment.CenterVertically) {
                ProgressTrack(done.size.toFloat() / current.size.coerceAtLeast(1),Modifier.weight(1f))
                Spacer(Modifier.width(16.dp))
                Rolling("${done.size} / ${current.size}", size = 16, color = if (done.isEmpty()) Muted else Lime)
                if(!all && day==today) {
                    IconButton({choose=true},Modifier.semantics {contentDescription="今日重点"}) {
                        val color=if(priorities.isNotEmpty()) Lime else Muted
                        Canvas(Modifier.size(22.dp)) {
                            val a=Offset(size.width*.15f,size.height*.68f)
                            val b=Offset(size.width*.5f,size.height*.27f)
                            val c=Offset(size.width*.85f,size.height*.68f)
                            drawLine(color,a,b,1.5.dp.toPx()); drawLine(color,b,c,1.5.dp.toPx())
                            for(point in listOf(a,b,c)) drawCircle(color,3.dp.toPx(),point)
                        }
                    }
                }
            }
            if(!all && day==today) {
                val next=priorities.firstOrNull()
                PickLine(next,minutes[next?.task?.id] ?: 25,focus,locate) { choose=true }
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
                val firstTag=labels[task.id]?.firstOrNull()
                val detail=listOfNotNull(stamp,planned[task.id]?.let { "计划 $it" }).joinToString(" · ").ifBlank { null }
                TaskTile(entry, detail, kids, isOpen, {
                    branches = if (isOpen) branches - task.id else branches + task.id
                }, task.id == highlight, expanded == task.id,
                    { expanded = if (expanded == task.id) null else task.id },
                    { toggle(entry) }, { edit(entry) }, { addChild(entry) }, { remove(entry) }, { timer(entry) },
                    Modifier.animateItem(fadeInSpec = tween(180), placementSpec = bounce(), fadeOutSpec = tween(160)).then(branch),
                    { multi=task.id;find=true },firstTag,hues[firstTag]) {
                    RowTools(entry,entries,labels,minutes,locate,source)
                }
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
        if (overdue.isNotEmpty()) item("overdue-heading") {
            val angle by animateFloatAsState(if (showOverdue) 180f else 0f,bounce(),label="overdue")
            Row(Modifier.fillMaxWidth().animateItem().clip(Soft)
                .semantics { stateDescription=if (showOverdue) "已展开" else "已收起" }
                .tap { showOverdue = !showOverdue }.heightIn(min=48.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionLine("Overdue",overdue.size,false) }
                Icon(Icons.Default.KeyboardArrowDown,null,Modifier.graphicsLayer { rotationZ=angle },Muted)
            }
        }
        if (showOverdue) rows(flatten(overdue))
        if (done.isNotEmpty()) item("done-label") {
            val angle by animateFloatAsState(if (completed) 180f else 0f, bounce(), label = "chevron")
            Row(Modifier.fillMaxWidth().animateItem().clip(Soft).tap { completed = !completed }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("已完成   ${done.size}", color = Muted, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Icon(Icons.Default.KeyboardArrowDown, null, Modifier.graphicsLayer { rotationZ = angle }, Muted)
            }
        }
        if (completed) rows(completedRows)
    }
    if(find) FindBoard(entries,labels,today,multi,{ find=false;multi=null },{find=false;locate(it)},{find=false;source(it)})
    if(choose) PickDialog(entries,today,picks,minutes,{choose=false}) { choose=false;plan=true }
    if(plan) PlanDayDialog(db,day,entries,if(day==today)picks else emptyList()) { plan=false }
    if (picker) TodoDatePicker(day, { picker = false }) { select(it); picker = false }
}

internal fun shortDay(date:LocalDate) =
    (if (date.year == LocalDate.now().year) "" else "${date.year}/") + "${date.monthValue}/${date.dayOfMonth}"

@Composable
private fun SectionLine(label:String, count:Int, accent:Boolean) {
    val tone = if (accent) Lime else PaperText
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
                     toggle: () -> Unit, edit: () -> Unit, addChild: () -> Unit, remove: () -> Unit, timer: () -> Unit, modifier: Modifier,
                     multi:()->Unit,firstTag:String?,hue:Int?,more:@Composable ()->Unit) {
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
    val surface = if (weight && !done) tone(0xFF242C1C,0xFFE6F3D9) else tone(0xFF202024,0xFFFFFFFF)
    val rim = if (weight && !done) Lime.copy(.23f) else PaperText.copy(.09f)
    val corner = lerp(surface,Lime,.16f*emphasis)
    val edge = lerp(rim,Lime,.76f*emphasis)
    val tilt by animateFloatAsState(if (expanded) 90f else 0f,bounce(),label="more")
    val textColor by animateColorAsState(if (checked) Muted else PaperText, label = "checked")
    LaunchedEffect(checking) {
        if (checking) { delay(700); checking = false }
    }
    SwipeToDismissBox(state, modifier = modifier.testTag("row-${task.id}").clip(Soft), backgroundContent = {
        val editing = state.dismissDirection == SwipeToDismissBoxValue.EndToStart
        Box(Modifier.fillMaxSize().background(if (editing) tone(0xFF323045,0xFFE7E1FC) else tone(0xFF35422A,0xFFD9EDCE))
            .padding(horizontal = 22.dp), if (editing) Alignment.CenterEnd else Alignment.CenterStart) {
            Icon(when {
                editing -> Icons.Default.Edit
                group -> Icons.Default.KeyboardArrowDown
                done -> Icons.Default.Refresh
                else -> Icons.Default.Check
            }, null, tint=if (editing) PaperText else Lime)
        }
    }) {
        Column(Modifier.fillMaxWidth().clip(Soft)
            .background(Brush.linearGradient(listOf(corner, if (weight && !done) tone(0xFF191F18,0xFFEFF8E4) else Panel)))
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
                Row(Modifier.weight(1f).clip(Soft).combinedClickable(onLongClickLabel="多选",onLongClick=multi,
                    onClick={if(group) branch()})
                    .padding(vertical = if (task.parentId != null) 10.dp else 17.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(task.title, fontSize = 18.sp, lineHeight = 25.sp, fontWeight = FontWeight.Medium,
                            color = textColor, textDecoration = if (checked) TextDecoration.LineThrough else null,
                            maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                        if(firstTag!=null) Text("# $firstTag",color=accentAt(hue ?: Appearance.accent),
                            fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        if (group || date != null) Text(listOfNotNull(
                            if (group) "${kids.count { it.task.status == TaskStatus.COMPLETED }} / ${kids.size}" else null,
                            date).joinToString("  ·  "), color=if (group) Lime else Muted,fontSize=14.sp)
                    }
                    task.dueTime?.let {
                        val tint = if ((weight || highlighted) && !done) Lime else tone(0xFFC4C4CD,0xFF56635B)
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
                        more()
                        Pill("删除", click = remove)
                        if (entry.repeating) Text("重复",Modifier.padding(vertical=13.dp), color = Muted)
                    }
                }
            }
        }
    }
}
