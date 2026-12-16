package com.chimafok.todo

import android.app.Application
import com.chimafok.todo.data.*
import com.chimafok.todo.memo.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], application=Application::class)
class MemoTest {
    @Test fun mixedRecords() = runBlocking {
        val db=TodoDatabase.create(RuntimeEnvironment.getApplication(),"mixed.db")
        try {
            val day=java.time.LocalDate.now()
            val raw="""{"tasks":[{"kind":"weight","dueDate":"$day","kg":"65.32"},{"kind":"weight","dueDate":"${day.minusDays(1)}","kg":"65.85"},{"kind":"day","title":"上课","dueDate":"${day.plusDays(1)}","time":"10:00"}]}"""
            val list=FlashWire.response("""{"choices":[{"finish_reason":"stop","message":{"content":${JSONObject.quote(raw)}}}]}""")
            Journal(db).record(day,6412)
            val importer=MemoImport(db)
            val review=importer.review(list)
            assertEquals(2,review.count)
            importer.commit(review.rows,null)
            assertEquals(6412,db.journal().weight(day)?.tenths)
            assertEquals(6585,db.journal().weight(day.minusDays(1))?.tenths)
            assertEquals("上课",db.journal().snapshot().single().task.title)
            importer.commit(importer.review(list).rows.map { it.copy(selected=true) },null)
            assertEquals(6532,db.journal().weight(day)?.tenths)
        } finally { db.close() }
    }

    @Test fun singleMemoToSelectedTasks() = runBlocking {
        val db=TodoDatabase.create(RuntimeEnvironment.getApplication(),"memos.db")
        try {
            val memo=Memo(title="课程",body="明天十点上课，年底前交教评和平时作业")
            db.memos().save(memo)
            db.memos().save(Memo(body="另一篇私密内容"))
            assertEquals(memo,db.memos().get(memo.id))
            val request=FlashWire.request(memo,ZonedDateTime.parse("2026-12-16T09:00:00+08:00"))
            assertFalse(request.contains("另一篇私密内容"))
            val messages=JSONObject(request).getJSONArray("messages")
            assertEquals(2,messages.length())
            assertTrue(messages.getJSONObject(0).getString("content").contains("下周日 2026-12-27"))
            assertEquals(memo.body,JSONObject(messages.getJSONObject(1).getString("content")).getString("body"))
            val json="""{"tasks":[{"title":"实验课要求","kind":"long","dueDate":"2026-12-31","children":[{"title":"教评"},{"title":"平时作业"}]},
                {"title":"上课","kind":"day","dueDate":"2026-12-17","time":"10:00"},
                {"title":"完成作业","kind":"long","startDate":"2026-12-18","dueDate":"2026-12-27"}]}"""
            val rows=FlashWire.response("""{"choices":[{"finish_reason":"stop","message":{"content":${JSONObject.quote(json)}}}]}""")
            assertEquals("10:00",rows[1].time.toString())
            assertEquals("2026-12-18",rows.last().start.toString())
            val importer=MemoImport(db)
            assertTrue(db.journal().snapshot().isEmpty())
            val partial=rows.first().copy(children=rows.first().children.take(1))
            importer.commit(listOf(partial,rows[1],rows[2].copy(selected=false)),null)
            assertEquals(3,db.journal().snapshot().size)
            val next=importer.review(rows)
            assertEquals(2,next.count)
            assertNotNull(next.rows.first().appendTo)
            assertEquals("平时作业",next.rows.first().children.single().title)
            importer.commit(next.rows,null)
            assertEquals(5,db.journal().snapshot().size)
            assertTrue(importer.review(rows).rows.isEmpty())
        } finally { db.close() }
    }
}
