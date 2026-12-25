package com.expensetracker.core.debt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.YearMonth

/** Invented figures throughout; each case exists to pin a behaviour, not an amount. */
class DebtPlanComparerTest {

    private val start = YearMonth.of(2030, 1)

    private fun flatPlan(income: String, living: String) = IncomePlan(
        phases = listOf(IncomePhase("Steady", BigDecimal(income), start)),
        monthlyLivingCost = BigDecimal(living),
    )

    /**
     * The trade-off case the whole comparison exists for.
     *
     * A large informal loan at a punishing rate sits beside a bank loan with an instalment, a
     * late fee and no patience. Income is comfortable for six months and then drops. Chasing the
     * dear money is genuinely cheapest; clearing the bank loan first is genuinely safer. Neither
     * is wrong, and a single recommendation would have to hide one of them.
     */
    private fun tradeOffCase(): DebtPlanComparison {
        val income = IncomePlan(
            phases = listOf(
                IncomePhase("Good", BigDecimal("45000"), start, start.plusMonths(5)),
                IncomePhase("Tight", BigDecimal("24000"), start.plusMonths(6)),
            ),
            monthlyLivingCost = BigDecimal("15000"),
        )
        val debts = listOf(
            PlannedDebt(
                id = "informal", name = "Relative", owner = DebtOwner.FATHER,
                originalPrincipal = BigDecimal("200000"), principal = BigDecimal("200000"),
                annualRatePercent = 30.0,
            ),
            PlannedDebt(
                id = "bank", name = "Bank loan", owner = DebtOwner.ME,
                originalPrincipal = BigDecimal("120000"), principal = BigDecimal("120000"),
                annualRatePercent = 10.0,
                minimumPayment = BigDecimal("10000"),
                latePenaltyAmount = BigDecimal("250"),
                lenderKind = LenderKind.BANK,
                flexibility = Flexibility.FIXED_DEADLINE,
            ),
        )
        return DebtPlanComparer.compare(debts, income, start)
    }

    @Test
    fun `the cheapest plan and the safest plan can be different plans`() {
        val comparison = tradeOffCase()

        assertEquals(PayoffStrategy.HIGHEST_RATE, comparison.cheapest.outcome.strategy)
        assertNotEquals(comparison.cheapest.outcome.strategy, comparison.safest.outcome.strategy)
        assertFalse(comparison.cheapestIsAlsoSafest)
    }

    @Test
    fun `the safest plan trades money for fewer penalty months`() {
        val comparison = tradeOffCase()
        val cheapest = comparison.cheapest.outcome
        val safest = comparison.safest.outcome

        assertTrue(safest.plan.penaltyMonths < cheapest.plan.penaltyMonths)
        assertEquals(0, safest.plan.penaltyMonths)
        // And it costs more, which is the trade being made.
        assertTrue(safest.totalCost > cheapest.totalCost)
        // It also leaves money in hand in the tightest month, where the cheap plan does not.
        assertTrue(safest.plan.worstMonthCashLeft > BigDecimal.ZERO)
        assertTrue(cheapest.plan.worstMonthCashLeft < BigDecimal.ZERO)
    }

    @Test
    fun `each pick explains itself in one sentence`() {
        val comparison = tradeOffCase()

        assertTrue(comparison.cheapest.reason.isNotBlank())
        assertTrue(comparison.safest.reason.contains("late fee"))
        assertTrue(comparison.balanced.reason.contains("weights you set"))
    }

    @Test
    fun `when nothing is being traded away it says so`() {
        // One plain debt, no fees, no deadlines: every ordering behaves the same way.
        val debts = listOf(
            PlannedDebt(
                id = "a", name = "Only one", owner = DebtOwner.ME,
                originalPrincipal = BigDecimal("50000"), principal = BigDecimal("50000"),
                annualRatePercent = 15.0,
            ),
        )
        val comparison = DebtPlanComparer.compare(debts, flatPlan("40000", "20000"), start)

        assertTrue(comparison.cheapestIsAlsoSafest)
        assertTrue(comparison.safest.reason.contains("Also the cheapest"))
    }

    @Test
    fun `the do-nothing baseline is measured but never recommended`() {
        val comparison = tradeOffCase()

        assertEquals(PayoffStrategy.MINIMUMS_ONLY, comparison.baseline.strategy)
        assertEquals(PayoffStrategy.entries.size, comparison.outcomes.size)
        assertEquals(PayoffStrategy.entries.size - 1, comparison.plans.size)
        listOf(comparison.cheapest, comparison.safest, comparison.balanced).forEach { pick ->
            assertNotEquals(PayoffStrategy.MINIMUMS_ONLY, pick.outcome.strategy)
        }
        // The baseline is what "saves ₹X" is measured against, and it never finishes.
        assertNull(comparison.baseline.monthsToDebtFree)
    }

