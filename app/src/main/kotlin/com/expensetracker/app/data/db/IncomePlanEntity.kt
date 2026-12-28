package com.expensetracker.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.time.YearMonth

/**
 * One stretch of time on a known income.
 *
 * These are **entered**, not inferred. The payoff plan used to average the last six months of
 * recorded transactions to guess what was left over each month, which answers the wrong question:
 * a plan is about what happens next, and an income that is about to change — a stipend ending, a
 * salary starting — is invisible in past data. A guess like that is confidently wrong, which is
 * worse than asking.
 *
 * [endMonth] is inclusive; null means "from here on", which only the last phase should use.
 */
@Entity(tableName = "income_phases")
data class IncomePhaseEntity(
    @PrimaryKey val id: String,
    val label: String,
    val monthlyIncome: BigDecimal,
    val startMonth: YearMonth,
    val endMonth: YearMonth? = null,
    val sortOrder: Int = 0,
    val createdAtMillis: Long = System.currentTimeMillis(),
)

/**
 * The part of the income plan that does not change from phase to phase.
 *
 * One row, always id [SINGLETON_ID].
 */
@Entity(tableName = "income_plan_settings")
data class IncomePlanSettingsEntity(
    @PrimaryKey val id: Int = SINGLETON_ID,
    val monthlyLivingCost: BigDecimal,
    /** Held back every month and never put towards debt. Default zero: someone who wants no
     * cushion should not have one imposed, and someone who does can say so. */
    val monthlyBuffer: BigDecimal = BigDecimal.ZERO,
    /**
     * The emergency fund to build before spare money starts going at the debts.
     *
     * Zero by default. Someone with no cushion stops following their plan the first time a tyre
     * needs replacing, but imposing one on someone who does not want it is just as wrong.
     */
    val cushionTarget: BigDecimal = BigDecimal.ZERO,
    /** How much of that target is already set aside. Typed in, like everything else here. */
    val cushionSaved: BigDecimal = BigDecimal.ZERO,
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}
