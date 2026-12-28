package com.expensetracker.core.debt

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth

/** One debt's share of this month, in the order the card lists them. */
data class MonthlyDue(
    val debtId: String,
    val debtName: String,
    val amount: BigDecimal,
    /** True when the figure is this month's interest rather than a fixed instalment. */
    val isInterestOnly: Boolean,
)

/** Where this month's extra money goes, and why that debt. */
data class MonthTarget(
    val debtId: String,
    val debtName: String,
    val amount: BigDecimal,
    val annualRatePercent: Double,
    val pinned: Boolean,
) {
    /** The half-sentence the card prints after the debt's name. */
    val reason: String
        get() = when {
            pinned -> "pinned, paid first"
            annualRatePercent <= 0.0 -> "nothing else left"
            else -> "highest rate"
        }
}

/** One row of the short outlook under the card. */
data class OutlookMonth(
    val month: YearMonth,
    val phaseLabel: String,
    val targetDebtName: String?,
    val totalOwed: BigDecimal,
)

/**
 * This month, worked out from where the balances actually stand today.
 *
 * Deliberately one month. A plan covering the next three years is a forecast, and a forecast is
 * only ever as good as the assumption that nothing changes — which is never true for long. What
 * is worth knowing on the first of the month is what to pay now, and the answer is recomputed
 * from real balances each time rather than carried forward from the last one. Pay differently
 * and next month's plan simply reflects that.
 */
data class MonthPlan(
    val month: YearMonth,
    val phaseLabel: String?,
    val income: BigDecimal,
    val livingCost: BigDecimal,
    /** Income less living cost, before anything is allocated. */
    val spare: BigDecimal,
    val toCushion: BigDecimal,
    val cushionStillShort: BigDecimal,
    val dues: List<MonthlyDue>,
    val target: MonthTarget?,
    /** Spare left for the target after the cushion and the minimums. Negative is a shortfall. */
    val extra: BigDecimal,
    val outlook: List<OutlookMonth>,
    /** When the debts being repaid now are gone. Null when they do not clear. */
    val activeDebtsClearBy: YearMonth?,
    /** When everything is gone, including debts whose repayment has not started yet. */
    val everythingClearBy: YearMonth?,
    /** True when some debt is waiting to start repaying, so the two dates differ meaningfully. */
    val hasDeferredDebt: Boolean,
) {
    val totalDue: BigDecimal
        get() = dues.fold(BigDecimal.ZERO) { sum, d -> sum + d.amount }.setScale(2, RoundingMode.HALF_UP)

    /** This month cannot cover what it owes. No payoff date is worth showing in that state. */
    val isShort: Boolean get() = extra < BigDecimal.ZERO

    val shortfall: BigDecimal
        get() = if (isShort) extra.negate().setScale(2, RoundingMode.HALF_UP) else BigDecimal.ZERO

    /** No income phase covers this month, so there is nothing to plan with. */
    val hasNoIncome: Boolean get() = phaseLabel == null
}

/**
 * Builds the "This month" card, and the short outlook under it, from today's balances.
 *
 * Everything here follows the same order the card prints: spare, then the cushion, then the
 * minimums every debt needs anyway, then whatever is left at one debt. Debts somebody else
 * repays never enter: they are not in the sums and not on the list.
 */
object MonthPlanner {

    /** How many months the outlook under the card covers. */
    const val OUTLOOK_MONTHS = 6

    fun build(
        debts: List<PlannedDebt>,
        income: IncomePlan,
        cushion: CushionPlan,
        month: YearMonth,
    ): MonthPlan {
        val phase = income.phaseFor(month)
        // Every money figure on the card leaves here at the same scale, so a zero reads as
            // "0.00" whether it came from a phase or from the absence of one.
        val monthIncome = (phase?.monthlyIncome ?: BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP)
        val spare = (monthIncome - income.monthlyLivingCost).setScale(2, RoundingMode.HALF_UP)

        val payable = debts.filter { it.totalOwed > BigDecimal.ZERO && !it.isDormantIn(month) }

        val dues = payable.map { debt ->
            val interest = if (debt.interestIsCoveredIn(month)) BigDecimal.ZERO else debt.monthlyInterest
            val due = (debt.minimumPayment ?: interest).min(debt.totalOwed)
            MonthlyDue(
                debtId = debt.id,
                debtName = debt.name,
                amount = due.setScale(2, RoundingMode.HALF_UP),
                isInterestOnly = debt.minimumPayment == null,
            )
        }.filter { it.amount > BigDecimal.ZERO }

        val totalDue = dues.fold(BigDecimal.ZERO) { sum, d -> sum + d.amount }

        // The cushion takes what is left once the minimums are covered, and only while short.
        val afterDues = spare - totalDue
        val toCushion = if (cushion.isFull) {
            BigDecimal.ZERO.setScale(2)
        } else {
            cushion.shortfall.min(afterDues.max(BigDecimal.ZERO)).setScale(2, RoundingMode.HALF_UP)
        }

        val extra = (spare - toCushion - totalDue).setScale(2, RoundingMode.HALF_UP)

        val target = if (extra > BigDecimal.ZERO) pickTarget(payable, month, extra) else null

        // The forecasts come from the same engine the Advanced screens use, run with these rules,
        // so the date on the card and the date in the comparison can never disagree.
        val active = debts.filterNot { it.isDormantIn(month) }
        val activePlan = forecast(active, income, cushion, month)
        val wholePlan = forecast(debts, income, cushion, month)

        return MonthPlan(
            month = month,
            phaseLabel = phase?.label,
            income = monthIncome,
            livingCost = income.monthlyLivingCost.setScale(2, RoundingMode.HALF_UP),
            spare = spare,
            toCushion = toCushion,
            cushionStillShort = (cushion.shortfall - toCushion).max(BigDecimal.ZERO)
                .setScale(2, RoundingMode.HALF_UP),
            dues = dues,
            target = target,
            extra = extra,
            outlook = outlook(wholePlan, income, month),
            activeDebtsClearBy = activePlan.debtFreeMonth,
            everythingClearBy = wholePlan.debtFreeMonth,
            hasDeferredDebt = debts.any { it.isDormantIn(month) },
        )
    }