    @Test
    fun `savings are measured over the same stretch of months, not against an endless baseline`() {
        val comparison = tradeOffCase()
        val cheapest = comparison.cheapest.outcome
        val baselineOverSamePeriod = comparison.baseline.plan.costThrough(cheapest.plan.months.size)

        assertEquals(
            (baselineOverSamePeriod - cheapest.totalCost).setScale(2, java.math.RoundingMode.HALF_UP),
            cheapest.savedVsBaseline,
        )
        // Sanity: the honest figure is nothing like the baseline's lifetime total.
        assertTrue(cheapest.savedVsBaseline < comparison.baseline.totalCost)
    }

    @Test
    fun `the balanced pick is always the weighted plan`() {
        assertEquals(PayoffStrategy.WEIGHTED, tradeOffCase().balanced.outcome.strategy)
    }

    @Test
    fun `only the phase that cannot keep up is flagged`() {
        val income = IncomePlan(
            phases = listOf(
                IncomePhase("Phase one", BigDecimal("14000"), start, start.plusMonths(5)),
                IncomePhase("Phase two", BigDecimal("70000"), start.plusMonths(6)),
            ),
            monthlyLivingCost = BigDecimal("9000"),
        )
        val debts = listOf(
            PlannedDebt(
                id = "loan", name = "Loan", owner = DebtOwner.FATHER,
                originalPrincipal = BigDecimal("300000"), principal = BigDecimal("300000"),
                annualRatePercent = 24.0,
            ),
        )
        val comparison = DebtPlanComparer.compare(debts, income, start)

        assertEquals(listOf("Phase one"), comparison.unaffordablePhases.map { it.label })
        assertFalse(comparison.isFullyAffordable)
        assertTrue(comparison.phases.single { it.label == "Phase two" }.coversInterest)
        assertTrue(comparison.unaffordablePhases.single().shortfall > BigDecimal.ZERO)
    }

    @Test
    fun `the factor grid scores every plan with the best at one`() {
        val comparison = tradeOffCase()
        val grid = comparison.factorGrid()

        assertEquals(comparison.plans.size, grid.size)
        assertEquals(1.0, grid.maxOf { it.interest }, 1e-9)
        assertEquals(1.0, grid.maxOf { it.penaltySafety }, 1e-9)
        val cheapestRow = grid.single { it.strategy == comparison.cheapest.outcome.strategy }
        assertEquals("the cheapest plan scores best on interest", 1.0, cheapestRow.interest, 1e-9)
    }

    @Test
    fun `interest is reported per owner for the chosen plan`() {
        val comparison = tradeOffCase()
        val byOwner = comparison.cheapest.outcome.plan.interestByOwner

        assertEquals(setOf(DebtOwner.FATHER, DebtOwner.ME), byOwner.keys)
        // The 30% debt is the father's and it is the big one, so it carries most of the interest.
        assertTrue(byOwner.getValue(DebtOwner.FATHER) > byOwner.getValue(DebtOwner.ME))
    }

    @Test
    fun `a debt whose lender charges for paying early can make rushing it the wrong move`() {
        val income = flatPlan("50000", "20000")
        fun comparison(chargePercent: Double) = DebtPlanComparer.compare(
            listOf(
                PlannedDebt(
                    id = "charged", name = "Foreclosure fee", owner = DebtOwner.ME,
                    originalPrincipal = BigDecimal("150000"), principal = BigDecimal("150000"),
                    annualRatePercent = 14.0, minimumPayment = BigDecimal("6000"),
                    prepaymentChargePercent = chargePercent, lenderKind = LenderKind.BANK,
                ),
                PlannedDebt(
                    id = "free", name = "No fee", owner = DebtOwner.ME,
                    originalPrincipal = BigDecimal("150000"), principal = BigDecimal("150000"),
                    annualRatePercent = 13.0,
                ),
            ),
            income,
            start,
        )

        val free = comparison(0.0)
        val charged = comparison(5.0)

        assertEquals(BigDecimal("0.00"), free.cheapest.outcome.plan.totalPrepaymentCharges)
        // With a charge in play, the cheapest plan costs more than the same case without one.
        assertTrue(charged.cheapest.outcome.totalCost > free.cheapest.outcome.totalCost)
        assertNotNull(charged.cheapest.outcome.monthsToDebtFree)
    }
}
