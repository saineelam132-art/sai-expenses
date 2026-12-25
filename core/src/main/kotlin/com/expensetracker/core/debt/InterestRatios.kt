package com.expensetracker.core.debt

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth

/**
 * The two ratios that say whether a debt is quietly eating the money.
 *
 * **Accrued** is what it has already cost against what was borrowed. **Projected** is what it
 * still costs if nothing changes and only the minimum is paid. The second is the one that
 * usually comes as a shock: an informal loan at "1.5 per 100 per month", where only the interest
 * is handed over each month, never shrinks at all, so five more years of it costs 90% of the
 * principal again and the principal is still there at the end.
 */
object InterestRatios {

    /**
     * How far ahead to project a debt that has no end date.
     *
     * A loan with no deadline has no "until the end", so one has to be chosen, and it has to be
     * stated in the UI rather than hidden. Five years is long enough to show what a
     * never-shrinking informal loan really costs and short enough to stay a number someone can
     * picture.
     */
    const val OPEN_ENDED_PROJECTION_MONTHS = 60

    fun forDebts(
        debts: List<PlannedDebt>,
        from: YearMonth,
        thresholds: RatioThresholds = RatioThresholds(),
    ): List<DebtRatios> = debts.map { debt ->
        val accrued = debt.accruedRatio
        val projected = projectedRatio(debt, from)
        DebtRatios(
            debtId = debt.id,
            debtName = debt.name,
            owner = debt.owner,
            accruedRatio = accrued,
            projectedRatio = projected,
            accruedBand = thresholds.band(accrued),
            projectedBand = thresholds.band(projected),
        )
    }

    /** The window used for [projectedRatio], so the UI can say which period it is quoting. */
    fun projectionMonths(debt: PlannedDebt, from: YearMonth): Int =
        debt.remainingTenureMonths(from)?.takeIf { it > 0 } ?: OPEN_ENDED_PROJECTION_MONTHS

    /**
     * Interest still to be paid under minimum-only, against what is outstanding now.
     *
     * Deliberately independent of income: this is a property of the debt, so it can be shown
     * before any income has been entered, and it does not change because a good month happened.
     */
    fun projectedRatio(debt: PlannedDebt, from: YearMonth): Double {
        val outstanding = debt.principal
        if (outstanding <= BigDecimal.ZERO) return 0.0
        val months = projectionMonths(debt, from)
        if (months <= 0) return 0.0

        var principal = outstanding
        var interestTotal = BigDecimal.ZERO
        val rate = debt.monthlyRate

        repeat(months) {
            if (principal <= BigDecimal.ZERO) return@repeat
            val interest = (principal * rate).setScale(2, RoundingMode.HALF_UP)
            interestTotal += interest
            val due = debt.minimumPayment
            if (due == null) {
                // Interest-only: the principal never moves, which is exactly the trap worth
                // flagging.
                return@repeat
            }
            val towardsPrincipal = (due - interest).max(BigDecimal.ZERO).min(principal)
            principal -= towardsPrincipal
            if (due < interest && debt.accrual == Accrual.COMPOUNDING) {
                principal += interest - due
            }
        }

        return interestTotal.toDouble() / outstanding.toDouble()
    }
}
