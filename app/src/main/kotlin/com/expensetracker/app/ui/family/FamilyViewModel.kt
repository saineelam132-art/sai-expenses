package com.expensetracker.app.ui.family

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.data.db.DebtHolder
import com.expensetracker.app.data.db.DebtValuation
import com.expensetracker.app.data.db.DebtFlexibility
import com.expensetracker.app.data.db.FamilyDebtEntity
import com.expensetracker.app.data.db.IncomePhaseEntity
import com.expensetracker.app.data.db.IncomePlanSettingsEntity
import com.expensetracker.app.data.db.InterestCompounding
import com.expensetracker.app.data.db.InterestRateMode
import com.expensetracker.app.data.db.LenderType
import com.expensetracker.app.data.db.SisterExpenseEntity
import com.expensetracker.app.data.db.TransactionEntity
import com.expensetracker.app.data.db.evaluateAsOf
import com.expensetracker.app.diagnostics.CrashLog
import com.expensetracker.core.debt.Accrual
import com.expensetracker.core.debt.DebtPlanComparison
import com.expensetracker.core.debt.DebtPlanner
import com.expensetracker.core.debt.IncomePhase
import com.expensetracker.core.debt.IncomePlan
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
 * The payoff plan, built from the debts and from the income the user entered.
 *
 * Null while there is nothing to plan: no debts, or no income phases yet. The second case is not
 * an error — it is the app not having been told something only the user knows — so the Family tab
 * asks for it instead of estimating.
 */
data class DebtPlanState(
    val comparison: DebtPlanComparison,
    val planStartMonth: YearMonth,
)

/**
 * The optional reality check: what was actually recorded last full month, next to what the plan
 * assumes. It never feeds the plan — it only lets the user see when the entered figures have
 * drifted from life and need editing.
 */
data class ActualVsPlanned(
    val month: YearMonth,
    val actualIncome: BigDecimal,
    val actualSpending: BigDecimal,
    val plannedIncome: BigDecimal,
    val plannedSpending: BigDecimal,
) {
    val incomeGap: BigDecimal get() = (actualIncome - plannedIncome).setScale(2, RoundingMode.HALF_UP)
    val spendingGap: BigDecimal get() = (actualSpending - plannedSpending).setScale(2, RoundingMode.HALF_UP)

    /** Worth showing only once something is meaningfully off; small noise is not news. */
    val isWorthShowing: Boolean
        get() = actualIncome > BigDecimal.ZERO &&
            (incomeGap.abs() >= NOTICEABLE || spendingGap.abs() >= NOTICEABLE)

    private companion object {
        val NOTICEABLE: BigDecimal = BigDecimal("2000")
    }
}

data class FamilyUiState(
    val plan: DebtPlanState? = null,
    /** True when there are debts to plan but no income has been entered yet. */
    val needsIncomePlan: Boolean = false,
    val actualVsPlanned: ActualVsPlanned? = null,
    val holderSummaries: List<HolderDebtSummary> = emptyList(),
    val combinedFamilyPayable: BigDecimal = BigDecimal.ZERO,
    val sisterExpenses: List<SisterExpenseEntity> = emptyList(),
    val sisterThisMonthTotal: BigDecimal = BigDecimal.ZERO,
    val sisterAllTimeTotal: BigDecimal = BigDecimal.ZERO,
)

/**
 * Everything the add-debt form collects, in one object.
 *
 * A debt now carries enough detail — a due date, an instalment, what paying early or late costs
 * — that passing it as a dozen positional arguments would be a bug waiting to happen.
 */
data class DebtDraft(
    val lenderName: String,
    val principal: BigDecimal,
    val startDate: LocalDate,
    val rateValue: BigDecimal,
    val rateMode: InterestRateMode,
    val compounding: InterestCompounding,
    val lenderType: LenderType = LenderType.INFORMAL,
    val flexibility: DebtFlexibility = DebtFlexibility.FLEXIBLE,
    val dueDate: LocalDate? = null,
    val tenureMonths: Int? = null,
    val minimumPayment: BigDecimal? = null,
    val prepaymentChargePercent: Double = 0.0,
    val latePenaltyAmount: BigDecimal = BigDecimal.ZERO,
    val interestPaidAmount: BigDecimal = BigDecimal.ZERO,
    val notes: String? = null,
)

class FamilyViewModel(private val app: ExpenseTrackerApp) : ViewModel() {

    private val familyDao = app.database.familyDao()
    private val incomePlanDao = app.database.incomePlanDao()

    /** How far back the optional actual-vs-planned check looks. It never feeds the plan. */
    private val historyMonths = 2L

    val uiState: StateFlow<FamilyUiState> = combine(
        familyDao.observeAllDebts(),
        familyDao.observeAllSisterExpenses(),
        incomePlanDao.observePhases(),
        incomePlanDao.observeSettings(),
        app.database.transactionDao().observeBetween(
            LocalDate.now().minusMonths(historyMonths).withDayOfMonth(1).atStartOfDay(),
            LocalDate.now().plusDays(1).atStartOfDay(),
        ),
    ) { debts, sisterList, phases, incomeSettings, recentTransactions ->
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

        val hasActiveDebts = debts.any { !it.isSettled }
        val income = toIncomePlan(phases, incomeSettings)

        FamilyUiState(
            plan = if (income == null) null else buildPlan(debts, income, today),
            needsIncomePlan = hasActiveDebts && income == null,
            actualVsPlanned = income?.let { actualVsPlanned(it, recentTransactions, currentYm) },
            holderSummaries = summaries,
            combinedFamilyPayable = combined,
            sisterExpenses = sisterList,
            sisterThisMonthTotal = sisterMonth,
            sisterAllTimeTotal = sisterAll,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), FamilyUiState())

