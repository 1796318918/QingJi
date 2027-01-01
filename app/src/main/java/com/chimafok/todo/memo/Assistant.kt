package com.chimafok.todo.memo

import androidx.room.withTransaction
import com.chimafok.todo.data.*
import com.chimafok.todo.data.Entry
import com.chimafok.todo.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.*
import java.util.Locale

internal enum class Action(val label:String) {
    LIST("未完成"), TREND("体重变化"), MOVE("调整时间"), COMPLETE("标记完成"), SPLIT("拆成子任务"), RENAME("修改标题"),
    PICK("今日重点"), TAG("添加标签"), PLAN("安排时间")
}

internal data class Command(
    val action:Action, val title:String?=null,
    val from:LocalDate?=null,val to:LocalDate?=null,
    val after:LocalTime?=null,val before:LocalTime?=null,
    val date:LocalDate?=null,val time:LocalTime?=null,
    val latest:Boolean=false,val all:Boolean=false,
    val steps:List<String> = emptyList(),val newTitle:String?=null,val labels:List<String> = emptyList(),val minutes:Int?=null
) {
    val query get()=action==Action.LIST || action==Action.TREND || action==Action.PLAN
    init {
        require(from==null || to==null || from<=to)
        require(after==null || before==null || after<before)
        require(title==null || title.isNotBlank())
        require(newTitle==null || newTitle.isNotBlank())
        require(query || action==Action.PICK || latest || title!=null || from!=null || to!=null)
        require(action!=Action.MOVE || date!=null || time!=null)
        require(action!=Action.RENAME || newTitle!=null)
        require(action!=Action.TAG || labels.isNotEmpty())
        require(minutes==null || minutes in 1..1440)
        require(action!=Action.SPLIT || steps.size in 1..30)
    }
    companion object {
        fun parse(row:Map<*,*>):Command {
            fun label(value:Any?)=(value as String).trim().also { require(it.length in 1..200) }
            fun date(name:String)=row[name]?.let { LocalDate.parse(it as String).also { d -> require(d.year in 1..9999) } }
            fun time(name:String)=row[name]?.let { LocalTime.parse((it as String).also { s -> require(s.length==5) }) }
            return Command(Action.valueOf((row["type"] as String).uppercase(Locale.ROOT)),
                row["title"]?.let(::label),date("from"),date("to"),time("after"),time("before"),
                date("date"),time("time"),row["latest"]==true,row["all"]==true,
                (row["steps"] as? List<*>)?.map(::label)?.distinct().orEmpty(),row["newTitle"]?.let(::label),parseLabels(row),parseMinutes(row))
        }
    }
}

