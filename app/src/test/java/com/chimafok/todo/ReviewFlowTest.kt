package com.chimafok.todo

import android.app.Application
import com.chimafok.todo.data.*
import com.chimafok.todo.memo.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
class ReviewFlowTest {
    @Test fun ordinalsStayWithinTheDisplayedReview() {
        val tasks=(1..3).map { Suggestion(title="课题$it",due=LocalDate.now(),time=LocalTime.of(10,0)) }
        val changes=requireNotNull(localAmendments("第二个任务提前一点，第三个不要了"))
        val reviewed=changes.fold(tasks) { rows,change -> change.apply(rows) }
        assertEquals(LocalTime.of(9,45),reviewed[1].time)
        assertEquals(tasks[0],reviewed[0])
        assertFalse(reviewed[2].selected)
        assertTrue(tasks[2].selected)
        assertTrue(runCatching { Amendment(listOf(4),include=false).apply(tasks) }.exceptionOrNull() is AnalysisFailure)
        assertEquals("实验课",localCommand("把所有关于实验课的任务找出来")?.title)
        assertEquals(60,localCommand("我今天只剩一个小时先做什么")?.minutes)
        val picked=requireNotNull(localAmendments("把这三个设为今天的重点")).single().apply(tasks)
        assertTrue(picked.all { it.pick })
    }

    @Test fun sourceSurvivesTrashAndRestoringANote()=runBlocking {
        val db=TodoDatabase.create(RuntimeEnvironment.getApplication(),"review-flow.db")
        try {
            val memo=Memo(title="实验课")
            db.memos().save(memo)
            val notes=Notes(db)
            val importer=MemoImport(db)
            val tasks=(1..3).map { Suggestion(title="报告$it",due=LocalDate.now(),labels=listOf("实验课"),minutes=20) }
            val saved=importer.commit(importer.review(tasks).rows,null,memo.id)
            assertEquals(saved.toSet(),notes.linked(memo.id).first().map { it.task.id }.toSet())
            val assistant=Assistant(db)
            val query=assistant.preview(requireNotNull(localCommand("查找实验课任务")))
            assertEquals(3,query.rows.size)
            val picked=query.adjust(requireNotNull(localAmendments("把这三个设为今天的重点")).single())
            assistant.commit(picked,picked.selected)
            assertEquals(saved.toSet(),db.extras().list("picks").pickIds(LocalDate.now()).toSet())
            notes.change(memo) { it.copy(pinned=true,favorite=true,tags=listOf("课堂"),trashed=true) }
            assertTrue(notes.getFlags(memo.id).trashed)
            notes.change(memo) { it.copy(trashed=false) }
            assertEquals(listOf("课堂"),notes.getFlags(memo.id).tags)
            assertEquals(3,notes.linked(memo.id).first().size)
            notes.change(memo) { it.copy(trashed=true) }
            notes.purge(memo)
            assertNull(db.memos().get(memo.id))
            assertTrue(db.extras().list("source").isEmpty())
            assertEquals(3,db.journal().snapshot().size)
        } finally { db.close() }
    }
}
