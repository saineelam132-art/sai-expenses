package com.expensetracker.core.debt

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth

/** How a debt's unpaid interest behaves. */
enum class Accrual {
    /** Charged on the principal only. Unpaid interest sits as arrears and does not itself earn. */
    SIMPLE,

    /** Unpaid interest joins the principal and earns from then on. */
    COMPOUNDING,
}

/** Whose debt it is. */
enum class DebtOwner(val label: String) {
    FATHER("Father"),
    MOTHER("Mother"),
    ME("Me"),
    SISTER("Sister"),
}

/**
 * Who lent the money. It decides how the debt behaves, not just how it reads: a bank charges for
 * paying early and penalises paying late, an app does the same on a shorter fuse, a relative
 * usually does neither.
 */
enum class LenderKind(val label: String) {
    BANK("Bank"),
    APP("App / NBFC"),
    INFORMAL("Family or friend"),
}

/** Whether the repayment date can move. */
enum class Flexibility(val label: String) {
    FIXED_DEADLINE("Fixed deadline"),
    FLEXIBLE("Flexible"),
}

/**
 * One debt as the planner sees it.
 *
 * [annualRatePercent] is this debt's **own** rate, carried through from however it was entered.
 * Nothing here assumes debts share a rate: the whole point of ordering them is that they differ.
 */
data class PlannedDebt(
    val id: String,
    val name: String,
    val owner: DebtOwner,
    /** What was borrowed. The denominator of the accrued-interest ratio. */
    val originalPrincipal: BigDecimal,
    /** What is still owed of that principal. */
    val principal: BigDecimal,
    /**
     * Interest already run up and not yet paid, owed on top of [principal].
     *
     * On a simple-interest loan this is a real debt that has to be cleared before the loan is
     * gone, and leaving it out would give a payoff date earlier than anything that can happen.
     * It does not itself earn interest — that is what makes it arrears rather than principal —
     * so it is tracked separately and paid before principal.
     */
    val openArrears: BigDecimal = BigDecimal.ZERO,
    /**
     * Everything this loan has charged in interest since it started, including interest already
     * paid off. The ratio flags ask what the loan has *cost*, which is not the same question as
     * what is still owed on it.
     */
    val interestChargedSoFar: BigDecimal = openArrears,
    /** Annual percentage. A rate quoted as 1.5 rupees per 100 per month is 18.0 here. */
    val annualRatePercent: Double,
    val accrual: Accrual = Accrual.SIMPLE,
    val lenderKind: LenderKind = LenderKind.INFORMAL,
    val flexibility: Flexibility = Flexibility.FLEXIBLE,
    /** When it has to be gone, where such a date exists. */
    val dueMonth: YearMonth? = null,
    /**
     * A fixed instalment due every month whichever debt is being targeted. Null for an informal
     * loan with no schedule, where the monthly obligation is simply that month's interest —
     * which is how a "rupees per hundred per month" loan actually works, and what the planner
     * falls back to.
     */
    val minimumPayment: BigDecimal? = null,
    /**
     * Charged on anything paid above the instalment, as a percentage of the extra. This is how a
     * lender claws back interest it expected to earn, and it is why throwing every spare rupee
     * at a bank loan is not always the cheapest move.
     */
    val prepaymentChargePercent: Double = 0.0,
    /** Charged in any month the instalment is not met in full. */
    val latePenaltyAmount: BigDecimal = BigDecimal.ZERO,
    /**
     * Paid before everything else, whatever the rates say.
     *
     * For the lender who will not wait. The cost of being late there is a relationship, which is
     * not a number the arithmetic can weigh, so the user pins it instead and the plan obeys.
     */
    val pinned: Boolean = false,
    /**
     * When repayment begins, for a loan with a holiday first. Null means it has already begun.
     * Before it, the debt owes no minimum and cannot be a target for spare money.
     */
    val repaymentStartMonth: YearMonth? = null,
    /**
     * True when someone else covers the interest until [repaymentStartMonth]. Until then the
     * debt costs nothing at all; from that month the interest runs normally on what is left.
     */
    val interestCoveredUntilStart: Boolean = false,
) {
    /** True while repayment has not begun: no minimum due, and not a target. */
    fun isDormantIn(month: YearMonth): Boolean {
        val start = repaymentStartMonth ?: return false
        return month < start
    }

    /** True while the interest is somebody else's problem. */
    fun interestIsCoveredIn(month: YearMonth): Boolean =
        interestCoveredUntilStart && isDormantIn(month)

    val monthlyRate: BigDecimal
        get() = BigDecimal.valueOf(annualRatePercent / 1200.0)

    /** What this debt costs per month at its current size. */
    val monthlyInterest: BigDecimal
        get() = (principal * monthlyRate).setScale(2, RoundingMode.HALF_UP)

    val totalOwed: BigDecimal
        get() = (principal + openArrears).setScale(2, RoundingMode.HALF_UP)

    /** Months left on the clock, for a debt that has one. */
    fun remainingTenureMonths(from: YearMonth): Int? =
        dueMonth?.let { due ->
            val months = (due.year - from.year) * 12 + (due.monthValue - from.monthValue)
            months.coerceAtLeast(0)
        }

    /**
     * Interest charged so far against what was borrowed.
     *
     * This is the number that makes a long-running informal loan look as expensive as it is: at
     * 1.5 per 100 per month, two years in, it is already approaching half the original sum.
     */
    val accruedRatio: Double
        get() = if (originalPrincipal <= BigDecimal.ZERO) {
            0.0
        } else {
            interestChargedSoFar.toDouble() / originalPrincipal.toDouble()
        }

    /** True where a month of missed payment actually costs something. */
    val carriesPenaltyRisk: Boolean
        get() = latePenaltyAmount > BigDecimal.ZERO || flexibility == Flexibility.FIXED_DEADLINE
}

/** Where the amber and red marks sit on the interest ratios. Editable in Settings. */
data class RatioThresholds(
    val amber: Double = DEFAULT_AMBER,
    val red: Double = DEFAULT_RED,
) {
    fun band(ratio: Double): RatioBand = when {
        ratio >= red -> RatioBand.RED
        ratio >= amber -> RatioBand.AMBER
        else -> RatioBand.OK
    }

    companion object {
        const val DEFAULT_AMBER = 0.10
        const val DEFAULT_RED = 0.15
    }
}

enum class RatioBand { OK, AMBER, RED }

/**
 * Both ratios for one debt, with the band each falls in.
 *
 * [projectedRatio] is measured against the minimums-only baseline rather than estimated: it is
 * what this debt still costs if nothing changes, which is the only version of the question worth
 * flagging.
 */
data class DebtRatios(
    val debtId: String,
    val debtName: String,
    val owner: DebtOwner,
    val accruedRatio: Double,
    val projectedRatio: Double,
    val accruedBand: RatioBand,
    val projectedBand: RatioBand,
) {
    val worstBand: RatioBand
        get() = if (accruedBand.ordinal >= projectedBand.ordinal) accruedBand else projectedBand
}
