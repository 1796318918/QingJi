package com.chimafok.todo

import android.app.Application
import com.chimafok.todo.data.*
import com.chimafok.todo.data.Entry
import com.chimafok.todo.domain.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import java.time.*
import java.io.File
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
class PlanTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val day = LocalDate.now()
    private lateinit var db:TodoDatabase
    private val repo get() = Journal(db)
    @Before fun create() { db=TodoDatabase.create(app,"plans.db") }
    @After fun close() { db.close() }
    private suspend fun row(id:String):Entry = db.journal().entries().first().single { it.task.id==id }
    private suspend fun change(id:String,done:Boolean) {
        TaskRepository(db).setStatus(id,row(id).task.revision,if(done) TaskStatus.COMPLETED else TaskStatus.OPEN)
    }

    @Test fun upgradeInstalledV11() = upgrade(11)
    @Test fun upgradeInstalledV12() = upgrade(12)
    @Test fun upgradeInstalledV13() = upgrade(13)
    private fun upgrade(version:Int) = runBlocking {
        val name="upgrade.db"
        val path="schemas/com.chimafok.todo.data.TodoDatabase/$version.json"
        val file=listOf(File(path),File("app/$path")).first { it.isFile }
        val graph=JSONObject(file.readText()).getJSONObject("database")
        app.openOrCreateDatabase(name,0,null).use { old ->
            val entities=graph.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val def=entities.getJSONObject(i)
                fun sql(obj:JSONObject) = old.execSQL(obj.getString("createSql").replace("\${TABLE_NAME}",def.getString("tableName")))
                sql(def)
                val indices=def.optJSONArray("indices") ?: continue
                for (n in 0 until indices.length()) sql(indices.getJSONObject(n))
            }
            val setup=graph.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
            old.execSQL("INSERT INTO categories VALUES ('cat','测试',NULL,0,0,0,1)")
            old.execSQL("INSERT INTO tasks(id,title,notes,categoryId,status,createdAt,updatedAt,revision) VALUES('old','原来的待办','','cat','OPEN',0,0,1)")
            old.execSQL("INSERT INTO weights VALUES('$day',668,0)")
            old.version=version
        }
        val upgraded=TodoDatabase.create(app,name)
        try {
            val old=upgraded.dao().task("old")!!
            assertEquals("原来的待办",old.title)
            assertNull(old.parentId)
            assertEquals(6680,upgraded.journal().weight(day)?.tenths)
            assertEquals(14,upgraded.openHelper.readableDatabase.version)
        } finally { upgraded.close() }
    }

    @Test fun longTermWindowsAndOverdue() = runBlocking {
        suspend fun add(day:LocalDate,plan:Plan) = row(repo.schedule(null,"长期","",false,day,null,null,1,emptySet(),plan=plan))
        val anytime=add(day,Plan(longTerm=true,undated=true))
        assertNull(anytime.task.dueDate)
        assertTrue(anytime.onDay(day.plusYears(2),day))
        val late=add(day.minusDays(1),Plan(longTerm=true))
        assertTrue(late.onDay(day,day))
        val bounded=add(day.plusDays(5),Plan(longTerm=true,start=day.plusDays(2)))
        assertFalse(bounded.onDay(day,day))
        assertTrue(bounded.onDay(day.plusDays(2),day))
        assertTrue(bounded.onDay(day.plusDays(5),day))
        assertFalse(bounded.onDay(day.plusDays(6),day))
        change(anytime.task.id,true)
        assertFalse(row(anytime.task.id).onDay(day.plusDays(1),day))
    }

    @Test fun branchCompletionReopenAddAndBackup() = runBlocking {
        val plan=Plan(longTerm=true,branches=(1..4).map { BranchDraft("步骤$it",if (it==2) LocalTime.NOON else null) })
        val id=repo.schedule(null,"Work","",false,day,null,null,1,emptySet(),"session",plan)
        val kids=db.journal().children(id)
        assertEquals(4,kids.size)
        assertEquals(kids[1].id,db.reminders().all().single().taskId)
        assertFalse(row(kids[0].id).onDay(day,day))
        assertTrue(runCatching { change(id,true) }.isFailure)
        kids.forEachIndexed { i,k ->
            change(k.id,true)
            assertEquals(i==3,row(id).task.status==TaskStatus.COMPLETED)
        }
        change(kids[0].id,false)
        assertEquals(TaskStatus.OPEN,row(id).task.status)
        change(kids[0].id,true)
        repo.schedule(row(id),"Work","",false,day,null,null,1,emptySet(),plan=plan.copy(branches=listOf(BranchDraft("校验"))))
        assertEquals(TaskStatus.OPEN,row(id).task.status)
        val fifth=db.journal().children(id).last()
        repo.schedule(row(fifth.id),"校验","",false,day,null,null,1,emptySet(),plan=Plan(branches=listOf(BranchDraft("细节"))))
        change(db.journal().children(fifth.id).single().id,true)
        assertEquals(TaskStatus.COMPLETED,row(id).task.status)
        val backup=BackupRepository(db)
        val file=BackupFormat.decode(backup.export("1.7"))
        repo.remove(row(id),false)
        assertTrue(db.journal().entries().first().isEmpty())
        backup.apply(file,backup.preview(file,RestoreMode.REPLACE),emptyMap())
        assertEquals(5,db.journal().children(id).size)
        assertEquals("LONG",row(id).task.taskKind)
        val nested=db.journal().children(fifth.id).single()
        change(nested.id,false)
        assertEquals(TaskStatus.OPEN,row(id).task.status)
        // Changing structure forces an explicit whole-tree choice, even when local is newer.
        repo.schedule(row(id),"Work","",false,day,null,null,1,emptySet(),plan=plan.copy(branches=listOf(BranchDraft("新增"))))
        val preview=backup.preview(file,RestoreMode.MERGE)
        assertEquals(1,preview.plan.conflicts.size)
        backup.apply(file,preview,preview.plan.conflicts.associate { it.id to BackupChoice.FILE })
        assertEquals(TaskStatus.COMPLETED,row(id).task.status)
    }

    @Test fun monthlyCalendarAndInclusiveEnd() {
        val from=LocalDate.of(2027,1,17)
        val mask=1 or (1 shl 14) or (1 shl 30)
        val rule=RecurrenceRule(from,RecurrenceFrequency.MONTHLY,"UTC",monthMask=mask,endDate=LocalDate.of(2027,3,1))
        assertEquals(listOf("2027-01-31","2027-02-01","2027-02-15","2027-03-01",null),(1..5).map { rule.dateAt(it)?.toString() })
        for (bits in listOf(1,1 shl 28,1 shl 30,Int.MAX_VALUE,mask)) {
            val open=rule.copy(monthMask=bits,endDate=null)
            val days=generateSequence(from) { it.plusDays(1) }.filter { (1 shl (it.dayOfMonth-1)) and bits != 0 }.take(200)
            days.forEachIndexed { n,d -> assertEquals(d,open.dateAt(n+1)) }
        }
    }

    @Test fun newRecurringSlotsHaveFreshChildrenAndStop() = runBlocking {
        val mask=Int.MAX_VALUE
        val id=repo.schedule(null,"日程","",false,day,null,RecurrenceFrequency.MONTHLY,1,emptySet(),
            plan=Plan(until=day.plusDays(1),monthMask=mask,branches=listOf(BranchDraft("准备",LocalTime.NOON))))
        val sid=row(id).seriesId!!
        change(db.journal().children(id).single().id,true)
        val next=db.journal().children(occurrenceId(sid,2)).single()
        assertEquals(TaskStatus.OPEN,next.status)
        assertEquals(day.plusDays(1),next.dueDate)
        change(next.id,true)
        assertNull(db.dao().task(occurrenceId(sid,3)))
        val file=BackupFormat.decode(BackupRepository(db).export("test"))
        assertEquals(mask.toLong(),file.data.rows("series_rules").first()["monthMask"])
    }

    @Test fun legacyBackupV7() = runBlocking {
        repo.schedule(null,"原有任务","",false,day,null,null,1,emptySet())
        val backup=BackupRepository(db)
        val data=BackupFormat.decode(backup.export("test")).data
        val file=canonical(mapOf("format" to "Todo-App","formatVersion" to 7,"schemaVersion" to 11,
            "appVersion" to "1.6.3","exportedAt" to 1L,"data" to data.tables.minus("extra_records").minus("memos").mapValues {
                (_,rs) -> rs.map { it.minus("monthMask").minus("parentId") }
            }))
        val legacy=BackupFormat.decode(file)
        backup.apply(legacy,backup.preview(legacy,RestoreMode.REPLACE),emptyMap())
        assertEquals("原有任务",db.journal().entries().first().single().task.title)
    }

    @Test fun weeklyMultiSelectAndBoundedDayBrowse() = runBlocking {
        val until=day.plusDays(14)
        val selected=setOf(day.dayOfWeek,day.plusDays(3).dayOfWeek)
        repo.schedule(null,"复盘","",false,day,null,RecurrenceFrequency.WEEKDAYS,1,selected,plan=Plan(until=until))
        RecurringRepository(db).showDay(day.plusMonths(1))
        assertEquals(listOf(0,3,7,10,14).map { day.plusDays(it.toLong()) },
            db.journal().entries().first().map { it.task.dueDate })
    }
    @Test fun timedTaskConvertedToOpenEndedKeepsExportableHistory() = runBlocking {
        val id=repo.schedule(null,"迁移","",false,day,LocalTime.NOON,null,1,emptySet(),"session")
        repo.schedule(row(id),"迁移","",false,day,null,null,1,emptySet(),plan=Plan(longTerm=true,undated=true))
        val backup=BackupRepository(db)
        val file=BackupFormat.decode(backup.export("1.7.0"))
        backup.apply(file,backup.preview(file,RestoreMode.REPLACE),emptyMap())
        assertNull(row(id).task.dueDate)
        assertFalse(db.reminders().forTask(id).any { it.enabled })
    }
}
