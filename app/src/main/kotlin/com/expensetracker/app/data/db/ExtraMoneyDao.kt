package com.expensetracker.app.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ExtraMoneyDao {
    @Query("SELECT * FROM extra_money ORDER BY receivedOn DESC, createdAtMillis DESC")
    fun observeAll(): Flow<List<ExtraMoneyEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ExtraMoneyEntity)

    @Delete
    suspend fun delete(entry: ExtraMoneyEntity)
}
