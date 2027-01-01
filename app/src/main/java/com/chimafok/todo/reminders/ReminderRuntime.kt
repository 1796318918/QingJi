package com.chimafok.todo.reminders

import android.app.Application
import android.content.*
import com.chimafok.todo.domain.TaskStatus
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.room.withTransaction
import com.chimafok.todo.data.*
import com.chimafok.todo.i18n.I18n
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** All database and OS transitions are serialized across activities and broadcasts. */
object ReminderRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val guard = Mutex()
    lateinit var database: TodoDatabase; private set

    lateinit var alerts: TaskAlerts; private set
    private lateinit var engine: ReminderEngine
    val failed = MutableStateFlow(false)
    @Synchronized fun start(context: Context) {
        if (::database.isInitialized) return
        val app = context.applicationContext
        database = TodoDatabase.create(app)
        val preference = runBlocking(Dispatchers.IO) { database.history().policy()?.language ?: "SYSTEM" }
        I18n.initialize(app, preference)
        alerts = TaskAlerts(app,database)
        alerts.migrate()
        engine = ReminderEngine(database,alerts)
        runCatching { alerts.syncTimer() }
        scope.launch {
            combine(database.invalidationTracker.createFlow("tasks","occurrences","extra_records"), alerts.clock) { _, _ -> Unit }.collect {
                runCatching { validateFocus() }
                runCatching { com.chimafok.todo.TodayWidget.update(app) }
            }
        }
        scope.launch {
            database.invalidationTracker.createFlow("schedule_outbox", "recurring_series", "series_reminders",
                "retention_policy", "purge_cancellations").collect {
                maintain()
            }
        }
    }

    internal suspend fun retireLegacy(db: TodoDatabase, cleanup: AndroidReminderGateway) = db.withTransaction {
        val pending = db.reminders().pending()
        db.reminders().all().forEach { row ->
            row.alarmKey?.let { key -> runCatching { cleanup.cancel(row, key) } }
        }
        db.history().cancellations().forEach { entry ->
            entry.alarmKey?.let { key -> runCatching { cleanup.cancelRemoved(entry.taskId, entry.reminderId, key) } }
            db.history().canceled(entry.id)
        }
        db.reminders().suspendDelivery()
        if (pending.isNotEmpty()) db.acknowledgeSchedules(pending, System.currentTimeMillis())
    }

    private suspend fun refreshData() {
        I18n.setChoice(database.history().policy()?.language ?: "SYSTEM")
        HistoryRepository(database).maintain()
        RecurringRepository(database).reconcileAll(continueOnFailure = true)
        validateFocus()
    }

    // Task edits without a reminder need to invalidate a bound timer too.
    private suspend fun validateFocus() {
        alerts.clock.value?.takeIf { it.taskId.isNotEmpty() }?.let { clock ->
            val task = database.dao().task(clock.taskId)
            if (task == null || task.deletedAt != null || task.status == TaskStatus.COMPLETED ||
                task.revision != clock.revision || database.dao().occurrence(task.id)?.excludedByRule == true)
                alerts.stopTimer(clock.token,present=false)
        }
    }

    private suspend fun maintain(scanAll: Boolean = false) = guard.withLock {
        try {
            refreshData()
            engine.reconcile(scanAll = scanAll, recovery = scanAll)
            failed.value = false
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed.value = true }
    }

    suspend fun choose(enabled: Boolean) = withContext(Dispatchers.IO) {
        guard.withLock {
            alerts.choose(enabled)
            if (!enabled) alerts.stopTimer()
            engine.reconcile(scanAll=true,recovery=true)
        }
    }

    suspend fun setWake(enabled:Boolean) = withContext(Dispatchers.IO) {
        guard.withLock {
            alerts.setWake(enabled)
            engine.reconcile(scanAll=true,recovery=true)
        }
    }

    suspend fun verify(id: String) = withContext(Dispatchers.IO) {
        guard.withLock {
            engine.reconcile(scanAll=true)
            database.reminders().nextFor(id,database.dao().occurrence(id)?.seriesId)
        }
    }

    fun foreground(context: Context) {
        start(context)
        scope.launch {
            runCatching { alerts.syncTimer() }
            maintain(scanAll=true)
        }
    }

    suspend fun startCountdown(id:String,revision:Long,until:Long,total:Long=0L,
                               mode:FocusMode=FocusMode.COUNTDOWN,round:Int=1,resumeToken:String?=null) = withContext(Dispatchers.IO) {
        guard.withLock {
            val task = if(id.isEmpty()) TaskEntity("", "自由专注","","",createdAt=0,updatedAt=0,revision=0)
                else requireNotNull(database.dao().task(id))
            check(task.revision == revision && database.dao().occurrence(id)?.excludedByRule != true)
            alerts.startTimer(task,until,total,mode,round,resumeToken,replace=false)
        }
    }

    suspend fun postpone(id:String,key:String,minutes:Int) = withContext(Dispatchers.IO) {
        guard.withLock { engine.snooze(id,key,minutes) }
    }

    fun dispatch(intent:Intent, receivedAt: Long? = null, done:()->Unit = {}) {
        scope.launch {
            try {
                guard.withLock {
                    val id = intent.getStringExtra("id")
                    val key = intent.getStringExtra("key")
                    if (intent.action == "STOP") {
                        if (key != null) alerts.stopTimer(key)
                        return@withLock
                    }
                    if (alerts.session.value == null) return@withLock
                    if (id != null && key != null) {
                        when (intent.action) {
                            "DUE" -> engine.fire(id,key,receivedAt)
                            "LATER" -> engine.snooze(id,key)
                            "DONE" -> engine.complete(id,key)
                            "CANCEL" -> engine.cancelOccurrence(id,key)
                            else -> return@withLock
                        }
                        engine.reconcile()
                        refreshData()
                        engine.reconcile()
                    } else {
                        refreshData()
                        engine.reconcile(force=true,recovery=true)
                    }
                    failed.value = false
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed.value = true }
            finally { done() }
        }
    }
}

class TaskAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        if (!intent.hasExtra("key") || !intent.hasExtra("id")) return
        val pending = goAsync()
        ReminderRuntime.dispatch(intent,System.currentTimeMillis()) { pending.finish() }
    }
}

class RestoreSchedules : BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        if (ReminderRuntime.alerts.session.value == null) return
        val pending = goAsync()
        ReminderRuntime.dispatch(Intent("REFRESH")) { pending.finish() }
    }
}

class TodoApplication : Application() {
    override fun onCreate() { super.onCreate(); com.chimafok.todo.ui.Appearance.load(this); ReminderRuntime.start(this) }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        com.chimafok.todo.ui.Appearance.load(this)
        com.chimafok.todo.TodayWidget.refresh(this)
        I18n.refreshSystem()
    }
}
