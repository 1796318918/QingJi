package com.chimafok.todo

import android.app.Application
import com.chimafok.todo.data.*
import com.chimafok.todo.domain.TaskStatus
import com.chimafok.todo.ui.movingWeek
import java.time.*
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
class DayBoardTest {
    @Test fun arrangeReviewAndReuse()=runBlocking {
        val day=LocalDate.now()
        val db=TodoDatabase.create(RuntimeEnvironment.getApplication(),"day-board.db")
        try {
            val journal=Journal(db)
            val root=journal.schedule(null,"期末论文","",false,day.plusDays(10),null,null,1,emptySet(),
                plan=Plan(longTerm=true,branches=listOf(BranchDraft("查阅文献"),BranchDraft("约时间",date=day.plusDays(1))),
                    labels=listOf("课程"),minutes=45))
            val child=db.journal().children(root).first()
            val a=journal.schedule(null,"订书","",false,day,null,null,1,emptySet())
            journal.schedule(null,"过期","",false,day.minusDays(2),null,null,1,emptySet())
            val before=db.journal().snapshot()
            assertEquals(setOf(child.id,a),eligiblePicks(before,day).map { it.task.id }.toSet())
            savePicks(db,day,listOf(child.id,a))
            assertEquals(emptyList<String>(),db.extras().list("picks").pickIds(day.plusDays(1)))
            assertTrue(runCatching { savePicks(db,day,listOf(root)) }.isFailure)
            assertEquals(listOf(child.id,a),db.extras().list("picks").pickIds(day))
            assertEquals(mapOf("b" to 500,"c" to 480),arrange(480,540,listOf(490..499),
                listOf("a" to 55,"b" to 40,"c" to 10)))
            val template=makeTemplate(before,root,db.extras().list("estimate").estimates(),taskLabels(db))
            val copy=useTemplate(db,template,day.plusWeeks(2))
            assertEquals(2,db.journal().children(copy).size)
            assertEquals(listOf("课程"),taskLabels(db)[copy])
            assertEquals("45",db.extras().get("estimate",copy)?.value)
            assertEquals(day.plusDays(5),db.journal().children(copy).last().dueDate)
            TaskRepository(db).setStatus(child.id,child.revision,TaskStatus.COMPLETED)
            val changed=mapOf(a to (day.plusDays(1) to null),root to (day.plusDays(1) to null))
            assertTrue(runCatching { moveBatch(db,before,changed) }.isFailure)
            assertEquals(day,db.dao().task(a)?.dueDate)
            val steps=db.journal().children(copy)
            val next=day.plusDays(18)
            moveBatch(db,db.journal().snapshot(),mapOf(copy to (next to null),steps.last().id to (next to LocalTime.NOON)))
            assertTrue(db.journal().children(copy).all { it.dueDate==next })
            assertEquals(LocalTime.NOON,db.dao().task(steps.last().id)?.dueTime)
            assertFalse(eligiblePicks(db.journal().snapshot(),next.plusDays(1)).any { it.task.parentId==root })
            val mean=movingWeek(listOf(Weight(day.minusDays(7),6000,1),Weight(day.minusDays(3),6600,2),Weight(day,6400,3)))
            assertEquals(6500,mean[day])
        } finally { db.close() }
    }
}
