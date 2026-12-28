package com.expensetracker.app.ui.income

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.data.db.IncomePhaseEntity
import com.expensetracker.app.data.db.IncomePlanSettingsEntity
import com.expensetracker.app.diagnostics.CrashLog
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth
import java.util.UUID

/** One phase as the editor shows it, with the arithmetic already done. */
data class PhaseRow(
    val phase: IncomePhaseEntity,
    val surplus: BigDecimal,
)

data class IncomePlanUiState(
    val phases: List<PhaseRow> = emptyList(),
    val monthlyLivingCost: BigDecimal = BigDecimal.ZERO,
    val monthlyBuffer: BigDecimal = BigDecimal.ZERO,
    val cushionTarget: BigDecimal = BigDecimal.ZERO,
    val cushionSaved: BigDecimal = BigDecimal.ZERO,
    val hasSettings: Boolean = false,
) {
    val isComplete: Boolean get() = phases.isNotEmpty() && hasSettings
}

/**
 * The income and living cost the payoff plan is built from.
 *
 * Everything here is typed in by the user and stored only on the device. Nothing is derived from
 * recorded transactions: those answer "what happened", and a plan needs "what is about to
 * happen", which only the user knows.
 */
class IncomePlanViewModel(private val app: ExpenseTrackerApp) : ViewModel() {

    private val dao = app.database.incomePlanDao()

    val uiState: StateFlow<IncomePlanUiState> = combine(
        dao.observePhases(),
        dao.observeSettings(),
    ) { phases, settings ->
        val living = settings?.monthlyLivingCost ?: BigDecimal.ZERO
        val buffer = settings?.monthlyBuffer ?: BigDecimal.ZERO
        IncomePlanUiState(
            phases = phases.map { phase ->
                PhaseRow(
                    phase = phase,
                    surplus = (phase.monthlyIncome - living - buffer).setScale(2, RoundingMode.HALF_UP),
                )
            },
            monthlyLivingCost = living,
            monthlyBuffer = buffer,
            cushionTarget = settings?.cushionTarget ?: BigDecimal.ZERO,
            cushionSaved = settings?.cushionSaved ?: BigDecimal.ZERO,
            hasSettings = settings != null,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), IncomePlanUiState())

    fun saveLivingCost(
        livingCost: BigDecimal,
        buffer: BigDecimal,
        cushionTarget: BigDecimal,
        cushionSaved: BigDecimal,
    ) {
        viewModelScope.launch {
            runCatching {
                dao.upsertSettings(
                    IncomePlanSettingsEntity(
                        monthlyLivingCost = livingCost.max(BigDecimal.ZERO),
                        monthlyBuffer = buffer.max(BigDecimal.ZERO),
                        cushionTarget = cushionTarget.max(BigDecimal.ZERO),
                        cushionSaved = cushionSaved.max(BigDecimal.ZERO),
                    ),
                )
            }.onFailure { CrashLog.record(app, "saveLivingCost", it) }
        }
    }

    /** Adds a phase, or replaces one when [existing] is given. */
    fun savePhase(
        existing: IncomePhaseEntity?,
        label: String,
        monthlyIncome: BigDecimal,
        startMonth: YearMonth,
        endMonth: YearMonth?,
    ) {
        viewModelScope.launch {
            runCatching {
                dao.upsertPhase(
                    IncomePhaseEntity(
                        id = existing?.id ?: UUID.randomUUID().toString(),
                        label = label.trim().ifEmpty { "Income" },
                        monthlyIncome = monthlyIncome.max(BigDecimal.ZERO),
                        startMonth = startMonth,
                        // An end before the start is a typo, not an instruction.
                        endMonth = endMonth?.takeIf { it >= startMonth },
                        sortOrder = existing?.sortOrder ?: dao.phaseCount(),
                    ),
                )
            }.onFailure { CrashLog.record(app, "savePhase", it) }
        }
    }

    fun deletePhase(phase: IncomePhaseEntity) {
        viewModelScope.launch {
            runCatching { dao.deletePhase(phase) }
                .onFailure { CrashLog.record(app, "deletePhase", it) }
        }
    }
}
