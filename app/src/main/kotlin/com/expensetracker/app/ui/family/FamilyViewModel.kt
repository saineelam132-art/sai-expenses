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
import com.expensetracker.app.data.db.TransactionEntity
import com.expensetracker.app.data.db.evaluateAsOf
import com.expensetracker.app.diagnostics.CrashLog
import com.expensetracker.core.debt.Accrual
import com.expensetracker.core.debt.CashFlow
import com.expensetracker.core.debt.DebtPlanComparison
import com.expensetracker.core.debt.DebtPlanner
import com.expensetracker.core.debt.PlannedDebt
import com.expensetracker.core.model.TransactionKind
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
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

/**
 * The payoff plan, built from the family debts and from what this app already knows about income
 * and spending. Null while there is nothing to plan — no debts, or not enough transaction history
 * to estimate a monthly surplus from.
 */
data class DebtPlanState(
    val comparison: DebtPlanComparison,
    val monthsOfHistory: Int,
)

data class FamilyUiState(
    val plan: DebtPlanState? = null,
    val holderSummaries: List<HolderDebtSummary> = emptyList(),
    val combinedFamilyPayable: BigDecimal = BigDecimal.ZERO,
    val sisterExpenses: List<SisterExpenseEntity> = emptyList(),
    val sisterThisMonthTotal: BigDecimal = BigDecimal.ZERO,
    val sisterAllTimeTotal: BigDecimal = BigDecimal.ZERO,
)

class FamilyViewModel(private val app: ExpenseTrackerApp) : ViewModel() {

    private val familyDao = app.database.familyDao()

    /** How far back to average income and spending. Long enough to smooth a month with an
     * unusual bill in it, short enough to still reflect how things are now. */
    private val historyMonths = 6L

    val uiState: StateFlow<FamilyUiState> = combine(
        familyDao.observeAllDebts(),
        familyDao.observeAllSisterExpenses(),
        app.database.transactionDao().observeBetween(
            LocalDate.now().minusMonths(historyMonths).atStartOfDay(),
            LocalDate.now().plusDays(1).atStartOfDay(),
        ),
    ) { debts, sisterList, recentTransactions ->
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
            plan = buildPlan(debts, recentTransactions, today),
            holderSummaries = summaries,
            combinedFamilyPayable = combined,
            sisterExpenses = sisterList,
            sisterThisMonthTotal = sisterMonth,
            sisterAllTimeTotal = sisterAll,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), FamilyUiState())

    /**
     * Turns the stored debts and the last few months of transactions into a payoff plan.
     *
     * The surplus is measured rather than asked for: this app already records every salary credit
     * and every expense, so averaging them over [historyMonths] gives a figure grounded in what
     * actually happens instead of what someone estimates when asked. Loan repayments are left out
     * of the expense side on purpose — they are what the surplus is *for*, and counting them as a
     * cost would net them out of the money available to pay them.
     */
    private fun buildPlan(
        debts: List<FamilyDebtEntity>,
        recentTransactions: List<TransactionEntity>,
        today: LocalDate,
    ): DebtPlanState? {
        val active = debts.filterNot { it.isSettled }
        if (active.isEmpty()) return null

        val planned = active.map { debt ->
            val valuation = debt.evaluateAsOf(today)
            PlannedDebt(
                id = debt.id,
                name = debt.lenderName,
                holder = debt.holder.displayName,
                // Planned against principal, not principal-plus-accrued: the accrued interest is
                // already-owed arrears, while the thing that compounds from here is the principal.
                principal = valuation.remainingPrincipal,
                annualRatePercent = debt.annualRatePercent(),
                accrual = when (debt.compounding) {
                    InterestCompounding.SIMPLE -> Accrual.SIMPLE
                    InterestCompounding.COMPOUND_YEARLY, InterestCompounding.COMPOUND_MONTHLY -> Accrual.COMPOUNDING
                },
            )
        }

        val earliest = recentTransactions.minOfOrNull { it.transactionDateTime.toLocalDate() }
        val months = if (earliest == null) {
            0
        } else {
            ChronoUnit.MONTHS.between(YearMonth.from(earliest), YearMonth.from(today)).toInt() + 1
        }
        val divisor = BigDecimal.valueOf(months.coerceAtLeast(1).toLong())

        val income = recentTransactions
            .filter { it.kind == TransactionKind.INCOME }
            .fold(BigDecimal.ZERO) { acc, t -> acc + (t.amount ?: BigDecimal.ZERO) }
        val spending = recentTransactions
            .filter { it.kind.isSpending }
            .fold(BigDecimal.ZERO) { acc, t -> acc + (t.amount ?: BigDecimal.ZERO) }

        val cashFlow = CashFlow(
            monthlyIncome = income.divide(divisor, 2, RoundingMode.HALF_UP),
            monthlyExpenses = spending.divide(divisor, 2, RoundingMode.HALF_UP),
        )

        return DebtPlanState(
            comparison = DebtPlanner.compare(planned, cashFlow),
            monthsOfHistory = months,
        )
    }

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