// Match complete requests only. Unrecognized text still goes through normal extraction.
internal fun localCommand(input:String,today:LocalDate=LocalDate.now()):Command? {
    if(input.length>100) return null
    val s=input.replace(Regex("\\s"),"").trimEnd('？','?','。','！','!')
    Regex("(?:帮我)?(?:把|将|查找|搜索|查一下|找出|看看|找一下)?(?:所有|全部)?(?:关于)?(.{1,30}?)(?:的)?(?:任务|待办)(?:都)?(?:找出来|列出来|查出来|有哪些)").matchEntire(s)?.let {
        return Command(Action.LIST,title=it.groupValues[1])
    }
    Regex("(?:搜索|查找|找一下)(?:所有|全部)?(?:关于)?(.{1,30}?)(?:的)?(?:任务|待办)?").matchEntire(s)?.let {
        return Command(Action.LIST,title=it.groupValues[1])
    }
    Regex("(?:我)?(?:今天)?(?:只有|还有|有|只剩|剩下|剩|只剩下)?(半小时|一小时|一个小时|两小时|两个小时|[0-9]{1,3}分钟)[，,]?(?:应该|可以|能)?(?:先做什么|做什么|怎么安排|帮我安排|帮我排程|安排一下)").matchEntire(s)?.let {
        val minutes=when(val text=it.groupValues[1]) {
            "半小时" -> 30
            "一个小时","一小时" -> 60
            "两小时","两个小时" -> 120
            else -> text.removeSuffix("分钟").toInt()
        }
        if(minutes>0) return Command(Action.PLAN,minutes=minutes)
    }
    if(s in listOf("安排今天","今天怎么安排","今天先做什么","帮我排程","安排今日任务")) return Command(Action.PLAN)
    Regex("(?:把|将)(.{1,36}?)(?:这个任务)?(?:设为|设成|列为|加入)(?:今天的?|今日的?)?重点").matchEntire(s)?.let {
        return Command(Action.PICK,title=it.groupValues[1])
    }
    Regex("(?:为|给|把)(.{1,36}?)(?:这个任务)?(?:添加标签|加标签|加上标签|打上标签|打标签)[#：:]?(.{1,32})").matchEntire(s)?.let {
        return Command(Action.TAG,title=it.groupValues[1],labels=listOf(it.groupValues[2]))
    }
    val monday=today.minusDays(today.dayOfWeek.value-1L)
    fun day(name:String)=today.plusDays(when(name) { "后天"->2L; "明天"->1L; else->0L })
    if(s.matches(Regex("(刚才|刚刚|最新)(那个|那件|的)?(任务|待办|事)(已经|已)?(做完|完成)了?")))
        return Command(Action.COMPLETE,latest=true)
    Regex("(?:看看|查一下|帮我看看)?(今天|明天|后天|这周|本周|下周)(?:的)?(?:还?有(?:什么|哪些|啥)(?:任务|待办|事)?(?:没做|未完成|没完成)?|未完成(?:的)?(?:任务|待办)|待办|任务清单)").matchEntire(s)?.let {
        val name=it.groupValues[1]
        val start=if(name.endsWith("周")) monday.plusWeeks(if(name=="下周") 1 else 0) else day(name)
        return Command(Action.LIST,from=start,to=if(name.endsWith("周")) start.plusDays(6) else start)
    }
    Regex("(?:看看|查一下)?(?:最近|近|过去)?(一个月|一周|七天|7天|30天|本月|这周)?(?:我的)?体重(?:趋势|变化|走势)(?:怎么样|如何)?").matchEntire(s)?.let {
        val start=when(it.groupValues[1]) {
            "本月"->today.withDayOfMonth(1)
            "这周"->monday
            "一周","七天","7天"->today.minusDays(6)
            "30天"->today.minusDays(29)
            else->today.minusMonths(1).plusDays(1)
        }
        return Command(Action.TREND,from=start,to=today)
    }
    Regex("(?:帮我)?(?:把|将)?(今天|明天|后天)(上午|下午|晚上)?的?(?:任务|待办|安排)(?:全部|都|全)?(?:挪|移|推迟|改|延|调整)到(今天|明天|后天)").matchEntire(s)?.let {
        val date=day(it.groupValues[1])
        val (lo,hi)=when(it.groupValues[2]) {
            "上午"->0 to 12; "下午"->12 to 18; "晚上"->18 to 24; else->0 to 24
        }
        return Command(Action.MOVE,from=date,to=date,after=if(lo==0) null else LocalTime.of(lo,0),
            before=if(hi==24) null else LocalTime.of(hi,0),date=day(it.groupValues[3]),all=true)
    }
    Regex("(?:帮我)?把[「“]?([^「」“”，。]+?)[」”]?(?:这个任务)?改名(?:为|成)[「“]?([^「」“”，。]+)[」”]?").matchEntire(input.trim())?.let {
        val name=it.groupValues[1].trim()
        val next=it.groupValues[2].trim()
        if(name.isNotBlank() && next.isNotBlank()) return Command(Action.RENAME,title=name,newTitle=next)
    }
    Regex("(?:我)?把[「“]?([^「」“”，。]+?)[」”]?(?:这个任务)?(?:标记为已完成|做完了|完成了)").matchEntire(s)?.let {
        return Command(Action.COMPLETE,title=it.groupValues[1])
    }
    return null
}

