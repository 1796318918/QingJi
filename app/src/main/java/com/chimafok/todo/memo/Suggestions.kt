package com.chimafok.todo.memo

import androidx.room.withTransaction
import com.chimafok.todo.data.*
import com.chimafok.todo.data.Entry
import com.chimafok.todo.domain.*
import java.text.Normalizer
import java.time.*
import java.util.UUID

internal data class Suggestion(
    val id:String=UUID.randomUUID().toString(), val title:String, val notes:String="",
    val longTerm:Boolean=false, val start:LocalDate?=null, val due:LocalDate?=null, val time:LocalTime?=null,
    val frequency:RecurrenceFrequency?=null, val mask:Int=0, val until:LocalDate?=null,
    val children:List<Suggestion> = emptyList(), val selected:Boolean=true, val remind:Boolean=true,
    val similar:String?=null, val appendTo:String?=null, val revision:Long?=null, val amount:Int?=null, val prior:Weight?=null,
    val labels:List<String> = emptyList(),val minutes:Int?=null,val pick:Boolean=false
) {
    val weekdays get() = DayOfWeek.entries.filter { mask and (1 shl it.ordinal)!=0 }.toSet()
    val monthMask get() = mask.takeIf { frequency==RecurrenceFrequency.MONTHLY }
    val count:Int get() = if (!selected) 0 else (if (appendTo==null) 1 else 0)+children.count { it.selected }
    fun valid(child:Boolean):Boolean {
        if(minutes!=null && minutes !in 1..1440 || labels.any { it.isBlank() || it.length>50 }) return false
        if (amount!=null) return !child && due!=null && due<=LocalDate.now() && amount in 1..99999 && children.isEmpty()
        if (title.isBlank() || title.length>200 || notes.length>20000) return false
        if (child) return !longTerm && frequency==null && start==null && children.isEmpty()
        if (due==null && (!longTerm || start!=null || time!=null)) return false
        if (start!=null && (!longTerm || start>requireNotNull(due))) return false
        if (frequency==null) return until==null
        if (longTerm || due==null) return false
        return runCatching {
            RecurrenceRule(requireNotNull(due),requireNotNull(frequency),ZoneId.systemDefault().id,weekdays=if (frequency==RecurrenceFrequency.WEEKDAYS)
                weekdays else emptySet(),endDate=until,monthMask=monthMask).dateAt(1)!=null
        }.getOrDefault(false)
    }
}

private val separators=Regex("[\\p{P}\\p{Z}\\s]+")
private fun norm(s:String)=Normalizer.normalize(s,Normalizer.Form.NFKC).lowercase().replace(separators,"").ifEmpty { s.trim() }
private fun similar(a:String,b:String):Boolean {
    if (a==b) return true
    if (minOf(a.length,b.length)<2) return false
    if (a.contains(b) || b.contains(a)) return true
    val x=a.windowed(2).toSet()
    val y=b.windowed(2).toSet()
    return 2*x.intersect(y).size >= .7*(x.size+y.size)
}

private data class Pattern(val name:String,val due:LocalDate?,val time:LocalTime?,val longTerm:Boolean,
    val start:LocalDate?,val frequency:RecurrenceFrequency?,val mask:Int,val until:LocalDate?)
private fun Suggestion.pattern()=Pattern(norm(title),due,time,longTerm,start,frequency,mask,until)
private fun Entry.pattern(rule:SeriesRuleEntity?):Pattern {
    val f=if(rule?.frequency==RecurrenceFrequency.WEEKLY) RecurrenceFrequency.WEEKDAYS else rule?.frequency
    val bits=when (f) {
        RecurrenceFrequency.WEEKDAYS -> if (rule!!.weekdayMask==0) 1 shl rule.anchor.dayOfWeek.ordinal else rule.weekdayMask
        RecurrenceFrequency.MONTHLY -> rule!!.monthMask ?: (1 shl (rule.anchor.dayOfMonth-1))
        else -> 0
    }
    return Pattern(norm(task.title),rule?.anchor ?: task.dueDate,task.dueTime,task.taskKind=="LONG",task.startDate,f,bits,rule?.endDate)
}

internal data class Review(val rows:List<Suggestion>,val skipped:Int) {
    val count get() = rows.sumOf { it.count }
}

