package com.expensetracker.app.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface FamilyDao {
    @Query("SELECT * FROM family_debts ORDER BY isSettled ASC, startDate ASC")
    fun observeAllDebts(): Flow<List<FamilyDebtEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDebt(debt: FamilyDebtEntity)

    @Delete
    suspend fun deleteDebt(debt: FamilyDebtEntity)

    @Query("SELECT * FROM sister_expenses ORDER BY date DESC, createdAtMillis DESC")
    fun observeAllSisterExpenses(): Flow<List<SisterExpenseEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSisterExpense(expense: SisterExpenseEntity)

    @Delete
    suspend fun deleteSisterExpense(expense: SisterExpenseEntity)
}