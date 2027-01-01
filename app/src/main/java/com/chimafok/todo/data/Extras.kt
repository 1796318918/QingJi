package com.chimafok.todo.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Portable app data only. Device credentials and active notification state stay outside this table. */
@Entity(tableName = "extra_records", primaryKeys = ["kind", "id"])
data class Extra(val kind: String, val id: String, val value: String)

@Dao
interface ExtraDao {
    @Query("SELECT * FROM extra_records WHERE kind=:kind ORDER BY id")
    fun watch(kind: String): Flow<List<Extra>>

    @Query("SELECT * FROM extra_records WHERE kind=:kind ORDER BY id")
    suspend fun list(kind: String): List<Extra>

    @Query("SELECT * FROM extra_records WHERE kind=:kind AND id=:id")
    suspend fun get(kind: String, id: String): Extra?

    @Upsert suspend fun put(row: Extra)

    @Query("DELETE FROM extra_records WHERE kind=:kind AND id=:id")
    suspend fun delete(kind: String, id: String)

    @Query("DELETE FROM extra_records WHERE kind=:kind")
    suspend fun clear(kind: String)
}
