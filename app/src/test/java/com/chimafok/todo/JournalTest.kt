package com.chimafok.todo

import android.app.Application
import com.chimafok.todo.data.*
import com.chimafok.todo.domain.*
import com.chimafok.todo.reminders.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class JournalTest {
    private lateinit var db: TodoDatabase
    private val day = LocalDate.now()
    @Before fun setup() { db = TodoDatabase.create(RuntimeEnvironment.getApplication(), "test.db") }
    @After fun close() = db.close()

    @Test fun weightSeriesAndBackup() = runBlocking {
        val j = Journal(db)
        j.schedule(null, "记录体重", "", true, day, LocalTime.of(8, 0), RecurrenceFrequency.DAILY, 1, emptySet())
        val rows = db.journal().entries().first()
        assertTrue(rows.all { it.task.taskKind == "WEIGHT" })
        // In local-only mode the series advances on completion, without the alarm lookahead.
        assertEquals(day, rows.single().task.dueDate)
        assertTrue(db.reminders().all().isEmpty())
        val first = rows.first().task
        j.record(day, 675)
        j.record(day, 682)
        val afterRecording = db.journal().entries().first()
        assertEquals(listOf(day, day.plusDays(1)), afterRecording.map { it.task.dueDate })
        assertTrue(afterRecording.all { it.task.taskKind == "WEIGHT" && it.task.dueTime == LocalTime.of(8,0) })
        assertTrue(db.reminders().all().isEmpty())
        assertEquals(TaskStatus.COMPLETED, db.dao().task(first.id)!!.status)
        assertEquals(682, db.journal().weights().first().single().tenths)
        val backup = BackupRepository(db)
        val file = BackupFormat.decode(backup.export("test"))
        j.record(day, null)
        assertEquals(TaskStatus.OPEN, db.dao().task(first.id)!!.status)
        val preview = backup.preview(file, RestoreMode.MERGE)
        backup.apply(file, preview, preview.plan.conflicts.associate { it.id to BackupChoice.FILE })
        assertEquals(682, db.journal().weight(day)?.tenths)
        backup.apply(file, backup.preview(file, RestoreMode.REPLACE), emptyMap())
        j.remove(db.journal().entries().first().first(), true)
        assertTrue(db.journal().entries().first().isEmpty())
        assertEquals(682, db.journal().weight(day)?.tenths)
        val legacy = canonical(mapOf("format" to "Todo-App", "formatVersion" to 6, "schemaVersion" to 10,
            "appVersion" to "1.5", "exportedAt" to 1L, "data" to file.data.tables.minus("extra_records").minus("memos").minus("weights").mapValues {
                (_, rs) -> rs.map { it.minus("taskKind").minus("monthMask").minus("parentId") }
            }))
        val migrated = BackupFormat.decode(legacy)
        assertEquals("TODO", migrated.data.rows("tasks").first()["taskKind"])
        assertTrue(migrated.data.rows("weights").isEmpty())
    }

    @Test fun legacyEngineWithInMemoryGatewayOnly() = runBlocking {
        val clock = Clock.fixed(day.atStartOfDay(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault())
        val gateway = object : ReminderGateway {
            var shows = 0
            override fun notificationsAllowed() = true
            override fun exactAllowed() = true
            override fun schedule(reminder: ReminderEntity,key:String,triggerAt:Long) = "EXACT"
            override fun cancel(reminder: ReminderEntity,key:String) {}
            override fun show(reminder: ReminderEntity,task:TaskEntity,key:String) { shows++ }
            override fun dismiss(reminderId:String) {}
            override fun cancelRemoved(taskId:String,reminderId:String,key:String) {}
        }
        TaskRepository(db).save(TaskDraft("legacy","旧版测试", reminders = listOf(
            ReminderSpec("old",ReminderKind.FIXED,"UTC",fixedAt=clock.millis()+9*3600000L))))
        val engine = ReminderEngine(db,gateway,clock)
        engine.reconcile(force=true)
        val first = db.reminders().all().single()
        val due = ReminderEngine(db,gateway,Clock.offset(clock,Duration.ofHours(9)))
        due.fire(first.id,first.alarmKey!!)
        due.snooze(first.id, first.alarmKey)
        due.snooze(first.id, first.alarmKey)
        due.reconcile()
        val next = db.reminders().all().single()
        assertEquals(600000, next.resolvedAt!! - first.resolvedAt!!)
        due.fire(first.id,first.alarmKey)
        assertEquals(1, gateway.shows)
        val later = ReminderEngine(db,gateway,Clock.offset(clock,Duration.ofMinutes(550)))
        later.fire(next.id,next.alarmKey!!)
        later.complete(next.id,next.alarmKey)
        assertEquals(2,gateway.shows)
        assertEquals(TaskStatus.COMPLETED,db.dao().task(first.taskId)?.status)
    }
    @Test fun migrateOldTasksWithoutDataLoss() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val file = java.io.File("schemas/com.chimafok.todo.data.TodoDatabase/10.json")
        val schema = org.json.JSONObject(file.readText()).getJSONObject("database").getJSONArray("entities")
        app.openOrCreateDatabase("old.db", 0, null).use { sql ->
            for (i in 0 until schema.length()) {
                val entity = schema.getJSONObject(i)
                fun create(obj: org.json.JSONObject) = sql.execSQL(
                    obj.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                create(entity)
                val indices = entity.optJSONArray("indices") ?: continue
                for (k in 0 until indices.length()) create(indices.getJSONObject(k))
            }
            sql.execSQL("INSERT INTO categories(id,name,sortOrder,createdAt,updatedAt,revision) VALUES('c','生活',1,0,0,1)")
            sql.execSQL("INSERT INTO tasks(id,title,notes,categoryId,status,createdAt,updatedAt,revision) VALUES('t','旧任务','','c','OPEN',0,0,1)")
            sql.version = 10
        }
        val migrated = TodoDatabase.create(app,"old.db")
        try {
            assertEquals("旧任务", migrated.dao().task("t")?.title)
            assertEquals("TODO", migrated.dao().task("t")?.taskKind)
            assertNull(migrated.journal().weight(day))
        } finally { migrated.close() }
    }

}
