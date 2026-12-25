package com.expensetracker.core.debt

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth

/**
 * A change to the money available, applied on top of the entered income plan without altering it.
 *
 * The point of the panel is to answer "what would it take", so none of this is saved as fact: it
 * sits beside the real plan rather than replacing it, and every plan is re-simulated through it
 * so the comparison stays honest. A plan that only works with an imagined bonus should be
 * visibly a plan that only works with an imagined bonus.
 */
data class WhatIf(
    /** Found every month — a second job, or a cost cut. */
    val extraMonthly: BigDecimal = BigDecimal.ZERO,
    /** A one-off, such as a bonus. Lands in [lumpSumMonth], or the first month of the plan. */
    val lumpSum: BigDecimal = BigDecimal.ZERO,
    val lumpSumMonth: YearMonth? = null,
    /** 1.0 is the entered income; 0.8 is income down 20%. Applied before living costs, because
     * that is where a pay cut actually lands. */
    val incomeScale: Double = 1.0,
) {
    val isActive: Boolean
        get() = extraMonthly > BigDecimal.ZERO ||
            lumpSum > BigDecimal.ZERO ||
            kotlin.math.abs(incomeScale - 1.0) > 1e-9

    /** What is actually available in [month], once this scenario is applied. */
    fun surplusFor(income: IncomePlan, month: YearMonth, firstMonth: YearMonth): BigDecimal {
        val scaled = if (incomeScale == 1.0) {
            income.incomeFor(month)
        } else {
            (income.incomeFor(month) * BigDecimal.valueOf(incomeScale))
        }
        var surplus = scaled - income.monthlyLivingCost - income.monthlyBuffer + extraMonthly
        if (lumpSum > BigDecimal.ZERO && month == (lumpSumMonth ?: firstMonth)) {
            surplus += lumpSum
        }
        return surplus.setScale(2, RoundingMode.HALF_UP)
    }

    companion object {
        val NONE = WhatIf()
    }
}
