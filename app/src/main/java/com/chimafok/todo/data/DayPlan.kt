package com.chimafok.todo.data

import androidx.room.withTransaction
import com.chimafok.todo.domain.*
import kotlinx.coroutines.flow.combine
import java.time.*
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

fun eligiblePicks(entries:List<Entry>,day:LocalDate):List<Entry> {
    val today=LocalDate.now()
    val byParent=entries.groupBy { it.task.parentId }
    return buildList {
        fun visit(row:Entry) {
            val t=row.task
            if(t.taskKind=="WEIGHT" || t.status==TaskStatus.COMPLETED || t.deletedAt!=null) return
            val children=byParent[t.id]
            if(children.isNullOrEmpty()) add(row)
            else children.filter { child ->
                val date=child.task.dueDate
                date==null || date<=day || date==t.dueDate
            }.forEach(::visit)
        }
        byParent[null].orEmpty().filter { it.onDay(day,today) }.forEach(::visit)
    }
}

fun List<Extra>.pickIds(day:LocalDate):List<String> {
    val row=firstOrNull { it.kind=="picks" && it.id==day.toString() } ?: return emptyList()
    return runCatching { JSONArray(row.value).let { a -> List(a.length().coerceAtMost(3)) { a.getString(it) } } }.getOrDefault(emptyList())
}

suspend fun savePicks(db:TodoDatabase,day:LocalDate,ids:List<String>)=db.withTransaction {
    require(day==LocalDate.now() && ids.size<=3 && ids.size==ids.distinct().size)
    val available=eligiblePicks(db.journal().snapshot(),day).map { it.task.id }.toSet()
    require(available.containsAll(ids)) { "任务已变化，请重新选择" }
    db.extras().clear("picks")
    if(ids.isNotEmpty()) db.extras().put(Extra("picks",day.toString(),JSONArray(ids).toString()))
}

private fun labels(tags:List<TagEntity>,links:List<TaskTagEntity>):Map<String,List<String>> {
    val names=tags.associate { it.id to it.name }
    return links.groupBy { it.taskId }.mapValues { (_,rows)->rows.mapNotNull { names[it.tagId] } }
}
suspend fun taskLabels(db:TodoDatabase)=labels(db.dao().allTags(),db.dao().allTaskTags())
fun watchLabels(db:TodoDatabase)=combine(db.dao().tags(),db.dao().taskTags(),::labels)

suspend fun tagKeys(db:TodoDatabase,names:List<String>):Set<String> {
    val tags=db.dao().allTags().associate { it.nameKey to it.id }.toMutableMap()
    return names.map { it.trim() }.filter { it.isNotEmpty() }.map { name ->
        tags.getOrPut(name.lowercase()) {
            UUID.randomUUID().toString().also { OrganizationRepository(db).saveTag(it,name,null) }
        }
    }.toSet()
}

suspend fun applyTags(db:TodoDatabase,ids:List<String>,names:List<String>)=db.withTransaction {
    val keys=tagKeys(db,names)
    for(id in ids.distinct()) {
        val task=requireNotNull(db.dao().task(id))
        require(task.deletedAt==null && db.dao().occurrence(id)?.excludedByRule!=true)
        val added=keys-db.dao().taskTagIds(id).toSet()
        if(added.isEmpty()) continue
        db.dao().insertTaskTags(added.map { TaskTagEntity(id,it) })
        db.dao().update(task.copy(updatedAt=System.currentTimeMillis(),revision=task.revision+1))
        if(db.dao().occurrence(id)!=null) RecurringRepository(db).snapshot(id,replaceContent=true)
    }
}

fun List<Extra>.estimates()=associate { it.id to (it.value.toIntOrNull()?.coerceIn(1,1440) ?: 25) }
fun List<Extra>.slots(day:LocalDate)=mapNotNull { row ->
    runCatching {
        val slot=JSONObject(row.value)
        if(slot.getString("day")==day.toString()) row.id to LocalTime.parse(slot.getString("time")) else null
    }.getOrNull()
}.toMap()

// Keep the snapshot shown in the preview. Check every affected descendant before writing.
fun affectedRows(snapshot:List<Entry>,ids:Set<String>):List<Entry> {
    val children=snapshot.groupBy { it.task.parentId }
    val out=linkedMapOf<String,Entry>()
    val map=snapshot.associateBy { it.task.id }
    fun add(row:Entry) {
        if(out.put(row.task.id,row)==null) children[row.task.id]?.forEach(::add)
    }
    ids.forEach { add(requireNotNull(map[it]) { "任务已变更" }) }
    return out.values.toList()
}

