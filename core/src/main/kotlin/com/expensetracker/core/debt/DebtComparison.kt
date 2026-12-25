package com.expensetracker.core.debt

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth

/** One plan, scored against the do-nothing baseline. */
data class PlanOutcome(
    val plan: PayoffPlan,
    /**
     * What this plan saves against paying minimums only **over the same stretch of months**.
     *
     * Measured like-for-like on purpose. The baseline never finishes, so comparing against its
     * lifetime total would mean comparing a three-year plan against fifty years of paying
     * interest, and reporting a saving that is true only in the most useless sense. Negative
     * means this plan costs more, which is a real result where a lender charges for paying
     * early.
     */
    val savedVsBaseline: BigDecimal,
) {
    val strategy: PayoffStrategy get() = plan.strategy
    val totalCost: BigDecimal get() = plan.totalCost
    val debtFreeMonth: YearMonth? get() = plan.debtFreeMonth
    val monthsToDebtFree: Int? get() = plan.monthsToDebtFree
}

/** One of the three recommendations, with the sentence that explains it. */
data class PlanPick(
    val outcome: PlanOutcome,
    val reason: String,
)

/** A plan's standing on one factor, 0..1 against the other plans. For the heatmap. */
data class PlanFactorRow(
    val strategy: PayoffStrategy,
    val interest: Double,
    val time: Double,
    val cashComfort: Double,
    val penaltySafety: Double,
)

/**
 * Every plan, run against the same income and compared on the things that actually differ.
 *
 * There is no single right answer here, which is why there are three picks rather than one. The
 * cheapest plan can be the one that leaves no money in a bad month. The safest can cost more.
 * The balanced one reflects the user's own weighting and is labelled as such, because a number
 * on a screen reads as a fact whether or not it is one.
 */
data class DebtPlanComparison(
    val outcomes: List<PlanOutcome>,
    val baseline: PlanOutcome,
    val cheapest: PlanPick,
    val safest: PlanPick,
    val balanced: PlanPick,
    val phases: List<PhaseFeasibility>,
    val ratios: List<DebtRatios>,
    val totalOwed: BigDecimal,
    val monthlyInterestNow: BigDecimal,
    val debtNames: Map<String, String>,
    val debtOwners: Map<String, DebtOwner>,
    val whatIf: WhatIf,
    /** The bands the ratios were flagged against, carried so a chart can draw the same lines
     * rather than re-reading Settings and risking a different answer. */
    val thresholds: RatioThresholds,
) {
    val amberThreshold: Double get() = thresholds.amber
    val redThreshold: Double get() = thresholds.red

    /** True when there is nothing to trade off, which is worth saying out loud. */
    val cheapestIsAlsoSafest: Boolean
        get() = cheapest.outcome.strategy == safest.outcome.strategy

    /** Phases where the surplus cannot keep up with the interest. A payoff date covering these
     * months is not worth showing. */
    val unaffordablePhases: List<PhaseFeasibility> get() = phases.filterNot { it.coversInterest }

    val isFullyAffordable: Boolean get() = unaffordablePhases.isEmpty()

    val flaggedDebts: List<DebtRatios> get() = ratios.filter { it.worstBand != RatioBand.OK }

    /** Plans other than the baseline, in the order they are shown. */
    val plans: List<PlanOutcome> get() = outcomes.filterNot { it.strategy.isBaseline }

    fun outcomeFor(strategy: PayoffStrategy): PlanOutcome? =
        outcomes.firstOrNull { it.strategy == strategy }

    /** Each plan scored 0..1 on each factor, 1 being best. For the plans-against-factors grid. */
    fun factorGrid(): List<PlanFactorRow> {
        val scored = plans
        if (scored.isEmpty()) return emptyList()
        val costs = scored.map { it.totalCost.toDouble() }
        val times = scored.map { (it.monthsToDebtFree ?: DebtPlanner.HORIZON_MONTHS).toDouble() }
        val cash = scored.map { it.plan.worstMonthCashLeft.toDouble() }
        val penalties = scored.map { it.plan.penaltyMonths.toDouble() }
        return scored.map { outcome ->
            PlanFactorRow(
                strategy = outcome.strategy,
                interest = rank(outcome.totalCost.toDouble(), costs, lowerIsBetter = true),
                time = rank(
                    (outcome.monthsToDebtFree ?: DebtPlanner.HORIZON_MONTHS).toDouble(),
                    times,
                    lowerIsBetter = true,
                ),
                cashComfort = rank(outcome.plan.worstMonthCashLeft.toDouble(), cash, lowerIsBetter = false),
                penaltySafety = rank(outcome.plan.penaltyMonths.toDouble(), penalties, lowerIsBetter = true),
            )
        }
    }

    private fun rank(value: Double, peers: List<Double>, lowerIsBetter: Boolean): Double {
        val min = peers.min()
        val max = peers.max()
        if (max - min < 1e-9) return 1.0
        val scaled = (value - min) / (max - min)
        return if (lowerIsBetter) 1.0 - scaled else scaled
    }
}