internal data class MatchRow(
    val task:TaskEntity,val labels:List<String>,val estimate:Int?,
    val date:LocalDate?=task.dueDate,val time:LocalTime?=task.dueTime,
    val steps:List<String> = emptyList(),val newTitle:String?=null,val complete:Boolean=false,
    val add:List<String> = emptyList(),val minutes:Int?=null,val pick:Boolean=false,
    val children:List<TaskEntity> = emptyList()
) {
    val moving get()=date!=task.dueDate || time!=task.dueTime
    val changed get()=moving || steps.isNotEmpty() || newTitle!=null || complete || add.isNotEmpty() || minutes!=null || pick
    val detail:String get() {
        fun stamp(d:LocalDate?,h:LocalTime?)=(d?.toString() ?: "不限日期")+(h?.let { "  $it" } ?: "")
        val shift=children.count { it.dueDate==task.dueDate && it.status!=TaskStatus.COMPLETED && date!=task.dueDate }
        return buildList {
            add(listOfNotNull(stamp(task.dueDate,task.dueTime),estimate?.let { "$it 分钟" },
                labels.takeIf { it.isNotEmpty() }?.joinToString(" ") { "#$it" }).joinToString("  ·  "))
            if(moving) add("→  "+stamp(date,time)+(if(shift>0) "  ·  同步 $shift 个子任务" else ""))
            if(newTitle!=null) add("→  $newTitle")
            steps.forEach { add("＋  $it") }
            if(this@MatchRow.add.isNotEmpty()) add("＋ "+this@MatchRow.add.joinToString(" ") { "#$it" })
            if(minutes!=null) add("预计 $minutes 分钟")
            if(pick) add("今日重点")
            if(complete) add("标记完成")
        }.joinToString("\n")
    }
    fun adjust(edit:Amendment):MatchRow {
        if(!edit.altersData) return this
        if(task.taskKind=="WEIGHT") throw AnalysisFailure("请在体重页编辑称重任务")
        val (to,clock)=edit.schedule(date,time)
        if(to==null && clock!=null || to!=null && task.startDate!=null && to<task.startDate)
            throw AnalysisFailure("请检查日期和时间")
        if(edit.complete && (children.isNotEmpty() || steps.isNotEmpty())) throw AnalysisFailure("请先完成子任务")
        if((pick || edit.pick) && (complete || edit.complete)) throw AnalysisFailure("已完成任务不能设为重点")
        return copy(date=to,time=clock,newTitle=edit.rename ?: newTitle,complete=complete || edit.complete,
            add=(add+edit.labels).distinct(),minutes=edit.minutes ?: minutes,pick=pick || edit.pick)
    }
}

internal data class Operation(val command:Command,val summary:String,val rows:List<MatchRow> = emptyList(),
                             val snapshot:List<Entry> = emptyList(),
                             val selected:Set<String> = if(command.query || command.all || rows.size==1)
                                 rows.map { it.task.id }.toSet() else emptySet()) {
    val changes get()=rows.filter { it.changed && it.task.id in selected }
    fun adjust(edit:Amendment):Operation {
        val target=edit.targets(rows.size,rows.indices.filter { rows[it].task.id in selected }.map { it+1 }.toSet())
        val ids=selected.toMutableSet()
        if(edit.keepOnly) ids.clear()
        val updated=rows.mapIndexed { i,row ->
            if(i+1 !in target) row else {
                if(edit.include==false) ids.remove(row.task.id) else ids.add(row.task.id)
                row.adjust(edit)
            }
        }
        return copy(rows=updated,selected=ids)
    }
}

