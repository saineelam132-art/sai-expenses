package com.expensetracker.core.debt

import java.math.BigDecimal
import java.time.YearMonth

/**
 * The orders in which spare money can be thrown at debts.
 *
 * Each is a different answer to "which one first", and they genuinely disagree. Running all of
 * them and comparing the results is the point: the cheapest order is not always the one that
 * keeps the most cash in hand, and neither is always the one that avoids a penalty.
 */
enum class PayoffStrategy(val label: String, val idea: String) {
    /** The baseline. Pay what is required and nothing more. Everything else is measured
     * against this, because "saves ₹X" means nothing without saying "against what". */
    MINIMUMS_ONLY(
        "Minimums only",
        "Pay what is required and nothing more. This is the do-nothing case everything else is measured against.",
    ),

    /** Classic avalanche. Mathematically cheapest when nothing else is in play. */
    HIGHEST_RATE(
        "Highest rate first",
        "Attack the dearest money you are borrowing. Usually the cheapest when no charges or deadlines interfere.",
    ),

    /** Classic snowball. Clears a debt soonest, which frees its payment soonest. */
    SMALLEST_BALANCE(
        "Smallest balance first",
        "Clear the smallest outright, so its payment rolls into the next one sooner.",
    ),

    EARLIEST_DUE(
        "Earliest due date first",
        "Work to the nearest deadline, so nothing falls due before it is ready.",
    ),

    HIGHEST_INTEREST_RATIO(
        "Worst interest ratio first",
        "Attack the debts that have already cost the most against what was borrowed.",
    ),

    FREES_MOST_CASH(
        "Frees the most monthly cash first",
        "Clear whichever debt releases the biggest monthly payment per rupee owed.",
    ),

    PENALTY_RISK(
        "Penalty risk first",
        "Clear the debts that charge you for being late, or that have a hard deadline.",
    ),

    /**
     * What the "This month" card follows: anything pinned, then the dearest money, ties to the
     * smaller balance, and nothing that charges no interest until everything else is gone.
     */
    SIMPLE_PLAN(
        "This month's plan",
        "Pinned debts first, then the highest rate, with interest-free debts left until last.",
    ),

    /** The only one that reflects a judgement rather than a rule. */
    WEIGHTED(
        "My weighting",
        "Scores every debt on the factors you weighted. This reflects your priorities, not a mathematical optimum.",
    ),
    ;

    val isBaseline: Boolean get() = this == MINIMUMS_ONLY
}

/**
 * How much each factor counts in [PayoffStrategy.WEIGHTED].
 *
 * These are preferences, not findings. Two of them — [lenderFlexibility] and [ownerPriority] —
 * have nothing to do with money at all, and that is deliberate: paying a relative back early can
 * matter more than the arithmetic says it should. The UI has to say plainly that this plan is
 * the user's weighting rather than an optimum, because a number on a screen reads as a fact.
 */
data class PlanWeights(
    /** Dearest money first. */
    val rate: Double = 1.0,
    /** Debts that have already cost the most against what was borrowed. */
    val interestRatio: Double = 0.8,
    /** Nearest deadline first. */
    val remainingTenure: Double = 0.5,
    /** Smaller balances first, so one clears sooner. */
    val balanceSize: Double = 0.4,
    /** Debts that charge for being late. */
    val penaltyRisk: Double = 0.9,
    /** Lenders who will not wait. */
    val lenderFlexibility: Double = 0.6,
    /** Whose debt gets cleared first, by [ownerRanking]. */
    val ownerPriority: Double = 0.3,
    /** First in this list is paid off first, all else equal. */
    val ownerRanking: List<DebtOwner> = DebtOwner.entries,
) {
    companion object {
        val DEFAULT = PlanWeights()

        /** The sliders, so the UI does not have to hard-code a list that drifts from this class. */
        fun sliders(weights: PlanWeights): List<WeightSlider> = listOf(
            WeightSlider("Interest rate", weights.rate) { w, v -> w.copy(rate = v) },
            WeightSlider("Interest already cost", weights.interestRatio) { w, v -> w.copy(interestRatio = v) },
            WeightSlider("Deadline close", weights.remainingTenure) { w, v -> w.copy(remainingTenure = v) },
            WeightSlider("Small balance", weights.balanceSize) { w, v -> w.copy(balanceSize = v) },
            WeightSlider("Penalty risk", weights.penaltyRisk) { w, v -> w.copy(penaltyRisk = v) },
            WeightSlider("Lender won't wait", weights.lenderFlexibility) { w, v -> w.copy(lenderFlexibility = v) },
            WeightSlider("Whose debt it is", weights.ownerPriority) { w, v -> w.copy(ownerPriority = v) },
        )
    }
}

data class WeightSlider(
    val label: String,
    val value: Double,
    val set: (PlanWeights, Double) -> PlanWeights,
)

/**
 * Scores one debt against the others for [PayoffStrategy.WEIGHTED].
 *
 * Every factor is normalised to 0..1 **across the debts still live this month**, so the score
 * answers "which of these" rather than comparing a rate against a rupee amount, which would be
 * meaningless. A factor where every live debt is identical contributes nothing, which is right:
 * it cannot distinguish them.
 */
internal object WeightedScore {

    fun score(
        debt: PlannedDebt,
        balance: BigDecimal,
        peers: List<Pair<PlannedDebt, BigDecimal>>,
        weights: PlanWeights,
        month: YearMonth,
    ): Double {
        val rates = peers.map { it.first.annualRatePercent }
        val ratios = peers.map { it.first.accruedRatio }
        val balances = peers.map { it.second.toDouble() }
        // A debt with no deadline is treated as the furthest away, not as missing: having no
        // date is itself a reason to come later than a debt that has one.
        val noDeadline = (peers.mapNotNull { it.first.remainingTenureMonths(month) }.maxOrNull() ?: 0) + 1
        val tenures = peers.map { (it.first.remainingTenureMonths(month) ?: noDeadline).toDouble() }

        var total = 0.0
        total += weights.rate * normalise(debt.annualRatePercent, rates, higherIsBetter = true)
        total += weights.interestRatio * normalise(debt.accruedRatio, ratios, higherIsBetter = true)
        total += weights.remainingTenure * normalise(
            (debt.remainingTenureMonths(month) ?: noDeadline).toDouble(),
            tenures,
            higherIsBetter = false,
        )
        total += weights.balanceSize * normalise(balance.toDouble(), balances, higherIsBetter = false)
        total += weights.penaltyRisk * if (debt.carriesPenaltyRisk) 1.0 else 0.0
        total += weights.lenderFlexibility * if (debt.flexibility == Flexibility.FIXED_DEADLINE) 1.0 else 0.0
        total += weights.ownerPriority * ownerScore(debt.owner, weights.ownerRanking)
        return total
    }

    /** 1.0 for the best of the peers, 0.0 for the worst, linear between. */
    private fun normalise(value: Double, peers: List<Double>, higherIsBetter: Boolean): Double {
        val min = peers.min()
        val max = peers.max()
        if (max - min < 1e-9) return 0.0
        val scaled = (value - min) / (max - min)
        return if (higherIsBetter) scaled else 1.0 - scaled
    }

    private fun ownerScore(owner: DebtOwner, ranking: List<DebtOwner>): Double {
        if (ranking.size <= 1) return 0.0
        val index = ranking.indexOf(owner)
        if (index < 0) return 0.0
        return 1.0 - index.toDouble() / (ranking.size - 1).toDouble()
    }
}
