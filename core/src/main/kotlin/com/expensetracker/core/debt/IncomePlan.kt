package com.expensetracker.core.debt

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth

/**
 * One stretch of time on a known income — an internship, then the job that follows it, then a
 * raise after that.
 *
 * [endMonth] is inclusive, and null means "from here on". Only the last phase should be
 * open-ended; [IncomePlan] treats a gap between phases as months with no income rather than
 * guessing across it.
 */
data class IncomePhase(
    val label: String,
    val monthlyIncome: BigDecimal,
    val startMonth: YearMonth,
    val endMonth: YearMonth? = null,
) {
    fun covers(month: YearMonth): Boolean {
        if (month < startMonth) return false
        val end = endMonth ?: return true
        return month <= end
    }
}

/**
 * What is available to put against debt, month by month.
 *
 * Entered rather than inferred. An earlier version of this averaged six months of recorded
 * transactions to estimate a surplus, which is wrong for the question being asked: the point of a
 * payoff plan is what happens *next*, and the user knows their income is about to change in a way
 * no amount of past data can show. A plan that quietly assumes last year's income across a
 * starting salary is confidently wrong, which is worse than asking.
 */
data class IncomePlan(
    val phases: List<IncomePhase>,
    val monthlyLivingCost: BigDecimal,
    /** Held back each month and never put towards debt. Someone with no cushion at all stops the
     * plan the first time a tyre needs replacing. */
    val monthlyBuffer: BigDecimal = BigDecimal.ZERO,
) {
    /** The phase covering [month], or null in a gap or before the plan starts. Later phases win,
     * so a raise entered as a new phase overlapping the old one takes effect. */
    fun phaseFor(month: YearMonth): IncomePhase? = phases.lastOrNull { it.covers(month) }

    fun incomeFor(month: YearMonth): BigDecimal =
        phaseFor(month)?.monthlyIncome ?: BigDecimal.ZERO

    /**
     * What is left for debt in [month]. Can be negative — a phase whose income does not cover
     * living costs is a real situation and the plan has to show it rather than clamp it to zero.
     */
    fun surplusFor(month: YearMonth): BigDecimal =
        (incomeFor(month) - monthlyLivingCost - monthlyBuffer).setScale(2, RoundingMode.HALF_UP)

    val isUsable: Boolean get() = phases.isNotEmpty()
}
