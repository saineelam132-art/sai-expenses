package com.expensetracker.core.debt

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth

/** How a debt's unpaid interest behaves. Mirrors the app's InterestCompounding without this
 * module having to depend on it. */
enum class Accrual {
    /** Interest is charged on the principal only. Unpaid interest sits as arrears and does not
     * itself earn interest. */
    SIMPLE,

    /** Unpaid interest joins the principal and earns interest from then on. */
    COMPOUNDING,
}

/**
 * One debt as the planner sees it.
 *
 * [annualRatePercent] is this debt's **own** rate, carried through from however it was entered.
 * Nothing here assumes debts share a rate: the whole point of ordering them is that they differ,
 * and where two genuinely match, [DebtPlanner] breaks the tie on balance rather than on list
 * order.
 */
data class PlannedDebt(
    val id: String,
    val name: String,
    val holder: String,
    val principal: BigDecimal,
    /** Annual percentage. A rate quoted as 1.5 rupees per 100 per month is 18.0 here. */
    val annualRatePercent: Double,
    /**
     * Interest already run up and not yet paid, owed on top of [principal].
     *
     * On a simple-interest loan this is a real debt that has to be cleared before the loan is
     * gone, and leaving it out would produce a payoff date earlier than anything that can
     * actually happen. It does not itself earn interest — that is what makes it arrears rather
     * than principal — so it is tracked separately and paid off before principal.
     */
    val openArrears: BigDecimal = BigDecimal.ZERO,
    /**
     * A fixed instalment that must be paid every month regardless of which debt is being
     * targeted. Null for an informal loan with no schedule, where the monthly obligation is
     * simply that month's interest — which is how a "rupees per hundred per month" loan actually
     * works, and what [DebtPlanner] falls back to.
     */
    val minimumPayment: BigDecimal? = null,
    val accrual: Accrual = Accrual.SIMPLE,
) {
    val monthlyRate: BigDecimal
        get() = BigDecimal.valueOf(annualRatePercent / 1200.0)

    /** What this debt costs per month at its current size. */
    val monthlyInterest: BigDecimal
        get() = (principal * monthlyRate).setScale(2, RoundingMode.HALF_UP)
}

enum class PayoffStrategy {
    /** Highest interest rate first. */
    AVALANCHE,

    /** Smallest balance first. */
    SNOWBALL,
}

/** One month of the simulated plan — a row of the table the user reads. */
data class PlanMonth(
    /** 1-based, counting from the plan's first month. */
    val index: Int,
    val month: YearMonth,
    val phaseLabel: String,
    val income: BigDecimal,
    val surplus: BigDecimal,
    val interestCharged: BigDecimal,
    /** The debt everything above the minimums went to this month, if any. */
    val targetDebtId: String?,
    val targetDebtName: String?,
    val extraToTarget: BigDecimal,
    /** Remaining balance of every debt still owed at the end of this month. */
    val balances: Map<String, BigDecimal>,
    /** False when the surplus could not cover the month's interest, so the debt grew. */
    val coveredInterest: Boolean,
)

/** When one debt finished. */
data class DebtCleared(
    val id: String,
    val name: String,
    val holder: String,
    val monthIndex: Int,
    val month: YearMonth,
    val interestPaid: BigDecimal,
)

/** How one phase of the income plan fares against the interest bill, checked against the
 * simulation rather than estimated. */
data class PhaseFeasibility(
    val label: String,
    val startMonth: YearMonth,
    val endMonth: YearMonth?,
    val surplus: BigDecimal,
    /** The largest monthly interest bill seen during this phase. */
    val worstMonthlyInterest: BigDecimal,
    val coversInterest: Boolean,
) {
    /** What would have to be found each month during this phase to stop the debt growing. */
    val shortfall: BigDecimal
        get() = if (coversInterest) {
            BigDecimal.ZERO
        } else {
            (worstMonthlyInterest - surplus).setScale(2, RoundingMode.HALF_UP)
        }
}

