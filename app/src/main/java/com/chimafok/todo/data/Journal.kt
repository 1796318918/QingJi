package com.chimafok.todo.data

import androidx.room.*
import com.chimafok.todo.domain.*
import java.time.*
import java.util.UUID
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "weights")
// The legacy SQL column name is retained. Since schema 14 values are hundredths of kg.
data class Weight(@PrimaryKey val day: LocalDate, val tenths: Int, val updatedAt: Long)

data class Entry(@Embedded val task: TaskEntity, val seriesId: String?, val repeating: Boolean)

private const val ENTRY_SQL = """SELECT t.*, o.seriesId, COALESCE(s.lifecycle IN ('ACTIVE','ENDED'),0) AS repeating
        FROM tasks t LEFT JOIN occurrences o ON t.id=o.taskId
        LEFT JOIN recurring_series s ON o.seriesId=s.id
        WHERE t.deletedAt IS NULL AND COALESCE(o.excludedByRule,0)=0
        ORDER BY CASE WHEN t.parentId IS NULL THEN t.dueDate END, CASE WHEN t.parentId IS NULL THEN t.dueTime IS NULL END, CASE WHEN t.parentId IS NULL THEN t.dueTime END, t.createdAt, t.rowid"""

@Dao
interface JournalDao {
    @Query("SELECT * FROM tasks WHERE parentId=:id AND deletedAt IS NULL ORDER BY createdAt, rowid")
    suspend fun children(id:String): List<TaskEntity>

    @Query("SELECT taskId FROM occurrences WHERE seriesId=:id AND excludedByRule=0 ORDER BY sequence DESC LIMIT 1")
    suspend fun lastSlot(id:String): String?

    @Query("""SELECT EXISTS(SELECT 1 FROM tasks t JOIN reminders r ON r.taskId=t.id
        WHERE t.parentId=:parent AND t.deletedAt IS NULL AND r.enabled=1)""")
    suspend fun timedChildren(parent:String): Boolean

    @Query("SELECT * FROM weights ORDER BY day")
    fun weights(): Flow<List<Weight>>

    @Query("SELECT * FROM weights WHERE day=:day")
    suspend fun weight(day: LocalDate): Weight?

    @Upsert suspend fun save(value: Weight)
    @Delete suspend fun delete(value: Weight)

    @Query(ENTRY_SQL)
    suspend fun snapshot(): List<Entry>

    @Query(ENTRY_SQL)
    fun entries(): Flow<List<Entry>>

    @Query("""SELECT * FROM tasks WHERE taskKind='WEIGHT' AND dueDate=:date AND deletedAt IS NULL
        AND NOT EXISTS (SELECT 1 FROM occurrences WHERE taskId=tasks.id AND excludedByRule=1)""")
    suspend fun weighing(date: LocalDate): List<TaskEntity>
}

data class BranchDraft(val title:String, val time:LocalTime? = null, val date:LocalDate? = null, val notes:String="", val remind:Boolean=true):java.io.Serializable
data class Plan(
    val longTerm:Boolean = false,
    val start:LocalDate? = null,
    val undated:Boolean = false,
    val until:LocalDate? = null,
    val monthMask:Int? = null,
    val branches:List<BranchDraft> = emptyList(),
    val remindParent:Boolean=true,
    val labels:List<String>?=null,
    val minutes:Int?=null,
)

fun Entry.onDay(day:LocalDate, today:LocalDate):Boolean {
    if (task.parentId != null) return false
    if (task.taskKind == "LONG") {
        if (task.status == TaskStatus.COMPLETED) return task.completedAt?.let {
            Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() == day
        } ?: false
        if (task.startDate?.isAfter(day) == true) return false
        return task.dueDate?.isBefore(day) != true || day == today
    }
    val date = task.dueDate ?: today
    return date == day
}

fun Entry.isOverdueOnce(today:LocalDate):Boolean =
    task.parentId == null && task.taskKind == "TODO" && seriesId == null && !repeating &&
        task.status != TaskStatus.COMPLETED && task.dueDate?.isBefore(today) == true

class Journal(private val db: TodoDatabase) {
    private val dao = db.dao()
    private val journal = db.journal()
    private val tasks = TaskRepository(db)
    private val series = RecurringRepository(db)

    suspend fun record(day: LocalDate, tenths: Int?) = db.withTransaction {
        require(day <= LocalDate.now())
        if (tenths == null) journal.weight(day)?.let { journal.delete(it) }
        else {
            require(tenths in 1..99999)
            journal.save(Weight(day, tenths, System.currentTimeMillis()))
        }
        align(day, tenths != null)
    }

    private suspend fun align(day: LocalDate, recorded: Boolean) {
        for (task in journal.weighing(day)) {
            val status = if (recorded) TaskStatus.COMPLETED else TaskStatus.OPEN
            if (task.status != status) tasks.setStatus(task.id, task.revision, status)
        }
    }

    suspend fun remove(entry: Entry, stop: Boolean) = db.withTransaction {
        if (stop && entry.seriesId != null) {
            val s = requireNotNull(dao.series(entry.seriesId))
            series.delete(s.id, s.revision, revisions(s.id), false)
        }
        tasks.trash(entry.task.id, entry.task.revision)
    }

    private suspend fun revisions(id: String) = dao.seriesOccurrences(id).associate {
        it.taskId to requireNotNull(dao.task(it.taskId)).revision
    }

