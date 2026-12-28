package com.expensetracker.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.pow

enum class DebtHolder(val displayName: String) {
    FATHER("Father"),
    MOTHER("Mother"),
    ME("Me"),
    SISTER("Sister"),
}

/**
 * Who the money was borrowed from. It changes what the debt behaves like, not just how it is
 * labelled: a bank will charge for paying early and penalise paying late, an app will do the
 * same on a shorter fuse, and an informal lender will usually do neither.
 */
enum class LenderType(val label: String) {
    BANK("Bank"),
    APP("App / NBFC"),
    INFORMAL("Family or friend"),
}

/**
 * Whether the repayment date can move.
 *
 * [FIXED_DEADLINE] means something bad happens on a date — a penalty, a default, a called-in
 * loan. [FLEXIBLE] means the lender will wait, which is the usual arrangement with family. It is
 * not a judgement about who deserves to be paid; it is the difference between a cost that lands
 * on a date and one that does not.
 */
/**
 * Who actually hands over the money each month.
 *
 * [OTHER] is for a debt that sits in the family's books but that someone else repays. It is not
 * a smaller version of mine: it is excluded from the plan and from my net worth entirely, because
 * including it would make both numbers wrong in the same direction.
 */
enum class RepaidBy(val label: String) {
    ME("I repay this"),
    OTHER("Someone else repays it"),
}

enum class DebtFlexibility(val label: String) {
    FIXED_DEADLINE("Fixed deadline"),
    FLEXIBLE("Flexible"),
}

/**
 * [ANNUAL_PERCENT]: e.g., 12.0 means 12% per annum.
 * [MONTHLY_RUPEES_PER_HUNDRED]: Indian traditional "vaddi" rate, e.g., 2.0 means ₹2 per ₹100 per month (24% p.a.).
 */
enum class InterestRateMode(val label: String, val unitSuffix: String) {
    ANNUAL_PERCENT("Annual % (p.a.)", "% / yr"),
    MONTHLY_RUPEES_PER_HUNDRED("Monthly ₹ per ₹100", "₹ / ₹100 / mo"),
}

enum class InterestCompounding(val label: String) {
    SIMPLE("Simple Interest"),
    COMPOUND_YEARLY("Compound (Yearly)"),
    COMPOUND_MONTHLY("Compound (Monthly)"),
}

@Entity(tableName = "family_debts")
data class FamilyDebtEntity(
    @PrimaryKey val id: String,
    val holder: DebtHolder,
    val lenderName: String,
    /** What was borrowed. Never changes; [repaidAmount] is what has come off it. */
    val principalAmount: BigDecimal,
    val repaidAmount: BigDecimal = BigDecimal.ZERO,
    /**
     * Interest that has been paid separately from principal.
     *
     * Needed because the accrued figure is computed from elapsed time, which cannot know that
     * three months of "vaddi" were handed over in cash. Without it, interest paid in full every
     * month would still show as a growing pile of arrears.
     */
    val interestPaidAmount: BigDecimal = BigDecimal.ZERO,
    val startDate: LocalDate,
    /** When it must be cleared by, where there is such a date. */
    val dueDate: LocalDate? = null,
    /** An alternative to [dueDate] for a loan quoted as "24 months" rather than by date. */
    val tenureMonths: Int? = null,
    val rateValue: BigDecimal,
    val rateMode: InterestRateMode = InterestRateMode.ANNUAL_PERCENT,
    val compounding: InterestCompounding = InterestCompounding.SIMPLE,
    val lenderType: LenderType = LenderType.INFORMAL,
    val flexibility: DebtFlexibility = DebtFlexibility.FLEXIBLE,
    /** A fixed instalment due every month, where the lender set one. */
    val minimumPayment: BigDecimal? = null,
    /** Charged on anything paid above the instalment, as a percentage of the extra. Banks and
     * apps use this to claw back the interest they expected to earn. */
    val prepaymentChargePercent: Double = 0.0,
    /** Charged in any month the instalment is not met in full. */
    val latePenaltyAmount: BigDecimal = BigDecimal.ZERO,
    val repaidBy: RepaidBy = RepaidBy.ME,
    /**
     * When repayment actually begins, for a loan with a holiday before the first instalment.
     * Before it, the debt has no minimum and is not a target for spare money.
     */
    val repaymentStartDate: LocalDate? = null,
    /**
     * True for a loan whose interest someone else covers until repayment begins — a subsidy.
     * While it holds, the interest is not money I owe. From [repaymentStartDate] onwards the
     * interest runs normally on whatever principal is left.
     */
    val interestCoveredBySubsidy: Boolean = false,
    /**
     * Paid before everything else, whatever the arithmetic says. For the lender who will not
     * wait, where the cost of being late is not a number.
     */
    val pinned: Boolean = false,
    val notes: String? = null,
    val isSettled: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis(),
)

/** True while this debt's repayment has not begun yet. */
fun FamilyDebtEntity.notYetRepaying(asOf: LocalDate = LocalDate.now()): Boolean {
    val start = repaymentStartDate ?: return false
    return asOf < start
}