    /**
     * The entered income, or null when there is not enough of it to plan from.
     *
     * A living cost of zero with no row saved is "not answered yet", not "I live for free", so an
     * absent settings row means no plan rather than a plan with an inflated surplus.
     */
    private fun toIncomePlan(
        phases: List<IncomePhaseEntity>,
        settings: IncomePlanSettingsEntity?,
    ): IncomePlan? {
        if (phases.isEmpty() || settings == null) return null
        return IncomePlan(
            phases = phases.map { entity ->
                IncomePhase(
                    label = entity.label,
                    monthlyIncome = entity.monthlyIncome,
                    startMonth = entity.startMonth,
                    endMonth = entity.endMonth,
                )
            },
            monthlyLivingCost = settings.monthlyLivingCost,
            monthlyBuffer = settings.monthlyBuffer,
        )
    }

    /**
     * Turns the stored debts and the entered income into a payoff plan.
     *
     * Each debt carries its own rate through to the planner; nothing here assumes they share one.
     * The plan runs against the remaining principal rather than principal-plus-accrued, because
     * accrued interest is already-owed arrears while the thing that grows from here is the
     * principal.
     */
    private fun buildPlan(
        debts: List<FamilyDebtEntity>,
        income: IncomePlan,
        today: LocalDate,
    ): DebtPlanState? {
        val active = debts.filterNot { it.isSettled }
        if (active.isEmpty()) return null

        val planned = active.map { debt ->
            val valuation = debt.evaluateAsOf(today)
            val compounds = debt.compounding != InterestCompounding.SIMPLE
            PlannedDebt(
                id = debt.id,
                name = debt.lenderName,
                holder = debt.holder.displayName,
                // On a compounding loan the interest already run up has joined the principal and
                // keeps earning, so it goes in as principal. On a simple one it sits as arrears:
                // owed in full, but not itself earning. Either way it is carried in, because
                // planning against the bare principal would give a payoff date that cannot happen.
                principal = if (compounds) valuation.totalPayableToday else valuation.remainingPrincipal,
                openArrears = if (compounds) BigDecimal.ZERO else valuation.accruedInterest,
                annualRatePercent = debt.annualRatePercent(),
                accrual = if (compounds) Accrual.COMPOUNDING else Accrual.SIMPLE,
            )
        }

        val startMonth = YearMonth.from(today)
        return DebtPlanState(
            comparison = DebtPlanner.compare(planned, income, startMonth),
            planStartMonth = startMonth,
        )
    }

    /**
     * Last full month's recorded income and spending against what the plan assumes.
     *
     * Deliberately read-only: it exists so the user can notice their entered figures have gone
     * stale, not so the app can quietly overwrite them. Loan repayments are excluded from the
     * spending side — they are what the surplus is *for*, and counting them as living cost would
     * net them out of the money available to pay them.
     */
    private fun actualVsPlanned(
        income: IncomePlan,
        recentTransactions: List<TransactionEntity>,
        currentMonth: YearMonth,
    ): ActualVsPlanned? {
        val lastMonth = currentMonth.minusMonths(1)
        val inMonth = recentTransactions.filter {
            YearMonth.from(it.transactionDateTime.toLocalDate()) == lastMonth
        }
        if (inMonth.isEmpty()) return null

        val actualIncome = inMonth
            .filter { it.kind == TransactionKind.INCOME }
            .fold(BigDecimal.ZERO) { acc, t -> acc + (t.amount ?: BigDecimal.ZERO) }
        val actualSpending = inMonth
            .filter { it.kind.isSpending }
            .fold(BigDecimal.ZERO) { acc, t -> acc + (t.amount ?: BigDecimal.ZERO) }

        return ActualVsPlanned(
            month = lastMonth,
            actualIncome = actualIncome.setScale(2, RoundingMode.HALF_UP),
            actualSpending = actualSpending.setScale(2, RoundingMode.HALF_UP),
            plannedIncome = income.incomeFor(lastMonth),
            plannedSpending = (income.monthlyLivingCost + income.monthlyBuffer)
                .setScale(2, RoundingMode.HALF_UP),
        )
    }

    fun addDebt(holder: DebtHolder, draft: DebtDraft) {
        viewModelScope.launch {
            runCatching {
                familyDao.upsertDebt(
                    FamilyDebtEntity(
                        id = UUID.randomUUID().toString(),
                        holder = holder,
                        lenderName = draft.lenderName.trim(),
                        principalAmount = draft.principal,
                        interestPaidAmount = draft.interestPaidAmount,
                        startDate = draft.startDate,
                        dueDate = draft.dueDate,
                        tenureMonths = draft.tenureMonths,
                        rateValue = draft.rateValue,
                        rateMode = draft.rateMode,
                        compounding = draft.compounding,
                        lenderType = draft.lenderType,
                        flexibility = draft.flexibility,
                        minimumPayment = draft.minimumPayment,
                        prepaymentChargePercent = draft.prepaymentChargePercent,
                        latePenaltyAmount = draft.latePenaltyAmount,
                        notes = draft.notes?.takeIf { it.isNotBlank() },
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