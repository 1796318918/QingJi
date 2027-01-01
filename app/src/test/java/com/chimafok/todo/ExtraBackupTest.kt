package com.chimafok.todo

import android.app.Application
import com.chimafok.todo.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ExtraBackupTest {
    private val day = LocalDate.of(2025, 1, 2)

    @Test fun upgradeAndOldBackups() = runBlocking(Dispatchers.IO) {
        val app = RuntimeEnvironment.getApplication()
        val name = "upgrade-extras.db"
        // Version 14 is the same schema without the new table. Keep the original data.
        val prior = TodoDatabase.create(app, name)
        try {
            prior.journal().save(Weight(day, 6147, 1000))
            prior.memos().save(Memo(id="memo", title="原文"))
            prior.openHelper.writableDatabase.apply {
                execSQL("DROP TABLE extra_records")
                version = 14
            }
        } finally { prior.close() }
        val db = TodoDatabase.create(app, name)
        try {
            assertTrue(db.extras().list("memo").isEmpty())
            assertEquals(6147, db.journal().weight(day)?.tenths)
            assertEquals("原文", db.memos().get("memo")?.title)
            val repo = BackupRepository(db)
            val envelope = JSONObject(repo.export("2.0"))
            assertEquals(11, envelope.getInt("formatVersion"))
            assertEquals(15, envelope.getInt("schemaVersion"))
            val data = envelope.getJSONObject("data")
            data.remove("extra_records")
            envelope.put("formatVersion",10).put("schemaVersion",14)
            val old = BackupFormat.decode(envelope.toString())
            db.extras().put(Extra("goal","weight","6200"))
            repo.apply(old,repo.preview(old,RestoreMode.REPLACE),emptyMap())
            assertTrue(db.extras().list("goal").isEmpty())
            assertEquals(6147, db.journal().weight(day)?.tenths)
            envelope.put("formatVersion",9).put("schemaVersion",13)
            data.getJSONArray("weights").getJSONObject(0).put("tenths",614)
            val oneDecimal = BackupFormat.decode(envelope.toString())
            assertEquals(6140,oneDecimal.data.rows("weights").single().int("tenths"))
        } finally { db.close() }
    }

    @Test fun compositeKeyAndConflictProtection() = runBlocking {
        val db = TodoDatabase.create(RuntimeEnvironment.getApplication(),"extras.db")
        try {
            val repo = BackupRepository(db)
            val extras = db.extras()
            val rows = listOf(
                Extra("goal","weight","6025"),
                Extra("memo","memo","""{"tags":["学习"],"pinned":true,"favorite":false,"trashed":false}"""),
                Extra("source","task","memo"),
                Extra("picks",day.toString(),"""["task"]"""),
                Extra("slot","task","""{"day":"$day","time":"14:00"}"""),
                Extra("estimate","task","30"),
                Extra("tagColor","tag","3"),
                Extra("focus","session","""{"taskId":"task","mode":"COUNTDOWN","slices":[[1000,60000]]}"""),
                Extra("template","tree","""[{"title":"论文","notes":"","parent":-1,"offset":0,"time":"","minutes":25,"tags":[]}]""")
            )
            rows.forEach { extras.put(it) }
            assertEquals("30",extras.watch("estimate").first().single().value)
            val encoded = repo.export("2.0")
            val file = BackupFormat.decode(encoded)
            val changed = Extra("estimate","task","45")
            extras.put(changed)
            val merge = repo.preview(file,RestoreMode.MERGE)
            val conflict = merge.plan.conflicts.single()
            assertTrue(runCatching { repo.apply(file,merge,emptyMap()) }.isFailure)
            extras.delete("source","task")
            assertTrue(runCatching { repo.apply(file,merge,mapOf(conflict.id to BackupChoice.FILE)) }.isFailure)
            assertEquals(changed, extras.get("estimate","task"))
            val refreshed = repo.preview(file, RestoreMode.MERGE)
            repo.apply(file,refreshed,mapOf(conflict.id to BackupChoice.FILE))
            for(row in rows) assertEquals(row,extras.get(row.kind,row.id))
            val invalid = JSONObject(encoded)
            val array = invalid.getJSONObject("data").getJSONArray("extra_records")
            val goal = (0 until array.length()).map { array.getJSONObject(it) }.single { it.getString("kind")=="goal" }
            goal.put("value","0")
            assertTrue(runCatching { BackupFormat.decode(invalid.toString()) }.isFailure)
            extras.clear("estimate")
            assertTrue(extras.list("estimate").isEmpty())
            assertNotNull(extras.get("source","task"))
        } finally { db.close() }
    }
}
