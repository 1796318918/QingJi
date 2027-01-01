package com.chimafok.todo.memo

import androidx.room.withTransaction
import com.chimafok.todo.data.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

internal data class NoteFlags(
    val tags:List<String> = emptyList(),
    val pinned:Boolean=false,
    val favorite:Boolean=false,
    val trashed:Boolean=false
) {
    fun extra(id:String)=Extra("memo",id,JSONObject().put("tags",JSONArray(tags))
        .put("pinned",pinned).put("favorite",favorite).put("trashed",trashed).toString())

    companion object {
        fun read(value:String?):NoteFlags {
            if(value==null) return NoteFlags()
            val data=JSONObject(value)
            val tags=data.optJSONArray("tags")
            return NoteFlags(tags?.let { List(it.length(),it::getString) }.orEmpty(),
                data.optBoolean("pinned"),data.optBoolean("favorite"),data.optBoolean("trashed"))
        }
    }
}

internal class Notes(private val db:TodoDatabase) {
    private val dao=db.memos()
    private val extras=db.extras()
    val flags=extras.watch("memo").map { rows -> rows.associate { it.id to NoteFlags.read(it.value) } }
    val library=combine(dao.all(),flags) { notes,prefs ->
        notes.map { it to (prefs[it.id] ?: NoteFlags()) }.sortedByDescending { it.second.pinned }
    }
    fun linked(id:String)=combine(extras.watch("source"),db.journal().entries()) { links,entries ->
        val ids=links.filter { it.value==id }.map { it.id }.toSet()
        entries.filter { it.task.id in ids }
    }
    suspend fun getFlags(id:String)=NoteFlags.read(extras.get("memo",id)?.value)

    suspend fun change(saved:Memo,action:(NoteFlags)->NoteFlags)=db.withTransaction {
        val id=saved.id
        val before=getFlags(id)
        val after=action(before)
        require(after.tags.size<=12 && after.tags.all { it.length in 1..32 })
        if(dao.get(id)==null) {
            require(!before.trashed)
            dao.save(saved)
        }
        extras.put(after.extra(id))
    }

    suspend fun purge(saved:Memo)=db.withTransaction {
        require(getFlags(saved.id).trashed && dao.get(saved.id)==saved)
        for(source in extras.list("source")) {
            if(source.value==saved.id) extras.delete("source",source.id)
        }
        extras.delete("memo",saved.id)
        dao.delete(saved)
    }
}
