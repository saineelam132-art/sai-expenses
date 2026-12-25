package com.expensetracker.app.ui.family

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.data.db.DebtFlexibility
import com.expensetracker.app.data.db.DebtHolder
import com.expensetracker.app.data.db.DebtValuation
import com.expensetracker.app.data.db.FamilyDebtEntity
import com.expensetracker.app.data.db.IncomePhaseEntity
import com.expensetracker.app.data.db.IncomePlanSettingsEntity
import com.expensetracker.app.data.db.InterestCompounding
import com.expensetracker.app.data.db.InterestRateMode
import com.expensetracker.app.data.db.LenderType
import com.expensetracker.app.data.db.SisterExpenseEntity
import com.expensetracker.app.data.db.TransactionEntity
import com.expensetracker.app.data.db.annualRatePercent
import com.expensetracker.app.data.db.evaluateAsOf
import com.expensetracker.app.data.db.resolvedDueDate
import com.expensetracker.app.diagnostics.CrashLog
import com.expensetracker.core.debt.Accrual
import com.expensetracker.core.debt.DebtOwner
import com.expensetracker.core.debt.DebtPlanComparer
import com.expensetracker.core.debt.DebtPlanComparison
import com.expensetracker.core.debt.Flexibility
import com.expensetracker.core.debt.IncomePhase
import com.expensetracker.core.debt.IncomePlan
import com.expensetracker.core.debt.LenderKind
import com.expensetracker.core.debt.PlanWeights
import com.expensetracker.core.debt.PlannedDebt
import com.expensetracker.core.debt.RatioThresholds
import com.expensetracker.core.debt.WhatIf
import com.expensetracker.core.model.TransactionKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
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
    /** What the chosen plan asks for each month across this person's debts, at today's balances. */
    val monthlyPayment: BigDecimal,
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
    val comparison: DebtPlanComparison? = null,
    val planStartMonth: YearMonth = YearMonth.now(),
    /** True when there are debts to plan but no income has been entered yet. */
    val needsIncomePlan: Boolean = false,
    val actualVsPlanned: ActualVsPlanned? = null,
    val weights: PlanWeights = PlanWeights.DEFAULT,
    val thresholds: RatioThresholds = RatioThresholds(),
    val whatIf: WhatIf = WhatIf.NONE,
    val holderSummaries: List<HolderDebtSummary> = emptyList(),
    val combinedFamilyPayable: BigDecimal = BigDecimal.ZERO,
    val sisterExpenses: List<SisterExpenseEntity> = emptyList(),
    val sisterThisMonthTotal: BigDecimal = BigDecimal.ZERO,
    val sisterAllTimeTotal: BigDecimal = BigDecimal.ZERO,
)

/** Everything the add-debt form collects, in one object. */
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

/** The stored knobs that shape the comparison, gathered so they can be combined as one flow. */
private data class PlanTuning(
    val weights: PlanWeights,
    val thresholds: RatioThresholds,
)

/** The stored facts the comparison is built from, likewise. */
private data class PlanInputs(
    val debts: List<FamilyDebtEntity>,
    val sisterExpenses: List<SisterExpenseEntity>,
    val phases: List<IncomePhaseEntity>,
    val incomeSettings: IncomePlanSettingsEntity?,
    val recentTransactions: List<TransactionEntity>,
)

class FamilyViewModel(private val app: ExpenseTrackerApp) : ViewModel() {

    private val familyDao = app.database.familyDao()
    private val incomePlanDao = app.database.incomePlanDao()
    private val settings = app.settingsRepository

    /** How far back the optional actual-vs-planned check looks. It never feeds the plan. */
    private val historyMonths = 2L

    /**
     * The what-if scenario, held here rather than stored.
     *
     * It is a question being asked, not a fact about the user's life, so it resets when the
     * screen goes away. Saving it would quietly turn "what if I got a bonus" into "I get a
     * bonus", which is exactly the kind of wrong a payoff plan must not be.
     */
    private val whatIfFlow = MutableStateFlow(WhatIf.NONE)

    private val tuningFlow = combine(
        settings.ratioAmberThreshold,
        settings.ratioRedThreshold,
        settings.planWeights,
    ) { amber, red, stored ->
        PlanTuning(
            weights = weightsFrom(stored),
            thresholds = RatioThresholds(amber = amber, red = red),
        )
    }