data class PayoffPlan(
    val strategy: PayoffStrategy,
    val months: List<PlanMonth>,
    val cleared: List<DebtCleared>,
    /** The month the last debt goes, or null if it does not inside the horizon. */
    val debtFreeMonth: YearMonth?,
    val monthsToDebtFree: Int?,
    val totalInterestPaid: BigDecimal,
) {
    val firstTarget: DebtCleared? get() = cleared.minByOrNull { it.monthIndex }
}

data class DebtPlanComparison(
    val recommended: PayoffPlan,
    val alternative: PayoffPlan,
    val phases: List<PhaseFeasibility>,
    val totalOwed: BigDecimal,
    val monthlyInterestNow: BigDecimal,
    /** Debt id to lender name, so a month-by-month table can label a balance belonging to a debt
     * that never clears and so never appears in [PayoffPlan.cleared]. */
    val debtNames: Map<String, String> = emptyMap(),
) {
    /** Phases where the surplus cannot keep up with the interest. A payoff date covering these
     * months is not worth showing. */
    val unaffordablePhases: List<PhaseFeasibility> get() = phases.filterNot { it.coversInterest }

    val isFullyAffordable: Boolean get() = unaffordablePhases.isEmpty()

    val interestSaved: BigDecimal
        get() = (alternative.totalInterestPaid - recommended.totalInterestPaid)
            .setScale(2, RoundingMode.HALF_UP)

    val monthsSaved: Int?
        get() {
            val a = alternative.monthsToDebtFree ?: return null
            val r = recommended.monthsToDebtFree ?: return null
            return a - r
        }
}

/**
 * Works out which debt to clear first, and when the whole thing is over, against an income that
 * changes over time.
 *
 * ### Each month
 *  1. Every debt accrues one month of interest at **its own** rate.
 *  2. Every debt is paid its minimum: an explicit instalment where one exists, otherwise that
 *     month's interest. Skipping this on the debts not being targeted would quietly let them grow
 *     while the plan showed a payoff date that could never happen.
 *  3. Whatever is left of that month's surplus goes entirely to one debt — the target, chosen by
 *     [PayoffStrategy]. When it clears, its minimum stops and that money rolls into the next,
 *     which is why later debts fall far faster than the first.
 *
 * The surplus comes from [IncomePlan] and is read **per month**, so a plan spanning a change of
 * income — an internship ending, a raise landing — changes pace at exactly the month it happens
 * instead of averaging across it.
 *
 * Where the surplus cannot cover step 2, the shortfall goes unpaid: it capitalises for a
 * [Accrual.COMPOUNDING] debt and sits as arrears for a [Accrual.SIMPLE] one. Those months are
 * flagged, and the phases containing them are reported by [PhaseFeasibility] rather than being
 * folded into a payoff date — because in such a phase the total owed is rising, and no ordering
 * changes that.
 */
object DebtPlanner {

    /** How far ahead to simulate before giving up: long enough that any real plan finishes,
     * short enough that an impossible one terminates. */
    const val HORIZON_MONTHS = 600

    /**
     * Runs both strategies and recommends one **by lowest total interest**, which is the only
     * criterion that is not a matter of taste. An exact tie goes to whichever finishes sooner,
     * and a tie there to avalanche.
     */
    fun compare(
        debts: List<PlannedDebt>,
        income: IncomePlan,
        startMonth: YearMonth,
        horizonMonths: Int = HORIZON_MONTHS,
    ): DebtPlanComparison {
        val avalanche = simulate(debts, income, startMonth, PayoffStrategy.AVALANCHE, horizonMonths)
        val snowball = simulate(debts, income, startMonth, PayoffStrategy.SNOWBALL, horizonMonths)

        val avalancheWins = when {
            avalanche.totalInterestPaid < snowball.totalInterestPaid -> true
            avalanche.totalInterestPaid > snowball.totalInterestPaid -> false
            else -> (avalanche.monthsToDebtFree ?: Int.MAX_VALUE) <= (snowball.monthsToDebtFree ?: Int.MAX_VALUE)
        }
        val recommended = if (avalancheWins) avalanche else snowball
        val alternative = if (avalancheWins) snowball else avalanche

        return DebtPlanComparison(
            recommended = recommended,
            alternative = alternative,
            phases = phaseFeasibility(recommended, income),
            totalOwed = debts.fold(BigDecimal.ZERO) { sum, d -> sum + d.principal + d.openArrears }
                .setScale(2, RoundingMode.HALF_UP),
            monthlyInterestNow = debts.fold(BigDecimal.ZERO) { sum, d -> sum + d.monthlyInterest }
                .setScale(2, RoundingMode.HALF_UP),
            debtNames = debts.associate { it.id to it.name },
        )
    }

