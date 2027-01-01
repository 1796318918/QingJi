package com.chimafok.todo.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.withTransaction
import com.chimafok.todo.data.*
import com.chimafok.todo.data.Entry
import com.chimafok.todo.domain.TaskStatus
import com.chimafok.todo.reminders.ReminderRuntime
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.*
import org.json.JSONArray

@Composable
internal fun PlanPanel(title:String,close:()->Unit,content:@Composable ColumnScope.()->Unit) {
    Dialog(close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(12.dp),Alignment.BottomCenter) {
            Surface(Modifier.widthIn(max=600.dp).fillMaxWidth().heightIn(max=720.dp),shape=Soft,color=Panel,contentColor=PaperText) {
                Column(Modifier.padding(horizontal=18.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(title,Modifier.weight(1f),fontSize=23.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Pill("返回",click=close)
                    }
                    content()
                }
            }
        }
    }
}

@Composable
internal fun EstimatePicker(current:Int,close:()->Unit,save:(Int)->Unit) {
    var input by remember { mutableStateOf(current.toString()) }
    PlanPanel("预计用时",close) {
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            listOf(10,15,25,45,60,90).forEach { n -> Pill("$n′",input=="$n") { input="$n" } }
        }
        OutlinedTextField(input,{ if(it.length<=4 && it.all(Char::isDigit)) input=it },Modifier.fillMaxWidth(),
            label={Text("分钟")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),shape=Soft)
        val n=input.toIntOrNull() ?: 0
        Pill("确定",n in 1..1440,Modifier.fillMaxWidth()) { if(n in 1..1440) save(n) }
    }
}

@Composable
internal fun LabelPicker(initial:List<String>,close:()->Unit,previewOnly:Boolean=false,save:(List<String>)->Unit) {
    val db=ReminderRuntime.database
    val tags by remember { db.dao().tags() }.collectAsStateWithLifecycle(emptyList())
    val colors by remember { db.extras().watch("tagColor") }.collectAsStateWithLifecycle(emptyList())
    var selected by remember { mutableStateOf(initial.toSet()) }
    var name by remember { mutableStateOf("") }
    var hue by remember { mutableIntStateOf(Appearance.accent) }
    var pending by remember { mutableStateOf(mapOf<String,Int>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val typed=name.trim().removePrefix("#").trim()
    PlanPanel("标签",close) {
        FlowRow(Modifier.fillMaxWidth().weight(1f,false).verticalScroll(rememberScrollState()),
            horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            (tags.map { it.name }+selected+pending.keys).distinct().forEach { label ->
                val id=tags.find { it.name==label }?.id
                val i=pending[label] ?: colors.find { it.id==id }?.value?.toIntOrNull() ?: Appearance.accent
                val tint=accentAt(i.coerceIn(0,5))
                Text((if(label in selected) "✓ " else "# ")+label,Modifier.clip(CircleShape)
                    .background(if(label in selected) tint else Subtle)
                    .tap { selected=if(label in selected) selected-label else selected+label }
                    .padding(14.dp),color=if(label in selected) Ink else tint)
            }
        }
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(name,{if(it.length<=50)name=it},Modifier.weight(1f),label={Text("标签名")},singleLine=true,shape=Soft)
            Pill("＋") { if(typed.isNotEmpty()) { pending=pending+(typed to hue);selected=selected+typed;name="" } }
        }
        if(!previewOnly) Palette(hue) { hue=it }
        if(error) Text("标签保存失败",color=Lime)
        Pill("确定",true,Modifier.fillMaxWidth()) {
            if(!busy) {
                busy=true
                val final=if(typed.isNotEmpty()) selected+typed else selected
                val choices=if(typed.isNotEmpty()) pending+(typed to hue) else pending
                scope.launch {
                    try {
                        if(!previewOnly) db.withTransaction {
                            for((key,color) in choices) if(key in final) {
                                val id=tagKeys(db,listOf(key)).single()
                                db.extras().put(Extra("tagColor",id,color.toString()))
                            }
                        }
                        save(final.toList())
                    } catch(e:CancellationException){ throw e }
                    catch(_:Exception){ error=true }
                    finally { busy=false }
                }
            }
        }
    }
}

@Composable
internal fun TemplateLibrary(day:LocalDate,imported:(Int)->Unit) {
    val db=ReminderRuntime.database
    val templates by remember { db.extras().watch("template") }.collectAsStateWithLifecycle(emptyList())
    var open by remember { mutableStateOf(false) }
    var dropping by remember { mutableStateOf<String?>(null) }
    val scope=rememberCoroutineScope()
    if(templates.isNotEmpty()) Pill("模板") { open=true }
    if(open) PlanPanel("我的模板",{open=false}) {
        LazyColumn(Modifier.weight(1f,false)) {
            items(templates,key={it.id}) { row ->
                val title=remember(row) { runCatching { JSONArray(row.value).getJSONObject(0).getString("title") }.getOrDefault("不可用") }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text(title,Modifier.weight(1f).tap { dropping=row.id }.padding(vertical=16.dp),fontSize=18.sp)
                    Text("删除",Modifier.tap { dropping="remove"+row.id }.padding(12.dp),color=Muted)
                }
                if(dropping==row.id) CopySheet(row.value,day,{dropping=null}) { imported(1) }
                if(dropping=="remove"+row.id) Pill("确认删除模板") { scope.launch { db.extras().delete("template",row.id);dropping=null } }
            }
        }
    }
}

