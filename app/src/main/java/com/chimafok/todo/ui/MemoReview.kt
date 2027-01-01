@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.chimafok.todo.ui

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.chimafok.todo.domain.RecurrenceFrequency
import com.chimafok.todo.memo.*
import java.time.*

private fun Suggestion.scheduleLabel():String {
    val repeat=when(frequency) {
        RecurrenceFrequency.DAILY -> "每天"
        RecurrenceFrequency.WEEKDAYS -> "每周"+weekdays.joinToString("、") { "一二三四五六日"[it.ordinal].toString() }
        RecurrenceFrequency.MONTHLY -> "每月"+(1..31).filter { (mask and (1 shl (it-1)))!=0 }.joinToString("、")+"日"
        else -> null
    }
    val date=when {
        start!=null && due!=null -> shortDay(start)+" – "+shortDay(due)
        longTerm && due!=null -> shortDay(due)+" 截止"
        longTerm -> "不限日期"
        else -> due?.let(::shortDay)
    }
    return listOfNotNull(if(longTerm) "长期" else null,date,time?.toString(),repeat,until?.let { "至 "+shortDay(it) }).joinToString(" · ")
}

@Composable
internal fun ReviewPage(model:MemoWorkspace,review:Review,added:(String,Int)->Unit) {
    val rows=review.rows
    var editing by remember { mutableStateOf<Pair<Suggestion,Boolean>?>(null) }
    val all=rows.all { it.selected && it.children.all { c -> c.selected } }
    fun replace(item:Suggestion,check:Boolean=false) {
        val next=rows.map { root ->
            if(root.id==item.id) item else root.copy(children=root.children.map {
                if(it.id==item.id) item else it
            })
        }
        if(check) model.revise(next) else model.select(next)
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(horizontal=20.dp,vertical=16.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            BackCircle { model.back() }
            Text(if(model.manual) "选区转待办" else "提取待办",Modifier.weight(1f).padding(start=12.dp),fontSize=24.sp,fontWeight=FontWeight.Bold)
            Text(if(all) "全不选" else "全选",Modifier.clip(CircleShape).tap {
                model.select(rows.map { it.copy(selected=!all,children=it.children.map { c -> c.copy(selected=!all) }) })
            }.padding(12.dp),color=Lime,fontSize=16.sp)
        }
        Row(Modifier.padding(top=18.dp,bottom=14.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Spark(Lime)
            Text(if(model.manual) "选中文字" else "DeepSeek Flash",fontSize=15.sp,color=Muted)
            if(review.skipped>0) Text("·  已过滤 ${review.skipped} 项重复",color=Muted,fontSize=14.sp)
        }
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp),
            contentPadding=PaddingValues(bottom=16.dp)) {
            itemsIndexed(rows,key={_,row->row.id}) { index,root ->
                var open by remember { mutableStateOf(true) }
                Column(Modifier.fillMaxWidth().animateItem().clip(Soft).background(Panel)
                        .border(1.dp,if(root.selected) Lime.copy(.18f) else Subtle,Soft)
                        .padding(horizontal=8.dp,vertical=9.dp)) {
                    if(root.appendTo!=null) Text("追加至已有任务",Modifier.padding(start=14.dp,top=6.dp),color=Lime)
                    SuggestionLine(root,false,open,{ open=!open },{ editing=root to false },index+1) {
                        replace(root.copy(selected=it.selected))
                    }
                    AnimatedVisibility(open && root.children.isNotEmpty()) {
                        Row(Modifier.padding(start=20.dp,bottom=3.dp).height(IntrinsicSize.Min)) {
                            Box(Modifier.fillMaxHeight().width(1.dp).background(Lime.copy(.3f)))
                            Column(Modifier.weight(1f).padding(start=6.dp)) {
                                root.children.forEach { c ->
                                    SuggestionLine(c.copy(selected=c.selected && root.selected),true,false,{},
                                        { editing=c to true }) { changed ->
                                        replace(root.copy(selected=root.selected || changed.selected,
                                            children=root.children.map { if(it.id==c.id) changed else if(!root.selected) it.copy(selected=false) else it }))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if(rows.any { it.pick && it.selected }) Text("确认后替换今日重点",color=Lime)
        FollowUpField(model)
        model.error?.let { Text(it,Modifier.padding(bottom=10.dp),color=Lime) }
        val enabled=review.count>0 && !model.busy && !model.saving && rows.count { it.selected && it.pick }<=3
        Box(Modifier.fillMaxWidth().height(58.dp).clip(CircleShape).background(if(enabled) Lime else Subtle)
            .then(if(enabled) Modifier.tap { model.confirm(added) } else Modifier),Alignment.Center) {
            Text(if(model.saving) "处理中…" else "确认添加 ${review.count} 项",fontSize=18.sp,
                fontWeight=FontWeight.SemiBold,color=if(enabled) Ink else Muted)
        }
    }
    editing?.let { (item,child) ->
        SuggestionEditor(item,child,{ editing=null }) { next -> editing=null; replace(next,true) }
    }
}

@Composable
private fun SuggestionLine(item:Suggestion,child:Boolean,open:Boolean,expand:()->Unit,
                           edit:()->Unit,ordinal:Int?=null,change:(Suggestion)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(46.dp).clip(CircleShape).tap(if (item.selected) "取消选择" else "选择") {
            change(item.copy(selected=!item.selected))
        },Alignment.Center) { CompletionMark(item.selected,false,false) }
        Column(Modifier.weight(1f).clip(Soft).tap { if (item.children.isNotEmpty()) expand() else edit() }
            .padding(vertical=10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text((ordinal?.let { "$it  " } ?: "")+(item.amount?.let { "体重  "+kilograms(it)+" kg" } ?: item.title),Modifier.weight(1f,fill=false),color=if(item.selected) PaperText else Muted,
                    fontWeight=FontWeight.SemiBold,fontSize=if(child) 17.sp else 19.sp)
                if(item.children.isNotEmpty()) Icon(if(open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    if(open) "收起" else "展开",Modifier.size(21.dp),Muted)
            }
            item.scheduleLabel().takeIf { it.isNotBlank() }?.let {
                Text(it,color=if(item.selected) Lime else Muted,fontSize=15.sp)
            }
            val extra=buildList {
                if(item.pick) add("今日重点")
                item.minutes?.let { add("$it 分钟") }
                addAll(item.labels.map { "#$it" })
            }
            if(extra.isNotEmpty()) Text(extra.joinToString("  "),color=Lime,fontSize=15.sp)
            if(item.notes.isNotBlank()) Text(item.notes,maxLines=3,color=Muted,fontSize=15.sp)
            item.prior?.let { Text("覆盖原记录 "+kilograms(it.tenths)+" kg",color=tone(0xFFFFC483,0xFF955310)) }
            item.similar?.let { Text("可能重复 · "+it,color=tone(0xFFFFC483,0xFF955310),fontSize=15.sp) }
        }
        if (item.appendTo==null) IconButton(edit) { Icon(Icons.Default.Edit,"编辑建议",Modifier.size(19.dp),Muted) }
    }
}

@Composable
private fun SuggestionEditor(initial:Suggestion,child:Boolean,close:()->Unit,save:(Suggestion)->Unit) {
    var item by remember { mutableStateOf(initial) }
    var calendar by remember { mutableIntStateOf(0) }
    var clock by remember { mutableStateOf(false) }
    var tags by remember { mutableStateOf(false) }
    var duration by remember { mutableStateOf(false) }
    val today=LocalDate.now()
    val session by com.chimafok.todo.reminders.ReminderRuntime.alerts.session.collectAsState()
    val valid=item.valid(child)
    ModalBottomSheet(onDismissRequest=close,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
        containerColor=Panel,contentColor=PaperText) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=22.dp)
            .padding(bottom=28.dp).imePadding(),verticalArrangement=Arrangement.spacedBy(13.dp)) {
            if(initial.amount!=null) {
                var value by remember { mutableStateOf(kilograms(initial.amount)) }
                val amount=parseWeight(value)
                Text("记录体重",fontSize=23.sp)
                OutlinedTextField(value,{value=it},singleLine=true,label={Text("kg")},
                    keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Decimal))
                Pill(shortDay(requireNotNull(item.due))) { calendar=2 }
                val ok=amount!=null && requireNotNull(item.due)<=today
                Pill("保存",ok,Modifier.fillMaxWidth()) { if(ok) save(item.copy(amount=amount)) }
                return@Column
            }
            Text(if(child) "编辑子任务" else "编辑待办",fontSize=23.sp,fontWeight=FontWeight.SemiBold)
            OutlinedTextField(item.title,{ if(it.length<=200) item=item.copy(title=it) },
                Modifier.fillMaxWidth().testTag("suggestionTitle"),singleLine=true,shape=Soft,label={ Text("标题") })
            OutlinedTextField(item.notes,{ if(it.length<=20000) item=item.copy(notes=it) },
                Modifier.fillMaxWidth(),maxLines=5,shape=Soft,label={ Text("备注") })
            if(!child) Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Pill("待办",!item.longTerm) { item=item.copy(longTerm=false,start=null,due=item.due ?: today) }
                Pill("长期",item.longTerm) { item=item.copy(longTerm=true,frequency=null,mask=0,until=null) }
            }
            FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                if(item.longTerm) ClearableChip(item.start?.let { "从 "+shortDay(it) } ?: "开始日","清除开始日",
                    if(item.start!=null) ({ item=item.copy(start=null) }) else null) { calendar=1 }
                ClearableChip(item.due?.let { (if(item.longTerm) "至 " else "")+shortDay(it) } ?:
                    if(child) "随父任务" else "截止日","清除日期",
                    if((item.longTerm || child) && item.due!=null) ({ item=item.copy(due=null,start=null,time=null) }) else null) { calendar=2 }
                if(child || item.due!=null) ClearableChip(item.time?.toString() ?: "时间","清除时间",
                    if(item.time!=null) ({ item=item.copy(time=null) }) else null) { clock=true }
                if(!child) {
                    Pill(item.minutes?.let { "$it 分钟" } ?: "用时",item.minutes!=null) { duration=true }
                    Pill(item.labels.takeIf { it.isNotEmpty() }?.joinToString(" ") { "#$it" } ?: "标签",
                        item.labels.isNotEmpty()) { tags=true }
                    if(item.pick || (item.children.isEmpty() && (item.due==today || item.longTerm)))
                        Pill("今日重点",item.pick) { item=item.copy(pick=!item.pick) }
                }
                if(item.time!=null && session!=null)
                    Pill(if(item.remind) "到点提醒 ✓" else "到点提醒",item.remind) { item=item.copy(remind=!item.remind) }
            }
            if(!child && !item.longTerm) {
                FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("不重复" to null,"每天" to RecurrenceFrequency.DAILY,"每周" to RecurrenceFrequency.WEEKDAYS,
                        "每月" to RecurrenceFrequency.MONTHLY).forEach { (label,choice) ->
                        Pill(label,item.frequency==choice) {
                            val date=item.due ?: today
                            val bits=when(choice) {
                                RecurrenceFrequency.WEEKDAYS -> 1 shl date.dayOfWeek.ordinal
                                RecurrenceFrequency.MONTHLY -> 1 shl (date.dayOfMonth-1)
                                else -> 0
                            }
                            if(choice!=item.frequency) item=item.copy(frequency=choice,mask=bits,until=item.until.takeIf { choice!=null })
                        }
                    }
                }
                if(item.frequency==RecurrenceFrequency.WEEKDAYS || item.frequency==RecurrenceFrequency.MONTHLY)
                    NumberGrid(item.frequency==RecurrenceFrequency.MONTHLY,item.mask) { item=item.copy(mask=item.mask xor it) }
                if(item.frequency!=null) ClearableChip(item.until?.let { "至 "+shortDay(it) } ?: "无截止日","清除截止日",
                    if(item.until!=null) ({ item=item.copy(until=null) }) else null) { calendar=3 }
            }
            if (!valid) Text("请检查标题和日期范围",color=MaterialTheme.colorScheme.error)
            Pill("保存",valid,Modifier.fillMaxWidth()) { if(valid) save(item) }
        }
    }
    if (calendar!=0) TodoDatePicker(when(calendar) { 1->item.start; 2->item.due; else->item.until } ?: today,
        { calendar=0 }) { d ->
        item=when(calendar) { 1->item.copy(start=d); 2->item.copy(due=d); else->item.copy(until=d) }
        calendar=0
    }
    if(tags) LabelPicker(item.labels,{tags=false},previewOnly=true) { item=item.copy(labels=it);tags=false }
    if(duration) EstimatePicker(item.minutes ?: 25,{duration=false}) { item=item.copy(minutes=it);duration=false }
    if (clock) TodoTimePicker(item.time ?: LocalTime.of(9,0),{clock=false}) { item=item.copy(time=it); clock=false }
}