    /**
     * Whether each income phase can keep up, read off the simulation rather than estimated. A
     * phase is affordable only if its surplus covered the interest in every month of it that the
     * plan actually ran through.
     */
    private fun phaseFeasibility(plan: PayoffPlan, income: IncomePlan): List<PhaseFeasibility> =
        income.phases.map { phase ->
            val monthsInPhase = plan.months.filter { phase.covers(it.month) }
            PhaseFeasibility(
                label = phase.label,
                startMonth = phase.startMonth,
                endMonth = phase.endMonth,
                surplus = income.surplusFor(phase.startMonth),
                worstMonthlyInterest = monthsInPhase.maxOfOrNull { it.interestCharged } ?: BigDecimal.ZERO,
                // A phase the plan never reaches (every debt already gone) is trivially fine.
                coversInterest = monthsInPhase.all { it.coveredInterest },
            )
        }

    fun simulate(
        debts: List<PlannedDebt>,
        income: IncomePlan,
        startMonth: YearMonth,
        strategy: PayoffStrategy,
        horizonMonths: Int = HORIZON_MONTHS,
    ): PayoffPlan {
        val live = debts.filter { it.principal + it.openArrears > BigDecimal.ZERO }.map { Running(it) }
        if (live.isEmpty()) {
            return PayoffPlan(strategy, emptyList(), emptyList(), startMonth, 0, BigDecimal.ZERO)
        }

        val rows = mutableListOf<PlanMonth>()
        val cleared = mutableListOf<DebtCleared>()
        var totalInterest = BigDecimal.ZERO

        for (index in 1..horizonMonths) {
            val month = startMonth.plusMonths((index - 1).toLong())
            val outstanding = live.filter { !it.isCleared }
            if (outstanding.isEmpty()) break

            // 1. Accrue, each at its own rate.
            var interestThisMonth = BigDecimal.ZERO
            outstanding.forEach { d ->
                val interest = (d.principal * d.source.monthlyRate).setScale(2, RoundingMode.HALF_UP)
                d.accruedThisMonth = interest
                interestThisMonth += interest
            }

            val surplus = income.surplusFor(month)
            var available = surplus.max(BigDecimal.ZERO)

            // 2. Minimums on everything. An explicit instalment where there is one, otherwise
            //    this month's interest, which is the real obligation on an informal loan.
            var interestCovered = true
            outstanding.forEach { d ->
                val due = d.source.minimumPayment ?: d.accruedThisMonth
                val paid = due.min(available).min(d.principal + d.arrears + d.accruedThisMonth)
                available -= paid

                // A payment covers this month's interest before it touches anything older.
                val toInterest = d.accruedThisMonth.min(paid)
                d.interestPaid += toInterest
                totalInterest += toInterest
                var rest = paid - toInterest

                val toArrears = d.arrears.min(rest)
                d.arrears -= toArrears
                rest -= toArrears
                d.principal -= rest

                val unpaidInterest = d.accruedThisMonth - toInterest
                if (unpaidInterest > BigDecimal.ZERO) {
                    interestCovered = false
                    when (d.source.accrual) {
                        Accrual.COMPOUNDING -> d.principal += unpaidInterest
                        Accrual.SIMPLE -> d.arrears += unpaidInterest
                    }
                }
            }

            // 3. Everything left attacks one debt.
            var extraToTarget = BigDecimal.ZERO
            var targetId: String? = null
            var targetName: String? = null
            if (available > BigDecimal.ZERO) {
                val target = pickTarget(outstanding.filterNot { it.isSettledNow }, strategy)
                if (target != null) {
                    targetId = target.source.id
                    targetName = target.source.name
                    val toArrears = target.arrears.min(available)
                    target.arrears -= toArrears
                    available -= toArrears
                    val toPrincipal = target.principal.max(BigDecimal.ZERO).min(available)
                    target.principal -= toPrincipal
                    available -= toPrincipal
                    extraToTarget = (toArrears + toPrincipal).setScale(2, RoundingMode.HALF_UP)
                }
            }

            outstanding.forEach { d ->
                if (!d.isCleared && d.isSettledNow) {
                    d.isCleared = true
                    cleared += DebtCleared(
                        id = d.source.id,
                        name = d.source.name,
                        holder = d.source.holder,
                        monthIndex = index,
                        month = month,
                        interestPaid = d.interestPaid.setScale(2, RoundingMode.HALF_UP),
                    )
                }
            }

            rows += PlanMonth(
                index = index,
                month = month,
                phaseLabel = income.phaseFor(month)?.label ?: NO_PHASE,
                income = income.incomeFor(month),
                surplus = surplus,
                interestCharged = interestThisMonth.setScale(2, RoundingMode.HALF_UP),
                targetDebtId = targetId,
                targetDebtName = targetName,
                extraToTarget = extraToTarget,
                balances = live.filterNot { it.isCleared }
                    .associate { it.source.id to (it.principal + it.arrears).setScale(2, RoundingMode.HALF_UP) },
                coveredInterest = interestCovered,
            )
        }

        val allGone = live.all { it.isCleared }
        val lastIndex = cleared.maxOfOrNull { it.monthIndex }
        return PayoffPlan(
            strategy = strategy,
            months = rows,
            cleared = cleared.sortedBy { it.monthIndex },
            debtFreeMonth = if (allGone) cleared.maxByOrNull { it.monthIndex }?.month else null,
            monthsToDebtFree = if (allGone) lastIndex else null,
            totalInterestPaid = totalInterest.setScale(2, RoundingMode.HALF_UP),
        )
    }

