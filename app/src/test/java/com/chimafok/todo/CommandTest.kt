package com.chimafok.todo

import android.app.Application
import com.chimafok.todo.data.*
import com.chimafok.todo.domain.TaskStatus
import com.chimafok.todo.memo.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
class CommandTest {
    @Test fun reviewAndApply()=runBlocking {
        val db=TodoDatabase.create(RuntimeEnvironment.getApplication(),"command.db")
        try {
            val a=Assistant(db)
            val day=LocalDate.now()
            val j=Journal(db)
            suspend fun local(s:String)=a.preview(requireNotNull(localCommand(s,day)))
            for((i,title) in listOf("论文","阅读","散步").withIndex())
                j.schedule(null,title,"备注",false,day.plusDays(1),LocalTime.of(14+i*2,0),null,1,emptySet())
            val move=local("把明天下午的任务全部挪到后天。")
            assertEquals(2,move.rows.size)
            assertEquals(3,local("明天有什么任务").rows.size)
            val one=move.rows.first().task
            a.commit(move,setOf(one.id))
            assertEquals(day.plusDays(2),db.dao().task(one.id)?.dueDate)
            assertEquals(one.dueTime,db.dao().task(one.id)?.dueTime)
            assertEquals(2,local("明天有什么任务").rows.size)
            assertTrue(runCatching { a.commit(move,setOf(one.id)) }.exceptionOrNull() is AnalysisFailure)
            val latest=local("刚才那个任务已经完成了。").also { assertEquals(1,it.rows.size) }
            val last=latest.rows.single().task.id
            a.commit(latest,setOf(last))
            assertEquals(TaskStatus.COMPLETED,db.dao().task(last)?.status)
            val raw="""{"command":{"type":"split","title":"论文","steps":["提纲","修改","提交"]}}"""
            val wire="""{"choices":[{"finish_reason":"stop","message":{"content":${JSONObject.quote(raw)}}}]}"""
            assertTrue(runCatching { FlashWire.response(wire) }.isFailure)
            val split=a.preview(requireNotNull(FlashWire.answer(wire,true).command))
            assertTrue(db.journal().children(one.id).isEmpty())
            a.commit(split,setOf(one.id))
            assertEquals(3,db.journal().children(one.id).size)
            assertTrue(a.preview(split.command).rows.isEmpty())
            assertNull(localCommand("明天完成作业"))
            val rename=local("把论文改名为毕业论文")
            a.commit(rename,setOf(one.id))
            assertEquals("毕业论文",db.dao().task(one.id)?.title)
            j.schedule(null,"运动","",false,day,null,com.chimafok.todo.domain.RecurrenceFrequency.DAILY,1,emptySet())
            assertTrue(local("明天有什么任务").rows.any { it.task.title=="运动" })
            j.record(day.minusDays(4),6512)
            j.record(day,6442)
            assertTrue(local("最近一个月我的体重趋势怎么样？").summary.contains("下降 0.70 kg"))
        } finally { db.close() }
    }
}
