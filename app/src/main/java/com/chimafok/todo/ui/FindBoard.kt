package com.chimafok.todo.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.withTransaction
import com.chimafok.todo.data.*
import com.chimafok.todo.data.Entry
import com.chimafok.todo.domain.TaskStatus
import com.chimafok.todo.reminders.ReminderRuntime
import kotlinx.coroutines.*
import org.json.JSONObject
import java.time.LocalDate

// Each search result resolves to a concrete occurrence, never a series operation.
private fun matches(rows:List<Entry>,tags:Map<String,List<String>>,query:String,day:LocalDate?,
                    status:Int,tag:String?,today:LocalDate):List<Entry> {
    val byId=rows.associateBy { it.task.id }
    val groups=rows.filter { row ->
        val task=row.task
        (query.isBlank() || task.title.contains(query,true) || task.notes.contains(query,true) ||
            tags[task.id].orEmpty().any { it.contains(query.removePrefix("#"),true) }) &&
            (tag==null || tag in tags[task.id].orEmpty()) && (day==null || task.dueDate==day ||
                task.taskKind=="LONG" && row.onDay(day,today)) && when(status) {
                    1->task.status!=TaskStatus.COMPLETED
                    2->task.status==TaskStatus.COMPLETED
                    3->row.isOverdueOnce(today)
                    else->true
                }
    }.groupBy { row ->
        val root=generateSequence(row) { byId[it.task.parentId] }.last()
        if(root.seriesId==null) row.task.id else root.seriesId+"/"+generateSequence(row) {
            byId[it.task.parentId]
        }.takeWhile { it.task.parentId!=null }.joinToString("/") { it.task.title }
    }
    return groups.values.map { group ->
        group.minWith(compareBy<Entry> { it.task.status==TaskStatus.COMPLETED }
            .thenBy { kotlin.math.abs((it.task.dueDate ?: today).toEpochDay()-today.toEpochDay()) })
    }
}

