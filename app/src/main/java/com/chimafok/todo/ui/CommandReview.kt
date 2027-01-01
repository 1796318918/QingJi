package com.chimafok.todo.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.chimafok.todo.memo.*
import com.chimafok.todo.data.eligiblePicks
import java.time.*

@Composable
internal fun FollowUpField(model:MemoWorkspace) {
    var text by remember { mutableStateOf("") }
    val keyboard=LocalSoftwareKeyboardController.current
    fun send() {
        if(model.busy) model.cancel() else if(text.isNotBlank() && !model.saving) {
            keyboard?.hide()
            model.refine(text) { text="" }
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical=9.dp).clip(CircleShape).background(Panel)
        .border(1.dp,Rim,CircleShape).padding(start=16.dp),verticalAlignment=Alignment.CenterVertically) {
        BasicTextField(text,{if(it.length<=1000) text=it},Modifier.weight(1f),
            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Send),keyboardActions=KeyboardActions(onSend={send()}),
            readOnly=model.busy || model.saving,maxLines=3,cursorBrush=SolidColor(Lime),
            textStyle=TextStyle(color=PaperText,fontSize=16.sp),
            decorationBox={ inner -> Box {
                if(text.isEmpty()) Text("继续调整，如「第二项放明天」",color=Muted,fontSize=15.sp)
                inner()
            } })
        IconButton(::send,enabled=model.busy || text.isNotBlank() && !model.saving) {
            if(model.busy) Icon(Icons.Default.Close,"取消调整",tint=Lime)
            else Icon(Icons.AutoMirrored.Filled.Send,"调整预览",tint=if(text.isBlank()) Muted else Lime)
        }
    }
}