suspend fun verifyRows(db:TodoDatabase,snapshot:List<Entry>,ids:Set<String>) {
    val before=affectedRows(snapshot,ids).associateBy { it.task.id }
    val after=affectedRows(db.journal().snapshot(),ids).associateBy { it.task.id }
    require(before==after) { "任务已变更，请重新核对" }
}

suspend fun moveBatch(db:TodoDatabase,snapshot:List<Entry>,changes:Map<String,Pair<LocalDate,LocalTime?>>)=db.withTransaction {
    verifyRows(db,snapshot,changes.keys)
    val repo=TaskRepository(db)
    val map=snapshot.associateBy { it.task.id }
    for((id,at) in changes) {
        val t=map.getValue(id).task
        require(t.status!=TaskStatus.COMPLETED && t.taskKind!="WEIGHT")
        require(t.startDate==null || t.startDate<=at.first) { "请先调整开始日期" }
        if(t.dueDate==at.first && t.dueTime==at.second) continue
        repo.save(TaskDraft(id=t.id,title=t.title,notes=t.notes,categoryId=t.categoryId,
            dueDate=at.first,dueTime=at.second,zoneId=t.zoneId ?: ZoneId.systemDefault().id,
            status=t.status,expectedRevision=t.revision,tagIds=db.dao().taskTagIds(t.id).toSet(),
            startDate=t.startDate,startTime=t.startTime,startZoneId=t.startZoneId,
            imageIds=t.imageIds,taskKind=t.taskKind,parentId=t.parentId))
        if(t.dueDate!=at.first) repo.shiftChildren(t.id,t.dueDate,at.first,changes.keys)
        db.extras().delete("slot",id)
    }
}

fun makeTemplate(rows:List<Entry>,id:String,minutes:Map<String,Int>,tags:Map<String,List<String>>):String {
    val tree=affectedRows(rows,setOf(id))
    val date=tree.first().task.dueDate
    val output=JSONArray()
    val index=tree.mapIndexed { i,e->e.task.id to i }.toMap()
    for(row in tree) {
        val t=row.task
        val days=if(t.dueDate!=null && date!=null) ChronoUnit.DAYS.between(date,t.dueDate) else 0L
        output.put(JSONObject().put("title",t.title).put("notes",t.notes)
            .put("parent",index[t.parentId] ?: -1).put("offset",days)
            .put("time",t.dueTime?.toString().orEmpty()).put("minutes",minutes[t.id] ?: 25)
            .put("tags",JSONArray(tags[t.id].orEmpty())))
    }
    return output.toString().also { require(it.length<=200000) { "模板太大" } }
}

suspend fun useTemplate(db:TodoDatabase,value:String,day:LocalDate):String=db.withTransaction {
    val rows=JSONArray(value)
    val ids=mutableListOf<String>()
    val tasks=TaskRepository(db)
    for(i in 0 until rows.length()) {
        val node=rows.getJSONObject(i)
        val id=UUID.randomUUID().toString()
        val tags=node.getJSONArray("tags")
        val parent=node.getInt("parent")
        require(if(i==0) parent==-1 else parent in 0 until i)
        tasks.save(TaskDraft(id=id,title=node.getString("title"),notes=node.getString("notes"),
            parentId=ids.getOrNull(parent),dueDate=day.plusDays(node.getLong("offset")),
            dueTime=node.getString("time").takeIf { it.isNotBlank() }?.let(LocalTime::parse),
            zoneId=ZoneId.systemDefault().id,tagIds=tagKeys(db,List(tags.length()) { tags.getString(it) })))
        db.extras().put(Extra("estimate",id,node.getInt("minutes").coerceIn(1,1440).toString()))
        ids+=id
    }
    ids.first()
}

// Half-open minute intervals. Missing space leaves a task unassigned.
internal fun arrange(start:Int,end:Int,fixed:List<IntRange>,requests:List<Pair<String,Int>>):Map<String,Int> {
    val busy=fixed.sortedBy { it.first }.toMutableList()
    val result=linkedMapOf<String,Int>()
    for((id,duration) in requests) {
        var minute=((start+4)/5)*5
        for(span in busy) {
            if(minute+duration<=span.first) break
            if(minute<=span.last) minute=((span.last+5)/5)*5
        }
        if(minute+duration>end) continue
        result[id]=minute
        busy.add(minute until minute+duration)
        busy.sortBy { it.first }
    }
    return result
}
