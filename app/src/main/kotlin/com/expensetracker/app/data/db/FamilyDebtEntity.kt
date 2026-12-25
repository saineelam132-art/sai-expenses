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
    val principalAmount: BigDecimal,
    val repaidAmount: BigDecimal = BigDecimal.ZERO,
    val startDate: LocalDate,
    val rateValue: BigDecimal,
    val rateMode: InterestRateMode = InterestRateMode.ANNUAL_PERCENT,
    val compounding: InterestCompounding = InterestCompounding.SIMPLE,
    val notes: String? = null,
    val isSettled: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis(),
)

data class DebtValuation(
    val remainingPrincipal: BigDecimal,
    val accruedInterest: BigDecimal,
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
            totalPayableToday = BigDecimal.ZERO,
            monthlyInterestEstimate = BigDecimal.ZERO,
            elapsedDays = 0L,
        )
    }

    val days = ChronoUnit.DAYS.between(startDate, asOf).coerceAtLeast(0L)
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

    val accrued = BigDecimal.valueOf(interestDouble).setScale(2, RoundingMode.HALF_UP)
    val monthlyEst = BigDecimal.valueOf(p * monthlyRateDecimal).setScale(2, RoundingMode.HALF_UP)
    val total = (activePrincipal + accrued).setScale(2, RoundingMode.HALF_UP)

    return DebtValuation(
        remainingPrincipal = activePrincipal.setScale(2, RoundingMode.HALF_UP),
        accruedInterest = accrued,
        totalPayableToday = total,
        monthlyInterestEstimate = monthlyEst,
        elapsedDays = days,
    )
}