    suspend fun schedule(entry: Entry?, title: String, notes: String, weigh: Boolean,
                         day: LocalDate, time: LocalTime?, frequency: RecurrenceFrequency?,
                         interval: Int, weekdays: Set<DayOfWeek>, reminderSession: String? = null,
                         plan: Plan = Plan()) = db.withTransaction {
        val old = entry?.task
        require(!plan.longTerm || (!weigh && old?.parentId == null && entry?.seriesId == null && frequency == null))
        require(!plan.undated || (plan.longTerm && plan.start == null && time == null))
        require(plan.start == null || (plan.longTerm && plan.start <= day)) { "开始日期不能晚于截止日期" }
        require(old?.parentId == null || frequency == null)
        require(!weigh || plan.branches.isEmpty())
        val id = old?.id ?: UUID.randomUUID().toString()
        val zone = ZoneId.systemDefault().id
        val rule = frequency?.let { RecurrenceRule(day, it, zone,
            if (it == RecurrenceFrequency.EVERY_N_DAYS) interval else 1,
            if (it == RecurrenceFrequency.WEEKDAYS) weekdays else emptySet(),
            endDate = plan.until, monthMask = plan.monthMask) }
        val first = rule?.let { requireNotNull(it.dateAt(1)) } ?: day
        val sid = entry?.seriesId
        val repeating = rule != null
        // A conversion must retire the previous single reminder inside this transaction.
        if (repeating && sid == null && old != null) saveReminders(db, old, emptyList(), System.currentTimeMillis())
        if (sid != null && repeating) db.reminders().resetOverride(id)
        // Only an explicit save in the current opt-in session can issue a new alarm.
        val notify = plan.remindParent && reminderSession != null && time != null && old?.status != TaskStatus.COMPLETED
        val previous = if (!notify || old == null) null else if (repeating) {
            sid?.let { db.reminders().templatesFor(it).firstOrNull { row -> row.enabled }?.id }
        } else db.reminders().forTask(id).firstOrNull { it.enabled }?.id
        val definition = previous?.takeIf { it.startsWith("$reminderSession/") } ?: "$reminderSession/${UUID.randomUUID()}"
        val draft = TaskDraft(id, title.trim(), notes.trim(), categoryId = old?.categoryId ?: UNCATEGORIZED_ID,
            dueDate = first.takeUnless { plan.undated }, dueTime = time,
            startDate = plan.start, parentId = old?.parentId, zoneId = zone, expectedRevision = old?.revision,
            status = old?.status ?: TaskStatus.OPEN, tagIds = plan.labels?.let { tagKeys(db,it) } ?: dao.taskTagIds(id).toSet(),
            recurrence = rule, expectedSeriesRevision = sid?.let { dao.series(it)?.revision },
            expectedOccurrenceRevisions = sid?.let { revisions(it) },
            reminders = if (repeating) null else if (!notify) emptyList() else listOf(
                ReminderSpec(definition, ReminderKind.RELATIVE_DUE, zone, offsetMinutes = 0)),
            seriesReminders = if (!repeating) null else if (!notify) emptyList() else listOf(
                SeriesReminderSpec(definition, SeriesReminderKind.RELATIVE_DUE, offsetMinutes = 0)),
            imageIds = old?.imageIds.orEmpty(), taskKind = if (weigh) "WEIGHT" else if (plan.longTerm) "LONG" else "TODO")
        tasks.save(draft)
        // Retain the cancellation identity, but do not leave a relative reminder
        // referring to a deadline that no longer exists in the task or its backup.
        if (plan.undated && old?.dueDate != null) {
            for (row in db.reminders().forTask(id)) {
                if (row.enabled || row.kind != ReminderKind.RELATIVE_DUE.name) continue
                val at = row.resolvedAt ?: resolveReminder(row.spec(),old.dueDate,old.dueTime,old.zoneId)
                db.reminders().update(row.copy(kind=ReminderKind.FIXED.name,fixedAt=at,offsetMinutes=null))
            }
        }
        if (weigh && journal.weight(first) != null) align(first, true)
        val saved = if (repeating && old == null) occurrenceId(id, 1) else id
        if (old != null && old.dueDate != draft.dueDate)
            tasks.shiftChildren(saved,old.dueDate,draft.dueDate)
        if (plan.branches.isNotEmpty()) {
            val parents = if (!repeating) listOf(requireNotNull(dao.task(saved))) else {
                val ref = requireNotNull(dao.occurrence(saved))
                dao.seriesOccurrences(ref.seriesId).filter { !it.excludedByRule && it.sequence >= ref.sequence }
                    .mapNotNull { dao.task(it.taskId) }.filter { it.deletedAt == null && it.status != TaskStatus.COMPLETED }
            }
            for (parent in parents) {
                for (child in plan.branches) {
                    val date = child.date ?: parent.dueDate ?: day
                    tasks.addChild(parent,child.title,child.notes,date,child.time,reminderSession.takeIf { child.remind })
                }
                tasks.syncParent(parent.id)
            }
        }
        plan.minutes?.let { minutes ->
            require(minutes in 1..1440)
            db.extras().put(Extra("estimate",saved,minutes.toString()))
            if(repeating) db.extras().put(Extra("estimate",sid ?: id,minutes.toString()))
        }
        saved
    }
}
