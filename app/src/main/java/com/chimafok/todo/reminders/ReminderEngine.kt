package com.chimafok.todo.reminders

import androidx.room.withTransaction
import com.chimafok.todo.data.*
import com.chimafok.todo.domain.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock

interface ReminderGateway {
    suspend fun accepts(reminder: ReminderEntity): Boolean = true
    fun notificationsAllowed(): Boolean
    fun exactAllowed(): Boolean
    fun alarmMode() = if (exactAllowed()) "EXACT" else "INEXACT"
    fun missed(reminder: ReminderEntity, task: TaskEntity, key: String) {}
    fun waiting(reminder: ReminderEntity, task: TaskEntity, key: String) {}
    fun present(reminder:ReminderEntity,task:TaskEntity,key:String,countdown:Boolean,group:Boolean) {
        if (countdown) waiting(reminder,task,key) else show(reminder,task,key)
    }
    fun trace(reminder: ReminderEntity, receivedAt: Long?, result: String) {}
    fun schedule(reminder: ReminderEntity, key: String, triggerAt: Long): String
    fun cancel(reminder: ReminderEntity, key: String)
    fun show(reminder: ReminderEntity, task: TaskEntity, key: String)
    fun cancelRemoved(taskId: String, reminderId: String, key: String)
    fun dismiss(reminderId: String)
}