@Composable
internal fun CommandReview(model:MemoWorkspace,op:Operation,done:(Int)->Unit) {
    var planning by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MatchRow?>(null) }
    val active=!model.busy && !model.saving
    val changed=op.changes
    val changes=changed.map { it.task.id }.toSet()
    val picks=changed.count { it.pick }
    val today=LocalDate.now()
    val eligible=remember(op.snapshot,today) { eligiblePicks(op.snapshot,today).map { it.task.id }.toSet() }
    val plan=op.rows.filter { it.task.id in op.selected && it.task.id in eligible }
    Dialog({ model.back() },properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize(),color=Ink,contentColor=PaperText) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(20.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    BackCircle { model.back() }
                    Text(if(op.command.query && changed.isNotEmpty()) "核对修改" else op.command.action.label,
                        Modifier.weight(1f).padding(start=10.dp),fontSize=24.sp,fontWeight=FontWeight.Bold)
                    if(op.rows.size>1) {
                        val all=op.selected.size==op.rows.size
                        TextButton({ model.updateOperation(op.copy(
                            selected=if(all) emptySet() else op.rows.map { it.task.id }.toSet()))
                        },enabled=active) { Text(if(all) "全不选" else "全选",color=Lime) }
                    }
                }
                Text(op.summary,Modifier.padding(vertical=14.dp),color=Muted,fontSize=17.sp,lineHeight=26.sp)
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(op.rows,key={_,row -> row.task.id}) { index,row ->
                        val id=row.task.id
                        val checked=id in op.selected
                        val bg by animateColorAsState(if(checked) Lime.copy(if(row.changed) .13f else .05f) else Panel,label="selected")
                        Row(Modifier.fillMaxWidth().animateItem().clip(Soft).background(bg).tap {
                            val selected=if(checked) op.selected-id else op.selected+id
                            model.updateOperation(op.copy(selected=selected))
                        }.padding(start=14.dp,end=6.dp,top=12.dp,bottom=12.dp),verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                Text("${index+1}  ${row.task.title}",fontSize=18.sp,fontWeight=FontWeight.Medium)
                                Text(row.detail,fontSize=15.sp,lineHeight=23.sp,color=if(checked && row.changed) Lime else Muted)
                            }
                            if(row.task.taskKind!="WEIGHT") IconButton({editing=row},enabled=active) {
                                Icon(Icons.Default.Edit,"编辑这一项",tint=Muted,modifier=Modifier.size(19.dp))
                            }
                            Checkbox(checked,null,modifier=Modifier.padding(end=8.dp),
                                colors=CheckboxDefaults.colors(checkedColor=Lime,checkmarkColor=Ink))
                        }
                    }
                }
                if(picks>0) Text(if(picks>3) "最多选择三件重点" else "确认后替换今日重点",color=Lime)
                if(op.rows.isNotEmpty()) FollowUpField(model)
                model.error?.let { Text(it,color=Lime) }
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    if(changed.isNotEmpty()) {
                        Pill("返回修改",false,Modifier.weight(1f)) { model.back() }
                        Pill(if(model.saving) "保存中…" else "确认 ${changes.size} 项",active && picks<=3,Modifier.weight(1.3f)) {
                            if(active && picks<=3) model.applyCommand(changes,done)
                        }
                    } else if(op.command.query && plan.isNotEmpty()) {
                        Pill("排程 ${plan.size} 项",false,Modifier.weight(1f)) { if(active) planning=true }
                        Pill("设为今日重点",plan.size<=3,Modifier.weight(1.5f)) {
                            if(active) model.updateOperation(op.copy(rows=op.rows.map { row ->
                                if(row in plan) row.copy(pick=true) else row
                            }))
                        }
                    } else Pill("返回",true,Modifier.fillMaxWidth()) { model.back() }
                }
            }
        }
        editing?.let { original ->
            RowEditor(original,{editing=null}) { next ->
                model.updateOperation(op.copy(rows=op.rows.map { if(it.task.id==original.task.id) next else it },
                    selected=op.selected+original.task.id))
                editing=null
            }
        }
        if(planning && plan.isNotEmpty()) PlanDayDialog(model.db,today,op.snapshot,plan.map { it.task.id },
            selectedOnly=true) { planning=false }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RowEditor(original:MatchRow,close:()->Unit,save:(MatchRow)->Unit) {
    var row by remember { mutableStateOf(original) }
    var title by remember { mutableStateOf(original.newTitle ?: original.task.title) }
    var dialog by remember { mutableStateOf("") }
    val t=original.task
    val today=LocalDate.now()
    val valid=title.isNotBlank() && (row.date==null || t.startDate==null || requireNotNull(row.date)>=t.startDate)
    ModalBottomSheet(onDismissRequest=close,containerColor=Panel,contentColor=PaperText,
        sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp)
            .padding(bottom=26.dp).imePadding(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(title,{if(it.length<=200) title=it},Modifier.fillMaxWidth(),shape=Soft,singleLine=true)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Pill(row.date?.let(::shortDay) ?: "日期",row.date!=null) { dialog="date" }
                ClearableChip(row.time?.toString() ?: "时间","清除时间",
                    if(row.time==null) null else ({row=row.copy(time=null)})) { dialog="time" }
                Pill(row.minutes?.let { "$it 分钟" } ?: "预计用时",row.minutes!=null) { dialog="estimate" }
                Pill(row.add.takeIf { it.isNotEmpty() }?.joinToString(" ") { "#$it" } ?: "添加标签",row.add.isNotEmpty()) { dialog="tags" }
                if(row.children.isEmpty() && row.steps.isEmpty()) {
                    Pill("今日重点",row.pick) { row=row.copy(pick=!row.pick,complete=false) }
                    Pill("完成",row.complete) { row=row.copy(complete=!row.complete,pick=false) }
                }
            }
            row.steps.forEachIndexed { i,step ->
                Row(verticalAlignment=Alignment.CenterVertically) {
                    OutlinedTextField(step,{text-> if(text.length<=200) row=row.copy(steps=row.steps.toMutableList().apply {set(i,text)}) },
                        Modifier.weight(1f),shape=Soft,singleLine=true)
                    IconButton({ row=row.copy(steps=row.steps.filterIndexed { n,_ -> n!=i }) }) { Icon(Icons.Default.Close,"移除步骤") }
                }
            }
            val ok=valid && row.steps.none(String::isBlank) && row.steps.distinct().size==row.steps.size
            Pill("更新预览",ok,Modifier.fillMaxWidth()) {
                if(ok) save(row.copy(newTitle=title.trim().takeUnless { it==t.title }))
            }
        }
    }
    when(dialog) {
        "date" -> TodoDatePicker(row.date ?: today,{dialog=""}) { row=row.copy(date=it); dialog="" }
        "time" -> TodoTimePicker(row.time ?: LocalTime.of(9,0),{dialog=""}) { row=row.copy(date=row.date ?: today,time=it); dialog="" }
        "estimate" -> EstimatePicker(row.minutes ?: row.estimate ?: 25,{dialog=""}) { row=row.copy(minutes=it);dialog="" }
        "tags" -> LabelPicker(row.add,{dialog=""},previewOnly=true) { row=row.copy(add=it);dialog="" }
    }
}
