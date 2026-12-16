package com.chimafok.todo.memo

import androidx.compose.runtime.*
import com.chimafok.todo.data.Memo
import com.chimafok.todo.data.TodoDatabase
import com.chimafok.todo.reminders.ReminderRuntime
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class MemoWorkspace(
    private val scope:CoroutineScope, db:TodoDatabase,
    val key:FlashKey, private val analyzer:Analyzer=DeepSeek(key), private val transientInput:Boolean=false
) {
    private val dao=db.memos()
    private val importer=MemoImport(db)
    val all=dao.all()
    var current by mutableStateOf<Memo?>(null)
        private set
    var review by mutableStateOf<Review?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var dirty by mutableStateOf(false)
        private set
    private val writes=Mutex()
    private var typing:Job?=null
    private var running:Job?=null

    fun open(memo:Memo) {
        if(saving || current!=null) return
        current=memo
        error=null
    }

    fun update(memo:Memo) {
        if (busy || saving || current?.id!=memo.id) return
        current=memo.copy(updatedAt=System.currentTimeMillis())
        dirty=true
        error=null
        typing?.cancel()
        if(!transientInput) typing=scope.launch { delay(280); persist() }
    }
    private suspend fun persist():Boolean = writes.withLock {
        val memo=current ?: return@withLock true
        if (transientInput || !dirty) return@withLock true
        try {
            dao.save(memo)
            if (current==memo) dirty=false
            true
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { error="保存失败，请重试"; false }
    }
    fun flush() {
        if (dirty && !saving) scope.launch { persist() }
    }
    fun cancel() {
        running?.cancel()
        running=null
        busy=false
    }
    fun back(delete:Boolean=false) {
        if (saving) return
        if (review!=null && !delete) { review=null; error=null; return }
        cancel()
        typing?.cancel()
        val memo=current ?: return
        saving=true
        scope.launch {
            try {
                if (delete) writes.withLock { dao.delete(memo) }
                else if (!persist()) return@launch
                current=null; dirty=false; error=null; review=null
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { error="操作失败，请重试" }
            finally { saving=false }
        }
    }
    fun analyze() {
        val memo=current ?: return
        if (busy || saving || review!=null || (memo.title.isBlank() && memo.body.isBlank())) return
        busy=true
        error=null
        running=scope.launch {
            try {
                if (!persist()) return@launch
                val parsed=analyzer.analyze(memo)
                ensureActive()
                val next=importer.review(parsed)
                if (next.rows.isEmpty()) error=if (parsed.isEmpty()) "未发现待办" else "这些待办已存在"
                else review=next
            } catch (e:CancellationException) { throw e }
            catch (e:AnalysisFailure) { error=e.hint }
            catch (_:Exception) { error="分析失败，请重试" }
            finally { if (isActive) busy=false }
        }
    }
    fun select(items:List<Suggestion>) {
        if (!saving) review=review?.copy(rows=items)
    }
    fun revise(items:List<Suggestion>) {
        if (saving) return
        saving=true; error=null
        scope.launch {
            try {
                val next=importer.review(items)
                if (next.rows.isEmpty()) { review=null; error="这些待办已存在" }
                else review=next.copy(skipped=next.skipped+(review?.skipped ?: 0))
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { error="核对失败，请重试" }
            finally { saving=false }
        }
    }
    fun confirm(done:(String,Int)->Unit) {
        val proposal=review ?: return
        if (saving || proposal.count==0) return
        saving=true; error=null
        val session=ReminderRuntime.alerts.session.value
        scope.launch {
            try {
                val saved=importer.commit(proposal.rows,session)
                review=null
                done(saved.firstOrNull { it.isNotBlank() }.orEmpty(),proposal.count)
            } catch(e:CancellationException) { throw e }
            catch(e:AnalysisFailure) { review=null; error="待办有变化，请重新分析" }
            catch(_:Exception) { error="未能添加，检查日期后重试" }
            finally { saving=false }
        }
    }
}
