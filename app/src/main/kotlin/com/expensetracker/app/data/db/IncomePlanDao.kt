package com.expensetracker.app.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface IncomePlanDao {
    /**
     * Earliest first. The planner takes the last phase that covers a given month, so a later
     * phase overlapping an earlier one is the one that applies — which only works if they
     * arrive in order. startMonth is stored as "2027-03", where text order is date order.
     */
    @Query("SELECT * FROM income_phases ORDER BY startMonth ASC, sortOrder ASC")
    fun observePhases(): Flow<List<IncomePhaseEntity>>

    @Query("SELECT * FROM income_plan_settings WHERE id = 1 LIMIT 1")
    fun observeSettings(): Flow<IncomePlanSettingsEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPhase(phase: IncomePhaseEntity)

    @Delete
    suspend fun deletePhase(phase: IncomePhaseEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSettings(settings: IncomePlanSettingsEntity)

    @Query("SELECT COUNT(*) FROM income_phases")
    suspend fun phaseCount(): Int
}
