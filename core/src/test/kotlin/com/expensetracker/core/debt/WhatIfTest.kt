package com.expensetracker.core.debt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.YearMonth

/** Invented figures throughout. */
class WhatIfTest {

    private val start = YearMonth.of(2030, 1)

    private val income = IncomePlan(
        phases = listOf(IncomePhase("Steady", BigDecimal("40000"), start)),
        monthlyLivingCost = BigDecimal("22000"),
    )

    private val debts = listOf(
        PlannedDebt(
            id = "a", name = "Loan", owner = DebtOwner.ME,
            originalPrincipal = BigDecimal("200000"), principal = BigDecimal("200000"),
            annualRatePercent = 18.0,
        ),
    )

    private fun months(whatIf: WhatIf) =
        DebtPlanner.simulate(debts, income, start, PayoffStrategy.HIGHEST_RATE, whatIf = whatIf)
            .monthsToDebtFree

    @Test
    fun `nothing changed means nothing changes`() {
        assertFalse(WhatIf.NONE.isActive)
        assertEquals(BigDecimal("18000.00"), WhatIf.NONE.surplusFor(income, start, start))
        assertEquals(income.surplusFor(start), WhatIf.NONE.surplusFor(income, start, start))
    }

    @Test
    fun `an extra payment every month shortens the plan`() {
        val base = requireNotNull(months(WhatIf.NONE))
        val withExtra = requireNotNull(months(WhatIf(extraMonthly = BigDecimal("6000"))))

        assertTrue(withExtra < base)
    }

    @Test
    fun `a lump sum lands in its own month and nowhere else`() {
        val bonusMonth = start.plusMonths(3)
        val whatIf = WhatIf(lumpSum = BigDecimal("50000"), lumpSumMonth = bonusMonth)

        assertEquals(BigDecimal("18000.00"), whatIf.surplusFor(income, start, start))
        assertEquals(BigDecimal("68000.00"), whatIf.surplusFor(income, bonusMonth, start))
        assertEquals(BigDecimal("18000.00"), whatIf.surplusFor(income, bonusMonth.plusMonths(1), start))
    }

    @Test
    fun `a lump sum with no month named lands in the first month of the plan`() {
        val whatIf = WhatIf(lumpSum = BigDecimal("50000"))

        assertEquals(BigDecimal("68000.00"), whatIf.surplusFor(income, start, start))
        assertEquals(BigDecimal("18000.00"), whatIf.surplusFor(income, start.plusMonths(1), start))
    }

    @Test
    fun `a bonus brings the payoff date forward`() {
        val base = requireNotNull(months(WhatIf.NONE))
        val withBonus = requireNotNull(months(WhatIf(lumpSum = BigDecimal("60000"))))

        assertTrue(withBonus < base)
    }

    @Test
    fun `income down twenty percent is taken off income, before living costs`() {
        val cut = WhatIf(incomeScale = 0.8)

        // 40,000 becomes 32,000; living costs are unchanged, so the surplus falls by the full
        // 8,000 rather than by a fifth of the surplus.
        assertEquals(BigDecimal("10000.00"), cut.surplusFor(income, start, start))
        assertTrue(cut.isActive)
    }

    @Test
    fun `a plan that only works at full income is shown not to work at eighty percent`() {
        // 400,000 at 18% costs 6,000 a month in interest. A 12,000 surplus clears it; the
        // same income cut by a fifth leaves 4,800, which does not even stand still.
        val tight = IncomePlan(
            phases = listOf(IncomePhase("Steady", BigDecimal("36000"), start)),
            monthlyLivingCost = BigDecimal("24000"),
        )
        val heavy = listOf(
            PlannedDebt(
                id = "a", name = "Loan", owner = DebtOwner.ME,
                originalPrincipal = BigDecimal("400000"), principal = BigDecimal("400000"),
                annualRatePercent = 18.0,
            ),
        )

        val atFullIncome = DebtPlanner.simulate(heavy, tight, start, PayoffStrategy.HIGHEST_RATE)
        val atEightyPercent = DebtPlanner.simulate(
            heavy, tight, start, PayoffStrategy.HIGHEST_RATE, whatIf = WhatIf(incomeScale = 0.8),
        )

        assertNotNull("12,000 a month covers the interest and then some", atFullIncome.debtFreeMonth)
        assertNull("4,800 a month does not even cover the interest", atEightyPercent.debtFreeMonth)
        assertTrue(atEightyPercent.months.none { it.coveredInterest })
    }

    @Test
    fun `the scenario is carried into every plan of a comparison, and recorded on it`() {
        val whatIf = WhatIf(extraMonthly = BigDecimal("5000"))
        val plain = DebtPlanComparer.compare(debts, income, start)
        val scenario = DebtPlanComparer.compare(debts, income, start, whatIf = whatIf)

        assertEquals(whatIf, scenario.whatIf)
        assertFalse(plain.whatIf.isActive)
        scenario.plans.forEach { outcome ->
            val same = plain.outcomeFor(outcome.strategy)
            assertNotNull(same)
            assertTrue(
                "every plan should finish sooner with more money",
                requireNotNull(outcome.monthsToDebtFree) <= requireNotNull(same!!.monthsToDebtFree),
            )
        }
    }
}