internal class MemoImport(private val db:TodoDatabase) {
    suspend fun review(input:List<Suggestion>):Review = db.withTransaction {
        val existing=db.journal().snapshot().filter { it.task.taskKind!="WEIGHT" }.groupBy { it.task.parentId }
        val rules=db.dao().allRules().associateBy { it.seriesId }
        val roots=existing[null].orEmpty().map { it to it.pattern(rules[it.seriesId]) }
        val result=mutableListOf<Suggestion>()
        var skipped=0
        for ((day,items) in input.filter { it.amount!=null }.groupBy { requireNotNull(it.due) }) {
            val old=db.journal().weight(day)
            val item=items.last()
            skipped+=items.size-1
            if (old?.tenths==item.amount) { skipped++; continue }
            result+=item.copy(prior=old,selected=item.selected && (old==null || old==item.prior))
        }
        for ((pattern,group) in input.filter { it.amount==null }.groupBy { it.pattern() }) {
            val item=group.first()
            skipped+=group.size-1
            val exact=roots.filter { (_,p) -> p==pattern }.map { it.first }
            val target=exact.singleOrNull()?.takeIf { it.task.status!=TaskStatus.COMPLETED && it.seriesId==null }
            val kids=group.flatMap { it.children }
            val parent=target?.task
            if (exact.isNotEmpty() && (kids.isEmpty() || parent==null)) {
                skipped++
                continue
            }
            val old=parent?.let { existing[it.id] }.orEmpty()
            val names=mutableSetOf<Triple<String,LocalDate?,LocalTime?>>()
            val fresh=kids.mapNotNull { child ->
                val date=child.due ?: item.due
                val name=norm(child.title)
                val duplicate=old.any { norm(it.task.title)==name && it.task.dueTime==child.time &&
                    (it.task.dueDate==date || date==null) }
                if (duplicate || !names.add(Triple(name,date,child.time))) { skipped++; null }
                else {
                    val near=old.firstOrNull { similar(name,norm(it.task.title)) }?.task?.title
                    child.copy(similar=near,selected=child.selected && (near==null || near==child.similar))
                }
            }
            if (parent!=null && fresh.isEmpty()) { skipped++; continue }
            val near=if (parent!=null) null else roots.firstOrNull { (e,p) ->
                e.task.status!=TaskStatus.COMPLETED && (p.due==pattern.due || p.due==null || pattern.due==null) &&
                    similar(pattern.name,p.name)
            }?.first?.task?.title
            result+=item.copy(children=fresh,appendTo=parent?.id,revision=parent?.revision,similar=near,
                selected=item.selected && (near==null || near==item.similar))
        }
        Review(result,skipped)
    }

    // Match again under the same transaction as the writes. Never silently redirect an
    // approved new item into an existing task, even if another activity edited the list.
    suspend fun commit(rows:List<Suggestion>,session:String?,source:String?=null):List<String> = db.withTransaction {
        val chosen=rows.filter { it.count>0 }.map { it.copy(children=it.children.filter { c -> c.selected }) }
        require(chosen.isNotEmpty())
        require(chosen.all { it.valid(false) && it.children.all { c -> c.valid(true) } })
        val checked=review(chosen)
        if (checked.rows!=chosen) throw AnalysisFailure("待办或选择有变化，请重新核对")
        val repo=TaskRepository(db)
        val journal=Journal(db)
        if(source!=null && (db.memos().get(source)==null || Notes(db).getFlags(source).trashed))
            throw AnalysisFailure("来源备忘录已变化")
        suspend fun link(id:String) {
            if(source!=null) db.extras().put(Extra("source",id,source))
        }
        val picks=mutableListOf<String>()
        val result=chosen.map { item ->
            val base=item.due ?: LocalDate.now()
            if (item.amount!=null) {
                journal.record(base,item.amount)
                ""
            } else if (item.appendTo!=null) {
                val parent=requireNotNull(db.dao().task(item.appendTo))
                item.children.forEach { child ->
                    link(repo.addChild(parent,child.title,child.notes,child.due ?: base,child.time,session.takeIf { child.remind }))
                }
                repo.syncParent(parent.id)
                parent.id
            } else {
                val id=journal.schedule(null,item.title,item.notes,false,base,item.time,item.frequency,1,item.weekdays,
                    session,Plan(item.longTerm,item.start,item.due==null,item.until,item.monthMask,
                        item.children.map { BranchDraft(it.title,it.time,it.due,it.notes,it.remind) },item.remind,item.labels,item.minutes))
                link(id)
                if(source!=null) db.journal().children(id).forEach { link(it.id) }
                if(item.pick) picks+=id
                id
            }
        }
        if(picks.isNotEmpty()) {
            require(picks.size<=3)
            savePicks(db,LocalDate.now(),picks)
        }
        result
    }
}