    private val inputsFlow = combine(
        familyDao.observeAllDebts(),
        familyDao.observeAllSisterExpenses(),
        incomePlanDao.observePhases(),
        incomePlanDao.observeSettings(),
        app.database.transactionDao().observeBetween(
            LocalDate.now().minusMonths(historyMonths).withDayOfMonth(1).atStartOfDay(),
            LocalDate.now().plusDays(1).atStartOfDay(),
        ),
    ) { debts, sisterList, phases, incomeSettings, recent ->
        PlanInputs(debts, sisterList, phases, incomeSettings, recent)
    }

    /**
     * Eight plans, each simulated month by month, rebuilt whenever anything changes — including
     * on every drag of a what-if slider. That is far too much arithmetic for the main thread, so
     * it runs on [Dispatchers.Default]; conflation then drops the intermediate slider positions
     * nobody sees anyway.
     */
    val uiState: StateFlow<FamilyUiState> =
        combine(inputsFlow, tuningFlow, whatIfFlow) { inputs, tuning, whatIf ->
            buildState(inputs, tuning, whatIf)
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), FamilyUiState())

    private fun buildState(
        inputs: PlanInputs,
        tuning: PlanTuning,
        whatIf: WhatIf,
    ): FamilyUiState {
        val today = LocalDate.now()
        val startMonth = YearMonth.from(today)
        val currentYm = startMonth

        val income = toIncomePlan(inputs.phases, inputs.incomeSettings)
        val active = inputs.debts.filterNot { it.isSettled }
        val planned = active.map { it.toPlannedDebt(today) }
        val comparison = if (income != null && planned.isNotEmpty()) {
            DebtPlanComparer.compare(
                debts = planned,
                income = income,
                startMonth = startMonth,
                weights = tuning.weights,
                thresholds = tuning.thresholds,
                whatIf = whatIf,
            )
        } else {
            null
        }

        // What the chosen plan asks for each month, per person, at today's balances. Shown on
        // each person's tab so "my share of this" is answerable without reading the whole table.
        val monthlyByOwner: Map<DebtOwner, BigDecimal> = planned
            .groupBy { it.owner }
            .mapValues { (_, group) ->
                group.fold(BigDecimal.ZERO) { sum, d -> sum + (d.minimumPayment ?: d.monthlyInterest) }
                    .setScale(2, RoundingMode.HALF_UP)
            }

        val summaries = DebtHolder.entries.map { holder ->
            val evaluated = inputs.debts
                .filter { it.holder == holder }
                .map { EvaluatedDebt(it, it.evaluateAsOf(today)) }
            val live = evaluated.filter { !it.debt.isSettled }
            HolderDebtSummary(
                holder = holder,
                debts = evaluated,
                totalPrincipal = live.fold(BigDecimal.ZERO) { acc, item -> acc + item.valuation.remainingPrincipal },
                totalAccruedInterest = live.fold(BigDecimal.ZERO) { acc, item -> acc + item.valuation.accruedInterest },
                totalPayableNow = live.fold(BigDecimal.ZERO) { acc, item -> acc + item.valuation.totalPayableToday },
                monthlyPayment = monthlyByOwner[holder.toOwner()] ?: BigDecimal.ZERO,
            )
        }

        val sisterMonth = inputs.sisterExpenses
            .filter { YearMonth.from(it.date) == currentYm }
            .fold(BigDecimal.ZERO) { acc, e -> acc + e.amount }

        return FamilyUiState(
            comparison = comparison,
            planStartMonth = startMonth,
            needsIncomePlan = planned.isNotEmpty() && income == null,
            actualVsPlanned = income?.let { actualVsPlanned(it, inputs.recentTransactions, currentYm) },
            weights = tuning.weights,
            thresholds = tuning.thresholds,
            whatIf = whatIf,
            holderSummaries = summaries,
            combinedFamilyPayable = summaries.fold(BigDecimal.ZERO) { acc, s -> acc + s.totalPayableNow },
            sisterExpenses = inputs.sisterExpenses,
            sisterThisMonthTotal = sisterMonth,
            sisterAllTimeTotal = inputs.sisterExpenses.fold(BigDecimal.ZERO) { acc, e -> acc + e.amount },
        )
    }

    /**
     * One stored debt as the planner sees it.
     *
     * On a compounding loan the interest already run up has joined the principal and keeps
     * earning, so it goes in as principal. On a simple one it sits as arrears: owed in full, but
     * not itself earning. Either way it is carried in, because planning against the bare
     * principal would give a payoff date that cannot happen.
     */
    private fun FamilyDebtEntity.toPlannedDebt(today: LocalDate): PlannedDebt {
        val valuation = evaluateAsOf(today)
        val compounds = compounding != InterestCompounding.SIMPLE
        return PlannedDebt(
            id = id,
            name = lenderName,
            owner = holder.toOwner(),
            originalPrincipal = principalAmount,
            principal = if (compounds) valuation.totalPayableToday else valuation.remainingPrincipal,
            openArrears = if (compounds) BigDecimal.ZERO else valuation.accruedInterest,
            interestChargedSoFar = valuation.grossAccruedInterest,
            annualRatePercent = annualRatePercent(),
            accrual = if (compounds) Accrual.COMPOUNDING else Accrual.SIMPLE,
            lenderKind = when (lenderType) {
                LenderType.BANK -> LenderKind.BANK
                LenderType.APP -> LenderKind.APP
                LenderType.INFORMAL -> LenderKind.INFORMAL
            },
            flexibility = when (flexibility) {
                DebtFlexibility.FIXED_DEADLINE -> Flexibility.FIXED_DEADLINE
                DebtFlexibility.FLEXIBLE -> Flexibility.FLEXIBLE
            },
            dueMonth = resolvedDueDate()?.let { YearMonth.from(it) },
            minimumPayment = minimumPayment,
            prepaymentChargePercent = prepaymentChargePercent,
            latePenaltyAmount = latePenaltyAmount,
        )
    }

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

        return ActualVsPlanned(
            month = lastMonth,
            actualIncome = inMonth
                .filter { it.kind == TransactionKind.INCOME }
                .fold(BigDecimal.ZERO) { acc, t -> acc + (t.amount ?: BigDecimal.ZERO) }
                .setScale(2, RoundingMode.HALF_UP),
            actualSpending = inMonth
                .filter { it.kind.isSpending }
                .fold(BigDecimal.ZERO) { acc, t -> acc + (t.amount ?: BigDecimal.ZERO) }
                .setScale(2, RoundingMode.HALF_UP),
            plannedIncome = income.incomeFor(lastMonth),
            plannedSpending = (income.monthlyLivingCost + income.monthlyBuffer)
                .setScale(2, RoundingMode.HALF_UP),
        )
    }

    /** Stored weights laid over the defaults, so a factor added later reads back as its default. */
    private fun weightsFrom(stored: Map<String, Double>): PlanWeights =
        stored.entries.fold(PlanWeights.DEFAULT) { weights, (name, value) ->
            PlanWeights.sliders(weights).firstOrNull { it.label == name }
                ?.set?.invoke(weights, value) ?: weights
        }

    // ---- what-if -------------------------------------------------------------------------------

    fun setWhatIf(whatIf: WhatIf) {
        whatIfFlow.value = whatIf
    }

    fun clearWhatIf() {
        whatIfFlow.value = WhatIf.NONE
    }

    // ---- tuning --------------------------------------------------------------------------------

    fun setWeight(label: String, value: Double) {
        viewModelScope.launch {
            runCatching { settings.setPlanWeight(label, value) }
                .onFailure { CrashLog.record(app, "setWeight", it) }
        }
    }

    fun resetWeights() {
        viewModelScope.launch {
            runCatching { settings.resetPlanWeights() }
                .onFailure { CrashLog.record(app, "resetWeights", it) }
        }
    }

    fun setRatioThresholds(amber: Double, red: Double) {
        viewModelScope.launch {
            runCatching { settings.setRatioThresholds(amber, red) }
                .onFailure { CrashLog.record(app, "setRatioThresholds", it) }
        }
    }

    // ---- debts ---------------------------------------------------------------------------------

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
                familyDao.upsertDebt(
                    debt.copy(
                        repaidAmount = newRepaid,
                        isSettled = newRepaid >= debt.principalAmount,
                    ),
                )
            }.onFailure { CrashLog.record(app, "recordRepayment", it) }
        }
    }

    /** Records interest handed over, which comes off the accrued pile rather than the principal. */
    fun recordInterestPayment(debt: FamilyDebtEntity, amount: BigDecimal) {
        viewModelScope.launch {
            runCatching {
                familyDao.upsertDebt(debt.copy(interestPaidAmount = debt.interestPaidAmount + amount))
            }.onFailure { CrashLog.record(app, "recordInterestPayment", it) }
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

    // ---- sister's exam expenses ------------------------------------------------------------------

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

/** The app's own holder enum as the planning module names it. */
fun DebtHolder.toOwner(): DebtOwner = when (this) {
    DebtHolder.FATHER -> DebtOwner.FATHER
    DebtHolder.MOTHER -> DebtOwner.MOTHER
    DebtHolder.ME -> DebtOwner.ME
    DebtHolder.SISTER -> DebtOwner.SISTER
}