@Composable
private fun CopySheet(value:String,initial:LocalDate,close:()->Unit,saved:(String)->Unit) {
    var date by remember { mutableStateOf(initial) }
    var picker by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val array=remember(value) { runCatching { JSONArray(value) }.getOrDefault(JSONArray()) }
    PlanPanel("创建副本",close) {
        Pill(date.format(dateFmt)) { picker=true }
        LazyColumn(Modifier.weight(1f,false)) {
            items(array.length()) { i ->
                val node=array.optJSONObject(i)
                Text((if(i!=0)"└   " else "")+node?.optString("title"),Modifier.padding(vertical=5.dp),fontSize=17.sp)
            }
        }
        if(error) Text("无法创建，请检查日期",color=Lime)
        Pill("添加",true,Modifier.fillMaxWidth()) {
            if(!busy) { busy=true;scope.launch {
                try { saved(useTemplate(ReminderRuntime.database,value,date)) }
                catch(e:CancellationException){ throw e }
                catch(_:Exception){ error=true }
                finally { busy=false }
            } }
        }
        if(picker) TodoDatePicker(date,{picker=false}) { date=it;picker=false }
    }
}

@Composable
internal fun RowTools(entry:Entry,entries:List<Entry>,labels:Map<String,List<String>>,minutes:Map<String,Int>,
                      locate:(String)->Unit,source:(String)->Unit) {
    val id=entry.task.id
    val db=ReminderRuntime.database
    val link by produceState<String?>(null,id) {
        val target=db.extras().get("source",id)?.value
        if(target!=null && db.extras().get("memo",target)?.value?.let {
            runCatching { org.json.JSONObject(it).optBoolean("trashed") }.getOrDefault(false)
        }!=true) value=target
    }
    link?.let { Pill("原文") { source(it) } }
    if(entry.task.taskKind=="WEIGHT") return
    val scope=rememberCoroutineScope()
    var copy by remember { mutableStateOf<String?>(null) }
    var state by remember { mutableStateOf("存为模板") }
    fun tree()=makeTemplate(entries,id,minutes,labels)
    Pill("复制") { runCatching { tree() }.onSuccess { copy=it }.onFailure { state="模板过大" } }
    Pill(state,state=="已保存") {
        if(state!="已保存") scope.launch {
            try {
                val value=tree()
                db.extras().put(Extra("template",UUID.randomUUID().toString(),value))
                state="已保存"
            } catch(e:CancellationException){ throw e }
            catch(_:Exception){ state="无法保存" }
        }
    }
    copy?.let { CopySheet(it,LocalDate.now(),{copy=null}) { taskId->copy=null;locate(taskId) } }
}