    /** Label used for a month no income phase covers. */
    const val NO_PHASE = "No income entered"

    /**
     * The debt this month's spare money goes to.
     *
     * Each strategy's tie-break is the other strategy's rule, which is what the spec asks for and
     * is also the only sensible answer: when two debts carry exactly the same rate, nothing about
     * the rate distinguishes them, so the smaller balance wins because clearing it outright stops
     * its interest and frees its minimum for the next one.
     */
    private fun pickTarget(outstanding: List<Running>, strategy: PayoffStrategy): Running? = when (strategy) {
        PayoffStrategy.AVALANCHE -> outstanding.minWithOrNull(
            compareByDescending<Running> { it.source.annualRatePercent }.thenBy { it.principal + it.arrears },
        )
        PayoffStrategy.SNOWBALL -> outstanding.minWithOrNull(
            compareBy<Running> { it.principal + it.arrears }.thenByDescending { it.source.annualRatePercent },
        )
    }

    private class Running(val source: PlannedDebt) {
        var principal: BigDecimal = source.principal
        var arrears: BigDecimal = source.openArrears
        var interestPaid: BigDecimal = BigDecimal.ZERO
        var accruedThisMonth: BigDecimal = BigDecimal.ZERO
        var isCleared: Boolean = false

        val isSettledNow: Boolean
            get() = principal <= BigDecimal.ZERO && arrears <= BigDecimal.ZERO
    }
}