    private fun forecast(
        debts: List<PlannedDebt>,
        income: IncomePlan,
        cushion: CushionPlan,
        month: YearMonth,
    ): PayoffPlan = DebtPlanner.simulate(
        debts = debts,
        income = income,
        startMonth = month,
        strategy = PayoffStrategy.SIMPLE_PLAN,
        cushion = cushion,
    )

    private fun outlook(plan: PayoffPlan, income: IncomePlan, from: YearMonth): List<OutlookMonth> =
        plan.months.take(OUTLOOK_MONTHS).map { row ->
            OutlookMonth(
                month = row.month,
                phaseLabel = row.phaseLabel,
                targetDebtName = row.targetDebtName,
                totalOwed = row.balances.values
                    .fold(BigDecimal.ZERO) { sum, b -> sum + b }
                    .setScale(2, RoundingMode.HALF_UP),
            )
        }.ifEmpty {
            // Nothing owed, so the simulation produced no rows; still show the months ahead.
            (0 until OUTLOOK_MONTHS).map { step ->
                val m = from.plusMonths(step.toLong())
                OutlookMonth(
                    month = m,
                    phaseLabel = income.phaseFor(m)?.label ?: DebtPlanner.NO_PHASE,
                    targetDebtName = null,
                    totalOwed = BigDecimal.ZERO,
                )
            }
        }

    /**
     * Pinned first, then the dearest money, ties to the smaller balance, and anything charging
     * nothing left until last. The same order the simulator follows, so the card's target and the
     * forecast's first target are always the same debt.
     */
    private fun pickTarget(debts: List<PlannedDebt>, month: YearMonth, extra: BigDecimal): MonthTarget? {
        val chosen = debts
            .filter { it.totalOwed > BigDecimal.ZERO && !it.isDormantIn(month) }
            .minWithOrNull(
                compareByDescending<PlannedDebt> { it.pinned }
                    .thenBy { it.annualRatePercent <= 0.0 }
                    .thenByDescending { it.annualRatePercent }
                    .thenBy { it.totalOwed },
            ) ?: return null

        return MonthTarget(
            debtId = chosen.id,
            debtName = chosen.name,
            // Never more than the debt actually needs; the remainder has nowhere to go this month.
            amount = extra.min(chosen.totalOwed).setScale(2, RoundingMode.HALF_UP),
            annualRatePercent = chosen.annualRatePercent,
            pinned = chosen.pinned,
        )
    }
}

/**
 * Whether an instalment is actually big enough to clear a loan in the time it is supposed to.
 *
 * A bank quotes an EMI and a tenure, and the two are meant to agree. When the entered EMI is too
 * small the loan does not merely take a little longer — at a high enough rate it never finishes,
 * because the instalment does not even cover the interest. Worth checking before the plan builds
 * months of arithmetic on top of it.
 */
object EmiCheck {

    data class Result(
        val enteredEmi: BigDecimal,
        val requiredEmi: BigDecimal,
        val tenureMonths: Int,
    ) {
        val isEnough: Boolean get() = enteredEmi >= requiredEmi
        val shortBy: BigDecimal
            get() = (requiredEmi - enteredEmi).max(BigDecimal.ZERO).setScale(0, RoundingMode.CEILING)
    }

    /** The standard amortising instalment: what it takes to clear [principal] in [tenureMonths]. */
    fun requiredEmi(principal: BigDecimal, annualRatePercent: Double, tenureMonths: Int): BigDecimal? {
        if (principal <= BigDecimal.ZERO || tenureMonths <= 0) return null
        val monthlyRate = annualRatePercent / 1200.0
        if (monthlyRate <= 0.0) {
            return principal.divide(BigDecimal(tenureMonths), 0, RoundingMode.CEILING)
        }
        val growth = Math.pow(1.0 + monthlyRate, tenureMonths.toDouble())
        val emi = principal.toDouble() * monthlyRate * growth / (growth - 1.0)
        if (!emi.isFinite() || emi <= 0.0) return null
        return BigDecimal.valueOf(emi).setScale(0, RoundingMode.CEILING)
    }

    fun check(
        principal: BigDecimal,
        annualRatePercent: Double,
        tenureMonths: Int?,
        enteredEmi: BigDecimal?,
    ): Result? {
        val tenure = tenureMonths ?: return null
        val emi = enteredEmi ?: return null
        val required = requiredEmi(principal, annualRatePercent, tenure) ?: return null
        return Result(enteredEmi = emi, requiredEmi = required, tenureMonths = tenure)
    }
}
