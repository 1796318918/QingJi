package com.chimafok.todo.memo

import androidx.compose.runtime.*
import com.chimafok.todo.data.Memo
import com.chimafok.todo.data.TodoDatabase
import com.chimafok.todo.reminders.ReminderRuntime
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class MemoWorkspace(
    private val scope:CoroutineScope, val db:TodoDatabase,
    val key:FlashKey, private val analyzer:Analyzer=DeepSeek(key), private val transientInput:Boolean=false
) {
    private val dao=db.memos()
    private val importer=MemoImport(db)
    private val assistant=Assistant(db)
    var operation by mutableStateOf<Operation?>(null)
        private set
    val notes=Notes(db)
    val all=notes.library.map { rows -> rows.filterNot { it.second.trashed }.map { it.first } }
    var manual by mutableStateOf(false)
        private set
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

    fun openSource(memoId:String) {
        if(saving || transientInput) return
        cancel()
        typing?.cancel()
        saving=true
        scope.launch {
            try {
                if(!persist()) return@launch
                val target=dao.get(memoId)
                if(target==null || notes.getFlags(memoId).trashed) {
                    error="来源备忘录已移除"
                    return@launch
                }
                current=target
                error=null
                review=null
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { error="无法打开来源" }
            finally { saving=false }
        }
    }

    fun mark(note:Memo,update:(NoteFlags)->NoteFlags) {
        if(saving || busy) return
        scope.launch {
            try { writes.withLock { notes.change(note,update) }; error=null }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) { error="无法更新备忘录" }
        }
    }

    fun purge(note:Memo) {
        if(saving || current!=null) return
        scope.launch {
            try { writes.withLock { notes.purge(note) }; error=null }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) { error="删除失败，请重试" }
        }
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
        if (busy) { cancel(); return }
        if (operation!=null) { operation=null; error=null; return }
        if (review!=null && !delete) { review=null; error=null; return }
        cancel()
        typing?.cancel()
        val memo=current ?: return
        saving=true
        scope.launch {
            try {
                if (!persist()) return@launch
                if (delete) writes.withLock {
                    notes.change(memo) { it.copy(trashed=true) }
                }
                current=null; dirty=false; error=null; review=null
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { error="操作失败，请重试" }
            finally { saving=false }
        }
    }
    fun analyze(selection:String?=null,offline:Boolean=false) {
        val memo=current ?: return
        if (busy || saving || operation!=null || review!=null || (memo.title.isBlank() && memo.body.isBlank())) return
        if(selection!=null && (selection.isBlank() || selection !in memo.body)) return
        manual=offline
        busy=true
        error=null
        running=scope.launch {
            try {
                if (!persist()) return@launch
                val local=if(transientInput) localCommand(memo.body) else null
                val result=when {
                    offline -> {
                        val text=requireNotNull(selection).trim()
                        val title=text.substringBefore('\n').take(200)
                        val rest=text.removePrefix(title).trim()
                        if(rest.length>20000) throw AnalysisFailure("请选择更短的内容")
                        Analysis(tasks=listOf(Suggestion(title=title,notes=rest,due=LocalDate.now())))
                    }
                    local!=null -> Analysis(command=local)
                    else -> analyzer.analyze(if(selection==null) memo else memo.copy(title="",body=selection),transientInput)
                }
                ensureActive()
                if (transientInput && result.command!=null) {
                    val preview=assistant.preview(result.command)
                    ensureActive()
                    operation=preview
                    return@launch
                }
                val parsed=result.tasks
                ensureActive()
                val next=importer.review(parsed)
                ensureActive()
                if (next.rows.isEmpty()) error=if (parsed.isEmpty()) "未发现待办" else "这些待办已存在"
                else review=next
            } catch (e:CancellationException) { throw e }
            catch (e:AnalysisFailure) { error=e.hint }
            catch (_:Exception) { error="分析失败，请重试" }
            finally { if (isActive) busy=false }
        }
    }
    fun updateOperation(next:Operation) {
        if(!busy && !saving && operation!=null) {
            operation=next
            error=null
        }
    }

    /** Explicit follow-ups can edit a proposal only. No object contents leave this workspace. */
    fun refine(text:String,done:()->Unit) {
        if(busy || saving || text.isBlank()) return
        val results=operation
        val suggestions=review
        if(results==null && suggestions==null) return
        error=null
        busy=true
        running=scope.launch {
            try {
                val actions=localAmendments(text) ?: if(key.configured()) DeepSeek(key).refine(text)
                    else throw AnalysisFailure("试试“第二项放明天”，或先配置 DeepSeek")
                ensureActive()
                if(results!=null) {
                    val next=actions.fold(results) { acc,edit -> acc.adjust(edit) }
                    operation=next
                } else if(suggestions!=null) {
                    val changed=actions.fold(suggestions.rows) { rows,edit -> edit.apply(rows) }
                    val next=importer.review(changed)
                    ensureActive()
                    if(next.rows.isEmpty()) throw AnalysisFailure("这些待办已存在")
                    review=next.copy(skipped=next.skipped+suggestions.skipped)
                }
                done()
            } catch(e:CancellationException) { throw e }
            catch(e:AnalysisFailure) { error=e.hint }
            catch(_:Exception) { error="调整失败，请核对序号和时间" }
            finally { if(isActive) busy=false }
        }
    }

    fun applyCommand(ids:Set<String>,done:(Int)->Unit) {
        val op=operation ?: return
        if (busy || saving || ids.isEmpty()) return
        saving=true; error=null
        scope.launch {
            try {
                assistant.commit(op,ids)
                operation=null
                done(ids.size)
            } catch(e:CancellationException) { throw e }
            catch(e:AnalysisFailure) { operation=null; error=e.hint }
            catch(e:IllegalArgumentException) { error="请检查日期，重点最多三项且须为今天可执行的任务" }
            catch(_:Exception) { error="未能保存，请检查任务和日期" }
            finally { saving=false }
        }
    }
    fun select(items:List<Suggestion>) {
        if (!saving && !busy) review=review?.copy(rows=items)
    }
    fun revise(items:List<Suggestion>) {
        if (saving || busy) return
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
        if (busy || saving || proposal.count==0) return
        saving=true; error=null
        val session=ReminderRuntime.alerts.session.value
        scope.launch {
            try {
                val saved=importer.commit(proposal.rows,session,current?.id?.takeUnless { transientInput })
                review=null
                done(saved.firstOrNull { it.isNotBlank() }.orEmpty(),proposal.count)
            } catch(e:CancellationException) { throw e }
            catch(e:AnalysisFailure) { review=null; error=e.hint }
            catch(_:Exception) { error=if(proposal.rows.any { it.pick }) "重点最多三项，限今天可执行的任务" else "未能添加，检查日期后重试" }
            finally { saving=false }
        }
    }
}
