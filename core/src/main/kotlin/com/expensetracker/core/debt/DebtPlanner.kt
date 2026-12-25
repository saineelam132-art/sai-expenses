package com.expensetracker.core.debt

import java.math.BigDecimal
import java.math.RoundingMode

/** How a debt's unpaid interest behaves. Mirrors the app's InterestCompounding without this
 * module having to depend on it. */
enum class Accrual {
    /** "Vaddi": interest is charged on the principal only. Unpaid interest sits as arrears and
     * does not itself earn interest. */
    SIMPLE,

    /** Unpaid interest is added to the principal and earns interest from then on. */
    COMPOUNDING,
}

/** One debt as the planner sees it: what is owed, and what it costs to keep owing it. */
data class PlannedDebt(
    val id: String,
    val name: String,
    val holder: String,
    val principal: BigDecimal,
    /** Already converted to an annual percentage, whatever form it was entered in. A rate quoted
     * as "1.5 rupees per 100 per month" is 18.0 here. */
    val annualRatePercent: Double,
    val accrual: Accrual = Accrual.SIMPLE,
) {
    val monthlyRate: BigDecimal
        get() = BigDecimal.valueOf(annualRatePercent / 1200.0)

    /** What this debt costs per month at its current size — the number that decides everything
     * else, because it is what has to be covered before any principal moves. */
    val monthlyInterest: BigDecimal
        get() = (principal * monthlyRate).setScale(2, RoundingMode.HALF_UP)
}

/** The order debts are attacked in. */
enum class PayoffStrategy {
    /** Highest interest rate first. Mathematically minimises total interest paid. */
    AVALANCHE,

    /** Smallest balance first. Costs more in interest, but clears individual debts sooner, which
     * frees their monthly interest and gives visible progress. */
    SNOWBALL,
}

/** Where the money comes from each month. */
data class CashFlow(
    val monthlyIncome: BigDecimal,
    val monthlyExpenses: BigDecimal,
) {
    /** What is left over before any debt is serviced. */
    val surplus: BigDecimal get() = (monthlyIncome - monthlyExpenses).setScale(2, RoundingMode.HALF_UP)
}

/**
 * The answer to "can I even afford to stand still?" — computed before any payoff ordering,
 * because the ordering is meaningless if the answer is no.
 */
data class DebtPosture(
    val totalOwed: BigDecimal,
    val monthlyInterestCost: BigDecimal,
    val surplus: BigDecimal,
) {
    /** Surplus left for principal once every debt's monthly interest is covered. Negative means
     * the debts grow no matter what order they are paid in. */
    val principalCapacity: BigDecimal
        get() = (surplus - monthlyInterestCost).setScale(2, RoundingMode.HALF_UP)

    /** True when the interest bill exceeds what is left over each month. The single most
     * important thing this model can tell anyone: at this income and these expenses the total
     * owed rises every month, and no repayment order changes that. */
    val isUnderwater: Boolean get() = principalCapacity <= BigDecimal.ZERO

    /** How much more would have to be found each month, by earning or by spending less, to stop
     * the debt growing. Zero when not underwater. */
    val shortfall: BigDecimal
        get() = if (isUnderwater) principalCapacity.negate() else BigDecimal.ZERO
}

/** When one debt is cleared under a given plan. */
data class DebtCleared(
    val id: String,
    val name: String,
    val holder: String,
    /** Months from now, 1-based. */
    val month: Int,
    val interestPaid: BigDecimal,
)

/** The outcome of following one strategy to the end. */
data class PayoffPlan(
    val strategy: PayoffStrategy,
    val cleared: List<DebtCleared>,
    /** Months until every debt is gone, or null if it never happens inside the horizon. */
    val monthsToDebtFree: Int?,
    val totalInterestPaid: BigDecimal,
) {
    val firstTarget: DebtCleared? get() = cleared.minByOrNull { it.month }
}