internal class Assistant(private val db:TodoDatabase) {
    private suspend fun trend(c:Command):Operation {
        val end=c.to ?: LocalDate.now()
        val start=c.from ?: end.minusMonths(1).plusDays(1)
        val weights=db.journal().weights().first().filter { it.day in start..end }
        fun kg(n:Int)=String.format(Locale.ROOT,"%.2f",n/100.0)
        val detail=when(weights.size) {
            0->"这段时间没有记录"
            1->"仅有一次记录  ·  "+kg(weights.first().tenths)+" kg"
            else->{
                val first=weights.first()
                val last=weights.last()
                val diff=last.tenths-first.tenths
                val delta=when {
                    diff>0 -> "增加 ${kg(diff)} kg"
                    diff<0 -> "下降 ${kg(-diff)} kg"
                    else -> "持平"
                }
                val avg=String.format(Locale.ROOT,"%.2f",weights.map { it.tenths }.average()/100.0)
                "${first.day}   ${kg(first.tenths)} kg\n${last.day}   ${kg(last.tenths)} kg\n\n$delta  ·  均重 $avg kg  ·  ${weights.size} 次"
            }
        }
        return Operation(c,detail)
    }

    suspend fun preview(c:Command):Operation=withContext(Dispatchers.Default) {
        if(c.action==Action.TREND) return@withContext trend(c)
        val today=LocalDate.now()
        // As in the calendar, materialize upcoming occurrences before filtering by date.
        // Bound the expansion even when the requested range comes from the model.
        if(!c.latest && c.to!=null && c.to>today && c.to<=today.plusDays(31))
            RecurringRepository(db).showDay(c.to)
        val snapshot=db.journal().snapshot()
        val available=eligiblePicks(snapshot,today).map { it.task.id }.toSet()
        val labels=taskLabels(db)
        val durations=db.extras().list("estimate").estimates()
        val series=snapshot.associate { it.task.id to it.seriesId }
        val entries=snapshot.map { it.task }
        val children=entries.groupBy { it.parentId }
        val latest=if(c.latest) entries.filter { it.parentId==null }.maxByOrNull { it.createdAt }?.id else null
        val rows=entries.mapNotNull { t ->
            if(t.status==TaskStatus.COMPLETED || (c.latest && t.id!=latest)) return@mapNotNull null
            if(c.action==Action.PICK || c.action==Action.PLAN) {
                if(t.id !in available) return@mapNotNull null
            } else if(t.parentId!=null && c.title==null) return@mapNotNull null
            if(!c.query && t.taskKind=="WEIGHT") return@mapNotNull null
            val tags=labels[t.id].orEmpty()
            val minutes=durations[t.id] ?: series[t.id]?.let { durations[it] }
            if(c.title!=null && !t.title.contains(c.title,true) &&
                (!c.query || !t.notes.contains(c.title,true) && tags.none { "#$it".contains(c.title,true) })) return@mapNotNull null
            val date=t.dueDate
            val time=t.dueTime
            if((c.query || c.action==Action.PICK) && t.taskKind=="LONG") {
                if(c.to!=null && t.startDate!=null && t.startDate>c.to) return@mapNotNull null
                if(c.from!=null && date!=null && date<c.from && today !in c.from..(c.to ?: LocalDate.MAX)) return@mapNotNull null
            } else {
                if(c.from!=null && (date==null || date<c.from)) return@mapNotNull null
                if(c.to!=null && (date==null || date>c.to)) return@mapNotNull null
            }
            if(c.after!=null && (time==null || time<c.after)) return@mapNotNull null
            if(c.before!=null && (time==null || time>=c.before)) return@mapNotNull null
            val branches=children[t.id].orEmpty()
            val steps=c.steps.filter { name -> branches.none { it.title.equals(name,true) } }
            val row=MatchRow(t,tags,minutes ?: 25.takeIf { c.action==Action.PLAN },children=branches)
            when(c.action) {
                Action.MOVE->{
                    val next=c.date ?: date ?: return@mapNotNull null
                    if(t.startDate!=null && t.startDate>next) return@mapNotNull null
                    if(date==next && (c.time==null || c.time==time)) return@mapNotNull null
                    row.copy(date=next,time=c.time ?: time)
                }
                Action.SPLIT->if(steps.isEmpty()) return@mapNotNull null else row.copy(steps=steps)
                Action.RENAME->row.copy(newTitle=c.newTitle)
                Action.COMPLETE->if(branches.isNotEmpty()) return@mapNotNull null else row.copy(complete=true)
                Action.PICK->row.copy(pick=true)
                Action.TAG->row.copy(add=c.labels)
                else->row
            }
        }
        if(c.action==Action.PLAN) {
            val existing=db.extras().list("picks").pickIds(today)
            val sorted=rows.sortedWith(compareBy<MatchRow> { it.task.id !in existing }
                .thenBy { it.date ?: LocalDate.MAX }.thenBy { it.time ?: LocalTime.MAX }.thenBy { it.estimate })
            var left=c.minutes ?: 1440
            val fitting=sorted.filter { row ->
                val length=row.estimate ?: 25
                if(length>left) false else { left-=length; true }
            }
            val summary=when {
                fitting.isEmpty()->"没有符合条件的待办"
                else->"共 ${fitting.size} 项  ·  预计 ${(c.minutes ?: 1440)-left} 分钟"
            }
            return@withContext Operation(c,summary,fitting,snapshot)
        }
        val summary=when {
            rows.isEmpty() && c.action==Action.COMPLETE -> "没有可直接完成的任务，请先完成子任务或记录体重"
            rows.isEmpty() -> "未找到符合条件的待办"
            c.query -> "${rows.size} 项待办"
            c.latest -> "最近创建的任务"
            else -> "核对后确认  ·  ${rows.size} 项"
        }
        Operation(c,summary,rows,snapshot)
    }

