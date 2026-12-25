package com.expensetracker.app.ui.family

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.data.db.DebtHolder
import com.expensetracker.app.data.db.DebtValuation
import com.expensetracker.app.data.db.FamilyDebtEntity
import com.expensetracker.app.data.db.InterestCompounding
import com.expensetracker.app.data.db.InterestRateMode
import com.expensetracker.app.data.db.SisterExpenseEntity
import com.expensetracker.app.data.db.evaluateAsOf
import com.expensetracker.app.diagnostics.CrashLog
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

data class EvaluatedDebt(
    val debt: FamilyDebtEntity,
    val valuation: DebtValuation,
)

data class HolderDebtSummary(
    val holder: DebtHolder,
    val debts: List<EvaluatedDebt>,
    val totalPrincipal: BigDecimal,
    val totalAccruedInterest: BigDecimal,
    val totalPayableNow: BigDecimal,
)

data class FamilyUiState(
    val holderSummaries: List<HolderDebtSummary> = emptyList(),
    val combinedFamilyPayable: BigDecimal = BigDecimal.ZERO,
    val sisterExpenses: List<SisterExpenseEntity> = emptyList(),
    val sisterThisMonthTotal: BigDecimal = BigDecimal.ZERO,
    val sisterAllTimeTotal: BigDecimal = BigDecimal.ZERO,
)

class FamilyViewModel(private val app: ExpenseTrackerApp) : ViewModel() {

    private val familyDao = app.database.familyDao()

    val uiState: StateFlow<FamilyUiState> = combine(
        familyDao.observeAllDebts(),
        familyDao.observeAllSisterExpenses(),
    ) { debts, sisterList ->
        val today = LocalDate.now()
        val currentYm = YearMonth.from(today)

        val summaries = DebtHolder.entries.map { holder ->
            val evaluated = debts
                .filter { it.holder == holder }
                .map { EvaluatedDebt(it, it.evaluateAsOf(today)) }
            val active = evaluated.filter { !it.debt.isSettled }
            HolderDebtSummary(
                holder = holder,
                debts = evaluated,
                totalPrincipal = active.fold(BigDecimal.ZERO) { acc, item -> acc + item.valuation.remainingPrincipal },
                totalAccruedInterest = active.fold(BigDecimal.ZERO) { acc, item -> acc + item.valuation.accruedInterest },
                totalPayableNow = active.fold(BigDecimal.ZERO) { acc, item -> acc + item.valuation.totalPayableToday },
            )
        }

        val combined = summaries.fold(BigDecimal.ZERO) { acc, s -> acc + s.totalPayableNow }
        val sisterMonth = sisterList
            .filter { YearMonth.from(it.date) == currentYm }
            .fold(BigDecimal.ZERO) { acc, e -> acc + e.amount }
        val sisterAll = sisterList.fold(BigDecimal.ZERO) { acc, e -> acc + e.amount }

        FamilyUiState(
            holderSummaries = summaries,
            combinedFamilyPayable = combined,
            sisterExpenses = sisterList,
            sisterThisMonthTotal = sisterMonth,
            sisterAllTimeTotal = sisterAll,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), FamilyUiState())

    fun addDebt(
        holder: DebtHolder,
        lenderName: String,
        principal: BigDecimal,
        startDate: LocalDate,
        rateValue: BigDecimal,
        rateMode: InterestRateMode,
        compounding: InterestCompounding,
        notes: String?,
    ) {
        viewModelScope.launch {
            runCatching {
                familyDao.upsertDebt(
                    FamilyDebtEntity(
                        id = UUID.randomUUID().toString(),
                        holder = holder,
                        lenderName = lenderName.trim(),
                        principalAmount = principal,
                        startDate = startDate,
                        rateValue = rateValue,
                        rateMode = rateMode,
                        compounding = compounding,
                        notes = notes?.takeIf { it.isNotBlank() },
                    ),
                )
            }.onFailure { CrashLog.record(app, "addDebt", it) }
        }
    }

    fun recordRepayment(debt: FamilyDebtEntity, paymentAmount: BigDecimal) {
        viewModelScope.launch {
            runCatching {
                val newRepaid = debt.repaidAmount + paymentAmount
                val settled = newRepaid >= debt.principalAmount
                familyDao.upsertDebt(
                    debt.copy(
                        repaidAmount = newRepaid,
                        isSettled = settled,
                    ),
                )
            }.onFailure { CrashLog.record(app, "recordRepayment", it) }
        }
    }

    fun toggleSettled(debt: FamilyDebtEntity) {
        viewModelScope.launch {
            runCatching { familyDao.upsertDebt(debt.copy(isSettled = !debt.isSettled)) }
                .onFailure { CrashLog.record(app, "toggleSettled", it) }
        }
    }

    fun deleteDebt(debt: FamilyDebtEntity) {
        viewModelScope.launch {
            runCatching { familyDao.deleteDebt(debt) }
                .onFailure { CrashLog.record(app, "deleteDebt", it) }
        }
    }

    fun addSisterExpense(title: String, amount: BigDecimal, date: LocalDate, notes: String?) {
        viewModelScope.launch {
            runCatching {
                familyDao.upsertSisterExpense(
                    SisterExpenseEntity(
                        id = UUID.randomUUID().toString(),
                        title = title.trim(),
                        amount = amount,
                        date = date,
                        notes = notes?.takeIf { it.isNotBlank() },
                    ),
                )
            }.onFailure { CrashLog.record(app, "addSisterExpense", it) }
        }
    }

    fun deleteSisterExpense(expense: SisterExpenseEntity) {
        viewModelScope.launch {
            runCatching { familyDao.deleteSisterExpense(expense) }
                .onFailure { CrashLog.record(app, "deleteSisterExpense", it) }
        }
    }
}