/** Both strategies, run and compared, so the recommendation can be justified rather than asserted. */
data class DebtPlanComparison(
    val posture: DebtPosture,
    val recommended: PayoffPlan,
    val alternative: PayoffPlan,
) {
    /** What the recommended order saves in interest over the other one. */
    val interestSaved: BigDecimal
        get() = (alternative.totalInterestPaid - recommended.totalInterestPaid)
            .setScale(2, RoundingMode.HALF_UP)

    /** How many months sooner the recommended order finishes. Null if either never finishes. */
    val monthsSaved: Int?
        get() {
            val a = alternative.monthsToDebtFree ?: return null
            val r = recommended.monthsToDebtFree ?: return null
            return a - r
        }
}

/**
 * Works out which debt to clear first, and when the whole thing is over.
 *
 * ### The model
 *
 * Every month, in this order:
 *  1. Each debt accrues one month of interest on its current principal.
 *  2. That interest is **serviced first**, across every debt. This is how an informal loan at a
 *     "rupees per hundred per month" rate actually works: the monthly interest is paid, and
 *     anything beyond it reduces the principal. A plan that quietly skipped the interest on the
 *     debts it wasn't targeting would show a payoff date that could never happen.
 *  3. Whatever surplus is left goes entirely to one debt's principal — the target, chosen by
 *     [PayoffStrategy]. When that debt clears, its interest stops and the freed money rolls into
 *     the next, which is what makes the later debts fall much faster than the first.
 *
 * If the surplus cannot cover step 2, the shortfall goes unpaid: it capitalises for a
 * [Accrual.COMPOUNDING] debt and sits as arrears for a [Accrual.SIMPLE] one. That case is
 * reported by [DebtPosture.isUnderwater] rather than buried in a payoff date, because it is the
 * fact that matters: the total owed is rising, and no ordering fixes it.
 *
 * Deliberately not modelled: rate changes, lump sums, part-payments by anyone else, and tax.
 * This answers "on today's income and today's spending, what happens?" — which is the question
 * being asked, and adding speculative inputs would make the answer look more precise than it is.
 */
object DebtPlanner {

    /** How far ahead the simulation runs before giving up. 50 years: long enough that a real plan
     * always finishes inside it, short enough that an impossible one terminates quickly. */
    const val HORIZON_MONTHS = 600

    fun posture(debts: List<PlannedDebt>, cashFlow: CashFlow): DebtPosture = DebtPosture(
        totalOwed = debts.fold(BigDecimal.ZERO) { sum, d -> sum + d.principal }.setScale(2, RoundingMode.HALF_UP),
        monthlyInterestCost = debts.fold(BigDecimal.ZERO) { sum, d -> sum + d.monthlyInterest }
            .setScale(2, RoundingMode.HALF_UP),
        surplus = cashFlow.surplus,
    )

    /**
     * Runs both strategies and recommends one.
     *
     * Avalanche wins on interest by definition, so it is the default recommendation. Snowball is
     * recommended only when it costs almost nothing extra — within [SNOWBALL_TOLERANCE] of
     * avalanche's total interest — and clears a debt sooner, because when the money is the same
     * the plan someone will actually stick to is the better plan.
     */
    fun compare(debts: List<PlannedDebt>, cashFlow: CashFlow): DebtPlanComparison {
        val avalanche = simulate(debts, cashFlow, PayoffStrategy.AVALANCHE)
        val snowball = simulate(debts, cashFlow, PayoffStrategy.SNOWBALL)

        val extraCost = snowball.totalInterestPaid - avalanche.totalInterestPaid
        val snowballClearsSomethingSooner = (snowball.firstTarget?.month ?: Int.MAX_VALUE) <
            (avalanche.firstTarget?.month ?: Int.MAX_VALUE)

        val preferSnowball = snowballClearsSomethingSooner &&
            extraCost <= BigDecimal.valueOf(SNOWBALL_TOLERANCE)

        return if (preferSnowball) {
            DebtPlanComparison(posture(debts, cashFlow), snowball, avalanche)
        } else {
            DebtPlanComparison(posture(debts, cashFlow), avalanche, snowball)
        }
    }

    /** Interest difference, in rupees over the whole plan, under which snowball's faster first
     * win is worth more than avalanche's saving. */
    private const val SNOWBALL_TOLERANCE = 2000.0