    suspend fun commit(op:Operation,ids:Set<String>)=db.withTransaction {
        val selected=op.rows.filter { it.task.id in ids && it.changed }
        require(selected.isNotEmpty() && selected.size==ids.size)
        try { verifyRows(db,op.snapshot,ids) }
        catch(_:IllegalArgumentException) { throw AnalysisFailure("任务已变化，请重新核对") }
        val moves=selected.filter { it.moving }.associate { it.task.id to (requireNotNull(it.date) to it.time) }
        if(moves.isNotEmpty()) {
            val byId=op.snapshot.associateBy { it.task.id }
            if(moves.keys.any { id -> generateSequence(byId[id]?.task?.parentId) { byId[it]?.task?.parentId }
                    .any { it in moves } }) throw AnalysisFailure("请分开调整父任务与子任务")
            moveBatch(db,op.snapshot,moves)
        }
        val repo=TaskRepository(db)
        for(row in selected) {
            val id=row.task.id
            val t=requireNotNull(db.dao().task(id))
            if(row.newTitle!=null) {
                repo.save(TaskDraft(id=t.id,title=row.newTitle,notes=t.notes,categoryId=t.categoryId,
                    dueDate=t.dueDate,dueTime=t.dueTime,zoneId=t.zoneId ?: ZoneId.systemDefault().id,
                    status=t.status,expectedRevision=t.revision,tagIds=db.dao().taskTagIds(t.id).toSet(),
                    startDate=t.startDate,startTime=t.startTime,startZoneId=t.startZoneId,
                    imageIds=t.imageIds,taskKind=t.taskKind,parentId=t.parentId))
            }
            if(row.steps.isNotEmpty()) {
                for(step in row.steps) repo.addChild(t,step,"",t.dueDate ?: LocalDate.now(),null,null)
                repo.syncParent(t.id)
            }
            if(row.add.isNotEmpty()) applyTags(db,listOf(id),row.add)
            if(row.minutes!=null) db.extras().put(Extra("estimate",id,row.minutes.toString()))
            if(row.complete) repo.setStatus(id,requireNotNull(db.dao().task(id)).revision,TaskStatus.COMPLETED)
        }
        val picks=selected.filter { it.pick }.map { it.task.id }
        if(picks.isNotEmpty()) savePicks(db,LocalDate.now(),picks)
    }
}