class ReminderEngine(private val db: TodoDatabase, private val gateway: ReminderGateway,
    private val clock: Clock = DeviceClock) {
    companion object {
        private val guard = Mutex()
    }
    private fun key(task: TaskEntity, reminder: ReminderEntity, at: Long) = "${task.revision}:${reminder.revision}:$at"
    private suspend fun active(task: TaskEntity?) = task != null && task.deletedAt == null &&
        task.status != TaskStatus.COMPLETED && db.dao().occurrence(task.id)?.excludedByRule != true

    /** Platform work can be repeated after a crash; only mark the outbox after it succeeds. */
    suspend fun reconcile(force: Boolean = false, recovery: Boolean = false, scanAll: Boolean = false) = guard.withLock {
        var cancellationFailure: Exception? = null
        db.withTransaction {
            db.history().cancellations().forEach { entry ->
                try {
                    entry.alarmKey?.let { gateway.cancelRemoved(entry.taskId, entry.reminderId, it) }
                    if (db.reminders().get(entry.reminderId) == null) gateway.dismiss(entry.reminderId)
                    db.history().canceled(entry.id)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    if (cancellationFailure == null) cancellationFailure = e
                }
            }
            val pending = db.reminders().pending()
            if (!force && !scanAll && pending.isEmpty()) return@withTransaction
            val dirty = pending.map { it.taskId }.toSet()
            val permitted = gateway.notificationsAllowed()
            val desiredMode = gateway.alarmMode()
            db.reminders().all().filter { force || scanAll || it.taskId in dirty }.forEach { old ->
                val task = db.dao().task(old.taskId)
                val at = if (task != null && old.enabled) resolveReminder(old.spec(), task.dueDate, task.dueTime, task.zoneId) else old.resolvedAt
                val expectedKey = if (task != null && at != null) key(task, old, at) else null
                val now = clock.millis()
                // Only a matching alarm or foreground timer may sound. Recovery can
                // surface a silent missed card for a previously armed event.
                val queued = old.state == "PENDING" && old.alarmKey != null && old.alarmKey == expectedKey
                val accepted = old.enabled && active(task) && gateway.accepts(old)
                val state = when {
                    !old.enabled || !active(task) -> if (old.state == "DELIVERED") "DELIVERED" else "CANCELED"
                    old.state == "DELIVERED" && old.resolvedAt == at -> "DELIVERED"
                    old.state == "MISSED" && old.resolvedAt == at -> "MISSED"
                    at == null -> "CANCELED"
                    !accepted || !permitted -> "BLOCKED"
                    at <= now -> if (queued && (!recovery || now - at <= 900_000L)) "PENDING" else "MISSED"
                    else -> "PENDING"
                }
                val future = state == "PENDING" && requireNotNull(at) > now
                val keepWaiting = state == "PENDING" && !future
                val mustSchedule = future && (force || old.alarmKey != expectedKey || old.alarmMode != desiredMode || old.state != "PENDING")
                if (old.alarmKey != null && (!keepWaiting && (!future || mustSchedule))) gateway.cancel(old, old.alarmKey)
                if (old.alarmKey != null && (!accepted || !permitted || old.alarmKey != expectedKey)) gateway.dismiss(old.id)
                // Only a previously armed, still valid reminder may produce a silent missed card.
                if (queued && state == "MISSED" && accepted && permitted && recovery) {
                    gateway.missed(old, requireNotNull(task), requireNotNull(expectedKey))
                    gateway.trace(old, null, "MISSED")
                }
                if (queued && state == "BLOCKED" && accepted) gateway.trace(old,null,"BLOCKED")
                val mode = if (mustSchedule) gateway.schedule(old, requireNotNull(expectedKey), requireNotNull(at))
                    else if (future || keepWaiting) old.alarmMode else null
                val next = old.copy(state = state, resolvedAt = at,
                    // Keep the identity of a visible missed card until edit, deletion or completion.
                    alarmKey = when (state) {
                        "PENDING", "DELIVERED" -> expectedKey
                        "MISSED" -> old.alarmKey?.takeIf { it == expectedKey && accepted && permitted }
                        else -> null
                    }, alarmMode = mode)
                if (next != old) db.reminders().update(next)
            }
            db.acknowledgeSchedules(pending, clock.millis())
        }
        cancellationFailure?.let { throw it }
    }

    /** Re-check identity, revision, current trigger and state under the delivery transaction. */
    suspend fun fire(id: String, token: String, receivedAt: Long? = null) = guard.withLock {
        db.withTransaction {
            val reminder = db.reminders().get(id) ?: return@withTransaction
            val task = db.dao().task(reminder.taskId) ?: return@withTransaction
            if (!active(task) || !reminder.enabled || reminder.state != "PENDING") return@withTransaction
            val at = resolveReminder(reminder.spec(), task.dueDate, task.dueTime, task.zoneId)
            if (
                reminder.alarmKey != token || key(task, reminder, at) != token || at > clock.millis()) return@withTransaction
            val state = when {
                !gateway.notificationsAllowed() || !gateway.accepts(reminder) -> "BLOCKED"
                clock.millis() - at > 900_000L -> "MISSED"
                else -> "DELIVERED"
            }
            try {
                when (state) {
                    "DELIVERED" -> gateway.present(reminder,task,token,false,db.journal().children(task.id).isNotEmpty())
                    "MISSED" -> gateway.missed(reminder, task, token)
                }
            } catch (error: Exception) {
                gateway.trace(reminder, receivedAt, "ERROR")
                throw error
            }
            gateway.trace(reminder, receivedAt, state)
            db.reminders().update(reminder.copy(state = state, alarmMode = null))
        }
    }

    suspend fun snooze(id: String, token: String, minutes:Int=10) = guard.withLock {
        require(minutes in 1..1439)
        db.withTransaction {
            val old = db.reminders().get(id) ?: return@withTransaction
            val task = db.dao().task(old.taskId) ?: return@withTransaction
            if (!active(task) || !old.enabled || !gateway.accepts(old) || old.state !in setOf("DELIVERED","PENDING") || old.alarmKey != token ||
                key(task, old, resolveReminder(old.spec(), task.dueDate, task.dueTime, task.zoneId)) != token)
                return@withTransaction
            val now = clock.millis()
            val at = now + minutes*60_000L
            // Only change this occurrence, leaving its series template intact.
            if (!gateway.notificationsAllowed()) return@withTransaction
            val next = old.copy(kind = ReminderKind.FIXED.name, fixedAt = at,
                offsetMinutes = null, resolvedAt = at, state = "PENDING",
                revision = old.revision + 1, updatedAt = now)
            val newKey = key(task,next,at)
            // Arm the new event before replacing the visible notification. A rejected
            // alarm leaves the previous actions valid and the transaction unmodified.
            val mode = gateway.schedule(next,newKey,at)
            gateway.cancel(old,token)
            val armed = next.copy(alarmKey=newKey, alarmMode=mode)
            db.reminders().update(armed)
            try { gateway.present(armed,task,newKey,true,db.journal().children(task.id).isNotEmpty()) }
            catch (_: RuntimeException) { gateway.dismiss(old.id) }
        }
    }

    suspend fun cancelOccurrence(id: String, token: String) = guard.withLock {
        db.withTransaction {
            val row = db.reminders().get(id) ?: return@withTransaction
            val task = db.dao().task(row.taskId) ?: return@withTransaction
            if (!active(task) || !gateway.accepts(row) || !row.enabled || row.alarmKey != token ||
                row.state !in setOf("DELIVERED","PENDING","MISSED") ||
                key(task,row,resolveReminder(row.spec(),task.dueDate,task.dueTime,task.zoneId)) != token)
                return@withTransaction
            // Invalidate both actions and the outstanding snooze without editing the task or series.
            db.reminders().update(row.copy(enabled=false,state="CANCELED",revision=row.revision+1,
                updatedAt=clock.millis()))
            gateway.cancel(row,token)
            gateway.dismiss(id)
        }
    }

    suspend fun complete(id: String, token: String) = guard.withLock {
        db.withTransaction {
            val reminder = db.reminders().get(id) ?: return@withTransaction
            val task = db.dao().task(reminder.taskId) ?: return@withTransaction
            if (!active(task) || !reminder.enabled || !gateway.accepts(reminder) || reminder.state !in setOf("DELIVERED","PENDING") || reminder.alarmKey != token ||
                key(task, reminder, resolveReminder(reminder.spec(), task.dueDate, task.dueTime, task.zoneId)) != token) {
                return@withTransaction
            }
            if (task.taskKind == "WEIGHT" || db.journal().children(task.id).any { it.status != TaskStatus.COMPLETED }) return@withTransaction
            TaskRepository(db, clock).setStatus(task.id, task.revision, TaskStatus.COMPLETED)
            db.reminders().forTask(task.id).forEach { item ->
                item.alarmKey?.let { gateway.cancel(item, it) }; gateway.dismiss(item.id)
            }
        }
    }
}