/** True while someone else is covering this debt's interest, so none of it is owed by me. */
fun FamilyDebtEntity.interestIsCovered(asOf: LocalDate = LocalDate.now()): Boolean =
    interestCoveredBySubsidy && notYetRepaying(asOf)

/** True for a debt that belongs in my plan and my net worth. */
fun FamilyDebtEntity.isMine(): Boolean = repaidBy == RepaidBy.ME

/** The due date, whether it was entered as a date or as a number of months. */
fun FamilyDebtEntity.resolvedDueDate(): LocalDate? =
    dueDate ?: tenureMonths?.let { startDate.plusMonths(it.toLong()) }

data class DebtValuation(
    val remainingPrincipal: BigDecimal,
    /** Interest run up and still unpaid: everything charged since [FamilyDebtEntity.startDate],
     * less whatever has already been handed over as interest. */
    val accruedInterest: BigDecimal,
    /** Everything charged since the start, before subtracting what was paid. Used for the
     * accrued-interest ratio, which asks what this loan has cost, not what is left on it. */
    val grossAccruedInterest: BigDecimal,
    val totalPayableToday: BigDecimal,
    val monthlyInterestEstimate: BigDecimal,
    val elapsedDays: Long,
)

/**
 * The debt's rate as a plain annual percentage, whichever way it was entered.
 *
 * "1.5 rupees per 100 per month" is how these loans are quoted locally, and it is 18% a year —
 * a number worth seeing written down, because it is far higher than it sounds when quoted the
 * other way.
 */
fun FamilyDebtEntity.annualRatePercent(): Double = when (rateMode) {
    InterestRateMode.ANNUAL_PERCENT -> rateValue.toDouble()
    InterestRateMode.MONTHLY_RUPEES_PER_HUNDRED -> rateValue.toDouble() * 12.0
}

fun FamilyDebtEntity.evaluateAsOf(asOf: LocalDate = LocalDate.now()): DebtValuation {
    val activePrincipal = (principalAmount - repaidAmount).coerceAtLeast(BigDecimal.ZERO)
    if (isSettled || activePrincipal <= BigDecimal.ZERO) {
        return DebtValuation(
            remainingPrincipal = BigDecimal.ZERO,
            accruedInterest = BigDecimal.ZERO,
            grossAccruedInterest = BigDecimal.ZERO,
            totalPayableToday = BigDecimal.ZERO,
            monthlyInterestEstimate = BigDecimal.ZERO,
            elapsedDays = 0L,
        )
    }

    // While a subsidy covers the interest, none of it is mine. Charging it and then forgiving it
    // later would show a balance that nobody ever has to pay.
    if (interestIsCovered(asOf)) {
        return DebtValuation(
            remainingPrincipal = activePrincipal.setScale(2, RoundingMode.HALF_UP),
            accruedInterest = BigDecimal.ZERO,
            grossAccruedInterest = BigDecimal.ZERO,
            totalPayableToday = activePrincipal.setScale(2, RoundingMode.HALF_UP),
            monthlyInterestEstimate = BigDecimal.ZERO,
            elapsedDays = 0L,
        )
    }

    // Interest on a subsidised loan starts at repayment, not at disbursement: the covered years
    // are not arrears that appear the day the subsidy ends.
    val interestFrom = if (interestCoveredBySubsidy) repaymentStartDate ?: startDate else startDate
    val days = ChronoUnit.DAYS.between(interestFrom, asOf).coerceAtLeast(0L)
    val annualRateDecimal: Double = when (rateMode) {
        InterestRateMode.ANNUAL_PERCENT -> rateValue.toDouble() / 100.0
        InterestRateMode.MONTHLY_RUPEES_PER_HUNDRED -> (rateValue.toDouble() * 12.0) / 100.0
    }
    val monthlyRateDecimal = annualRateDecimal / 12.0
    val p = activePrincipal.toDouble()
    val years = days / 365.0
    val months = days / 30.4375

    val interestDouble = when (compounding) {
        InterestCompounding.SIMPLE -> p * annualRateDecimal * years
        InterestCompounding.COMPOUND_YEARLY -> p * ((1.0 + annualRateDecimal).pow(years) - 1.0)
        InterestCompounding.COMPOUND_MONTHLY -> p * ((1.0 + monthlyRateDecimal).pow(months) - 1.0)
    }.coerceAtLeast(0.0)

    val gross = BigDecimal.valueOf(interestDouble).setScale(2, RoundingMode.HALF_UP)
    // Interest handed over in cash is not still owed. Without this, a loan whose "vaddi" is paid
    // every month would show a steadily growing arrears pile that does not exist.
    val accrued = (gross - interestPaidAmount).coerceAtLeast(BigDecimal.ZERO)
        .setScale(2, RoundingMode.HALF_UP)
    val monthlyEst = BigDecimal.valueOf(p * monthlyRateDecimal).setScale(2, RoundingMode.HALF_UP)
    val total = (activePrincipal + accrued).setScale(2, RoundingMode.HALF_UP)

    return DebtValuation(
        remainingPrincipal = activePrincipal.setScale(2, RoundingMode.HALF_UP),
        accruedInterest = accrued,
        grossAccruedInterest = gross,
        totalPayableToday = total,
        monthlyInterestEstimate = monthlyEst,
        elapsedDays = days,
    )
}