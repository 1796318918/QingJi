package com.chimafok.todo.data

import androidx.room.*
import java.util.UUID
import kotlinx.coroutines.flow.Flow

@Entity(tableName="memos")
data class Memo(
    @PrimaryKey val id:String=UUID.randomUUID().toString(),
    val title:String="", val body:String="",
    val createdAt:Long=System.currentTimeMillis(), val updatedAt:Long=createdAt
) {
    companion object { const val TITLE=200; const val BODY=200_000 }
    val label:String get() = title.trim().ifEmpty { body.trim().substringBefore('\n').take(32).ifEmpty { "无标题" } }
}

@Dao
interface MemoDao {
    @Query("SELECT * FROM memos ORDER BY updatedAt DESC, id")
    fun all():Flow<List<Memo>>
    @Query("SELECT * FROM memos WHERE id=:id")
    suspend fun get(id:String):Memo?
    @Upsert suspend fun save(memo:Memo)
    @Delete suspend fun delete(memo:Memo)
}