@Composable
internal fun FindBoard(entries:List<Entry>,labels:Map<String,List<String>>,today:LocalDate,
                       initial:String?,close:()->Unit,locate:(String)->Unit,source:(String)->Unit) {
    val db=ReminderRuntime.database
    val snapshot=remember { entries }
    val all=remember(snapshot) {snapshot.associateBy { it.task.id }}
    val parentIds=remember(snapshot) { snapshot.mapNotNull { it.task.parentId }.toSet() }
    val notes by remember { db.memos().all() }.collectAsStateWithLifecycle(emptyList())
    val flags=extras("memo")
    val colors=extras("tagColor")
    val keys by remember { db.dao().tags() }.collectAsStateWithLifecycle(emptyList())
    var query by remember { mutableStateOf("") }
    var date by remember { mutableStateOf<LocalDate?>(null) }
    var picker by remember { mutableStateOf(false) }
    var status by remember { mutableIntStateOf(0) }
    var tag by remember { mutableStateOf<String?>(null) }
    var selecting by remember { mutableStateOf(initial!=null) }
    var ids by remember { mutableStateOf(setOfNotNull(initial)) }
    var action by remember { mutableStateOf("") }
    var names by remember { mutableStateOf(emptyList<String>()) }
    var target by remember { mutableStateOf(today.plusDays(1)) }
    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val results=remember(snapshot,labels,query,date,status,tag) { matches(snapshot,labels,query.trim(),date,status,tag,today) }
    val found by produceState(emptyList<Memo>(),notes,flags,query) {
        value=emptyList()
        if(query.isNotBlank()) {
            delay(120)
            val q=query.trim()
            value=withContext(Dispatchers.Default) {
                val meta=flags.associate { it.id to runCatching { JSONObject(it.value) }.getOrNull() }
                notes.filter { m->meta[m.id]?.optBoolean("trashed")!=true &&
                    (m.label.contains(q,true) || m.body.contains(q,true) || meta[m.id]?.optJSONArray("tags")?.toString()?.contains(q,true)==true) }
            }
        }
    }
    fun toggle(id:String) { ids=if(id in ids) ids-id else ids+id }
    fun submit() {
        if(saving) return
        saving=true
        val chosen=ids
        scope.launch {
            try {
                db.withTransaction {
                    verifyRows(db,snapshot,chosen)
                    when(action) {
                        "完成" -> for(id in chosen) {
                            val t=all.getValue(id).task
                            require(t.taskKind!="WEIGHT" && id !in parentIds && t.status!=TaskStatus.COMPLETED)
                            TaskRepository(db).setStatus(id,t.revision,TaskStatus.COMPLETED)
                        }
                        "添加标签"->applyTags(db,chosen.toList(),names)
                        "改期"->moveBatch(db,snapshot,chosen.associateWith { target to all.getValue(it).task.dueTime })
                    }
                }
                close()
            } catch(e:CancellationException){throw e}
            catch(_:Exception){error="未保存，请重新核对任务和日期";action=""}
            finally {saving=false}
        }
    }
    PlanPanel(if(selecting)"已选 ${ids.size} 项" else "搜索",close) {
        OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),shape=Soft,
            placeholder={Text("任务、备注、标签、备忘录")},singleLine=true)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Pill(if(selecting)"退出多选" else "多选",selecting) {selecting=!selecting;ids=emptySet()}
            Pill(date?.let(::shortDay) ?: "日期",date!=null) { if(date==null) picker=true else date=null }
            listOf("全部","未完成","已完成","逾期").forEachIndexed { i,text-> Pill(text,status==i) {status=i} }
        }
        if(keys.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(9.dp)) {
            for(key in keys) {
                val color=colors.firstOrNull { it.id==key.id }?.value?.toIntOrNull() ?: Appearance.accent
                Text((if(tag==key.name)"✓ " else "# ")+key.name,Modifier.clip(Soft).tap {
                    tag=if(tag==key.name)null else key.name
                }.padding(10.dp),color=accentAt(color.coerceIn(0,5)))
            }
        }
        val showNotes=!selecting && tag==null && date==null && status==0
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if(showNotes && found.isNotEmpty()) {
                item { Text("备忘录",color=Muted,fontWeight=FontWeight.Bold) }
                items(found,key={ "memo/"+it.id }) { note ->
                    Text(note.label,Modifier.fillMaxWidth().background(Subtle,Soft).clip(Soft)
                        .tap {source(note.id)}.padding(16.dp),maxLines=2,overflow=TextOverflow.Ellipsis)
                }
            }
            item { Text(if(results.isEmpty()) "未找到任务" else "任务 · ${results.size}",color=Muted) }
            items(results,key={it.task.id}) { e ->
                val task=e.task
                Row(Modifier.fillMaxWidth().clip(Soft).background(if(task.id in ids)Lime.copy(.1f) else Subtle)
                    .combinedClickable(onLongClick={ selecting=true;toggle(task.id) },
                        onClick={ if(selecting)toggle(task.id) else locate(task.id) }).padding(14.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(task.title,fontSize=17.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                        Text(listOfNotNull(all[task.parentId]?.task?.title,task.dueDate?.let(::shortDay) ?: "长期",
                            if(e.repeating)"重复" else null, if(task.status==TaskStatus.COMPLETED)"已完成" else null
                        ).joinToString(" · "),color=Muted,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    if(selecting) Checkbox(task.id in ids,null,colors=CheckboxDefaults.colors(checkedColor=Lime,checkmarkColor=Ink))
                }
            }
        }
        if(error.isNotEmpty()) Text(error,color=Lime)
        if(selecting && ids.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Pill("改期") {
                if(ids.any { all[it]?.task?.let { t->t.taskKind=="WEIGHT" || t.status==TaskStatus.COMPLETED } != false })
                    error="请选择未完成的普通或长期任务" else action="日期"
            }
            Pill("标签") {action="标签"}
            Pill("完成",true) {
                if(ids.any { it in parentIds || all[it]?.task?.let { t->t.taskKind=="WEIGHT" || t.status==TaskStatus.COMPLETED } !=false })
                    error="仅可勾选未完成的普通任务或子任务" else action="完成"
            }
        }
        if(picker) TodoDatePicker(today,{picker=false}) {date=it;picker=false}
        when(action) {
            "日期"->TodoDatePicker(target,{action=""}) {target=it;action="改期"}
            "标签"->LabelPicker(emptyList(),{action=""}) {names=it;action=if(it.isNotEmpty()) "添加标签" else ""}
            "" -> Unit
            else -> PlanPanel(action,{if(!saving)action=""}) {
                if(action=="改期") Text(target.format(dateFmt),color=Lime)
                if(action=="添加标签") Text(names.joinToString(" · "),color=Lime)
                val affected=if(action=="改期") {
                    val moved=mutableSetOf<String>()
                    affectedRows(snapshot,ids).filter { row->
                        val t=row.task
                        val include=t.id in ids || t.parentId in moved && t.dueDate==all[t.parentId]?.task?.dueDate && t.status!=TaskStatus.COMPLETED
                        if(include) moved.add(t.id)
                        include
                    }
                } else ids.mapNotNull { all[it] }
                LazyColumn(Modifier.weight(1f,false)) {
                    items(affected) { row->
                        Text(row.task.title+"  ·  "+(row.task.dueDate?.let(::shortDay) ?: "长期"),Modifier.padding(vertical=8.dp))
                    }
                }
                Pill(if(saving)"保存中…" else "确认 ${affected.size} 项",true,Modifier.fillMaxWidth()) {submit()}
            }
        }
    }
}