object DebtPlanComparer {

    fun compare(
        debts: List<PlannedDebt>,
        income: IncomePlan,
        startMonth: YearMonth,
        weights: PlanWeights = PlanWeights.DEFAULT,
        thresholds: RatioThresholds = RatioThresholds(),
        whatIf: WhatIf = WhatIf.NONE,
        horizonMonths: Int = DebtPlanner.HORIZON_MONTHS,
    ): DebtPlanComparison {
        val plans = PayoffStrategy.entries.map { strategy ->
            DebtPlanner.simulate(
                debts = debts,
                income = income,
                startMonth = startMonth,
                strategy = strategy,
                weights = weights,
                whatIf = whatIf,
                horizonMonths = horizonMonths,
            )
        }

        val baselinePlan = plans.first { it.strategy.isBaseline }
        val outcomes = plans.map { plan ->
            PlanOutcome(
                plan = plan,
                savedVsBaseline = (baselinePlan.costThrough(plan.months.size) - plan.totalCost)
                    .setScale(2, RoundingMode.HALF_UP),
            )
        }
        val baseline = outcomes.first { it.strategy.isBaseline }
        // The baseline is the yardstick, not a recommendation: it never clears anything.
        val candidates = outcomes.filterNot { it.strategy.isBaseline }

        val cheapest = pickCheapest(candidates)
        val safest = pickSafest(candidates)
        val balanced = candidates.firstOrNull { it.strategy == PayoffStrategy.WEIGHTED }
            ?: cheapest

        return DebtPlanComparison(
            outcomes = outcomes,
            baseline = baseline,
            cheapest = PlanPick(cheapest, cheapestReason(cheapest, baseline)),
            safest = PlanPick(safest, safestReason(safest, cheapest)),
            balanced = PlanPick(balanced, BALANCED_REASON),
            phases = DebtPlanner.phaseFeasibility(cheapest.plan, income),
            ratios = InterestRatios.forDebts(debts, startMonth, thresholds),
            totalOwed = debts.fold(BigDecimal.ZERO) { sum, d -> sum + d.totalOwed }
                .setScale(2, RoundingMode.HALF_UP),
            monthlyInterestNow = debts.fold(BigDecimal.ZERO) { sum, d -> sum + d.monthlyInterest }
                .setScale(2, RoundingMode.HALF_UP),
            debtNames = debts.associate { it.id to it.name },
            debtOwners = debts.associate { it.id to it.owner },
            whatIf = whatIf,
            thresholds = thresholds,
        )
    }

    /** Least money handed over in total — interest, early-payment charges and late fees alike. */
    private fun pickCheapest(candidates: List<PlanOutcome>): PlanOutcome =
        candidates.minWith(
            compareBy<PlanOutcome> { it.totalCost }
                .thenBy { it.monthsToDebtFree ?: Int.MAX_VALUE }
                .thenBy { it.strategy.ordinal },
        )

    /**
     * Fewest months exposed to a penalty, then the most money left in the tightest month.
     *
     * Cost is only the third tie-break: a plan that is ₹500 cheaper but leaves nothing spare in
     * a bad month is not the safe one, whatever the total says.
     */
    private fun pickSafest(candidates: List<PlanOutcome>): PlanOutcome =
        candidates.minWith(
            compareBy<PlanOutcome> { it.plan.penaltyMonths }
                .thenByDescending { it.plan.worstMonthCashLeft }
                .thenBy { it.totalCost }
                .thenBy { it.strategy.ordinal },
        )

    private fun cheapestReason(pick: PlanOutcome, baseline: PlanOutcome): String {
        val saved = pick.savedVsBaseline
        return when {
            saved > BigDecimal.ZERO ->
                "Costs the least in total, saving ${plain(saved)} against paying only the minimums."
            baseline.monthsToDebtFree == null && pick.monthsToDebtFree != null ->
                "Costs the least of the plans that actually clear the debts."
            else ->
                "Costs the least in total, though the orderings are close here."
        }
    }

    private fun safestReason(pick: PlanOutcome, cheapest: PlanOutcome): String {
        if (pick.strategy == cheapest.strategy) {
            return "Also the cheapest: nothing is being traded away for it."
        }
        val penalties = pick.plan.penaltyMonths
        return if (penalties < cheapest.plan.penaltyMonths) {
            "Exposes you to a late fee in $penalties ${if (penalties == 1) "month" else "months"}, " +
                "against ${cheapest.plan.penaltyMonths} for the cheapest plan."
        } else {
            "Leaves the most in hand in the tightest month: ${plain(pick.plan.worstMonthCashLeft)}."
        }
    }

    private const val BALANCED_REASON =
        "Ordered by the weights you set, not by what is mathematically cheapest."

    private fun plain(amount: BigDecimal): String = "₹" + amount.setScale(0, RoundingMode.HALF_UP).toPlainString()
}