    fun simulate(
        debts: List<PlannedDebt>,
        cashFlow: CashFlow,
        strategy: PayoffStrategy,
        horizonMonths: Int = HORIZON_MONTHS,
    ): PayoffPlan {
        val live = debts
            .filter { it.principal > BigDecimal.ZERO }
            .map { Running(it) }
        if (live.isEmpty()) {
            return PayoffPlan(strategy, emptyList(), 0, BigDecimal.ZERO)
        }

        val surplus = cashFlow.surplus
        val cleared = mutableListOf<DebtCleared>()
        var totalInterest = BigDecimal.ZERO

        for (month in 1..horizonMonths) {
            val outstanding = live.filter { !it.isCleared }
            if (outstanding.isEmpty()) break

            // 1. Accrue.
            var interestThisMonth = BigDecimal.ZERO
            outstanding.forEach { d ->
                val interest = (d.principal * d.source.monthlyRate).setScale(2, RoundingMode.HALF_UP)
                d.accruedThisMonth = interest
                interestThisMonth += interest
            }

            var available = surplus

            // 2. Service interest across every debt before any principal moves.
            outstanding.forEach { d ->
                val paid = d.accruedThisMonth.min(available.max(BigDecimal.ZERO))
                available -= paid
                d.interestPaid += paid
                totalInterest += paid
                val unpaid = d.accruedThisMonth - paid
                if (unpaid > BigDecimal.ZERO) {
                    when (d.source.accrual) {
                        // Unpaid interest joins the principal and earns interest from now on.
                        Accrual.COMPOUNDING -> d.principal += unpaid
                        // Arrears: owed, but not itself interest-bearing.
                        Accrual.SIMPLE -> d.arrears += unpaid
                    }
                }
            }

            // 3. Everything left attacks one debt's principal.
            if (available > BigDecimal.ZERO) {
                val target = pickTarget(outstanding, strategy)
                if (target != null) {
                    // Arrears are settled before principal: they are the oldest money owed.
                    val toArrears = target.arrears.min(available)
                    target.arrears -= toArrears
                    available -= toArrears

                    val toPrincipal = target.principal.min(available)
                    target.principal -= toPrincipal
                    available -= toPrincipal
                }
            }

            // Record anything that finished this month.
            outstanding.forEach { d ->
                if (!d.isCleared && d.principal <= BigDecimal.ZERO && d.arrears <= BigDecimal.ZERO) {
                    d.isCleared = true
                    cleared += DebtCleared(
                        id = d.source.id,
                        name = d.source.name,
                        holder = d.source.holder,
                        month = month,
                        interestPaid = d.interestPaid.setScale(2, RoundingMode.HALF_UP),
                    )
                }
            }
        }

        val allGone = live.all { it.isCleared }
        return PayoffPlan(
            strategy = strategy,
            cleared = cleared.sortedBy { it.month },
            monthsToDebtFree = if (allGone) cleared.maxOfOrNull { it.month } ?: 0 else null,
            totalInterestPaid = totalInterest.setScale(2, RoundingMode.HALF_UP),
        )
    }

    /**
     * The debt this month's spare money goes to.
     *
     * The tie-break matters more than it looks: these debts are often all at the same rate — a
     * neighbourhood rate of 1.5 per 100 per month, say — so rate alone decides nothing, and
     * without a second rule the order would come down to whatever the list happened to be sorted
     * by. Smallest balance breaks the tie, because clearing one outright stops its interest and
     * rolls that money into the next.
     */
    private fun pickTarget(outstanding: List<Running>, strategy: PayoffStrategy): Running? = when (strategy) {
        PayoffStrategy.AVALANCHE -> outstanding.minWithOrNull(
            compareByDescending<Running> { it.source.annualRatePercent }.thenBy { it.principal },
        )
        PayoffStrategy.SNOWBALL -> outstanding.minWithOrNull(
            compareBy<Running> { it.principal }.thenByDescending { it.source.annualRatePercent },
        )
    }

    /** Mutable per-debt state for one simulation run. */
    private class Running(val source: PlannedDebt) {
        var principal: BigDecimal = source.principal
        var arrears: BigDecimal = BigDecimal.ZERO
        var interestPaid: BigDecimal = BigDecimal.ZERO
        var accruedThisMonth: BigDecimal = BigDecimal.ZERO
        var isCleared: Boolean = false
    }
}
