package com.expensetracker.core.debt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.YearMonth

/**
 * Every figure here is invented. The planner is exercised with round sample numbers that make the
 * arithmetic checkable by hand; nobody's real income or debts belong in a test file.
 */
class DebtPlannerTest {

    private val start: YearMonth = YearMonth.of(2030, 1)

    private fun debt(
        id: String,
        principal: String,
        ratePercent: Double,
        minimum: String? = null,
        accrual: Accrual = Accrual.SIMPLE,
    ) = PlannedDebt(
        id = id,
        name = id,
        holder = "Sample",
        principal = BigDecimal(principal),
        annualRatePercent = ratePercent,
        minimumPayment = minimum?.let { BigDecimal(it) },
        accrual = accrual,
    )

    /** Two phases: a low one for six months, then a higher one with no end. */
    private fun twoPhasePlan(
        first: String,
        second: String,
        living: String,
        buffer: String = "0",
    ) = IncomePlan(
        phases = listOf(
            IncomePhase("Phase one", BigDecimal(first), start, start.plusMonths(5)),
            IncomePhase("Phase two", BigDecimal(second), start.plusMonths(6)),
        ),
        monthlyLivingCost = BigDecimal(living),
        monthlyBuffer = BigDecimal(buffer),
    )

    private fun flatPlan(income: String, living: String, buffer: String = "0") = IncomePlan(
        phases = listOf(IncomePhase("Flat", BigDecimal(income), start)),
        monthlyLivingCost = BigDecimal(living),
        monthlyBuffer = BigDecimal(buffer),
    )

    // ---- the income plan itself ----------------------------------------------------------------

    @Test
    fun `surplus is income minus living cost minus buffer`() {
        val plan = flatPlan(income = "40000", living = "10000", buffer = "5000")
        assertEquals(BigDecimal("25000.00"), plan.surplusFor(start))
    }

    @Test
    fun `the phase changes at month seven, not before`() {
        val plan = twoPhasePlan(first = "20000", second = "50000", living = "8000")
        // Months 1-6 are the first phase.
        assertEquals(BigDecimal("12000.00"), plan.surplusFor(start))
        assertEquals(BigDecimal("12000.00"), plan.surplusFor(start.plusMonths(5)))
        // Month 7 onwards is the second.
        assertEquals(BigDecimal("42000.00"), plan.surplusFor(start.plusMonths(6)))
        assertEquals(BigDecimal("42000.00"), plan.surplusFor(start.plusMonths(40)))
    }

    @Test
    fun `a month before the plan starts has no income`() {
        val plan = flatPlan(income = "40000", living = "10000")
        assertEquals(BigDecimal.ZERO, plan.incomeFor(start.minusMonths(1)))
    }

    @Test
    fun `a phase whose income misses the living cost gives a negative surplus`() {
        val plan = flatPlan(income = "6000", living = "10000")
        assertEquals(BigDecimal("-4000.00"), plan.surplusFor(start))
    }

    // ---- the phase change shows up in the simulation --------------------------------------------

    @Test
    fun `the plan speeds up at the month the income phase changes`() {
        val debts = listOf(debt("loan", "400000", 12.0))
        val plan = DebtPlanner.simulate(
            debts,
            twoPhasePlan(first = "20000", second = "50000", living = "8000"),
            start,
            PayoffStrategy.AVALANCHE,
        )

        val monthSix = plan.months.single { it.index == 6 }
        val monthSeven = plan.months.single { it.index == 7 }

        assertEquals("Phase one", monthSix.phaseLabel)
        assertEquals("Phase two", monthSeven.phaseLabel)
        assertEquals(BigDecimal("12000.00"), monthSix.surplus)
        assertEquals(BigDecimal("42000.00"), monthSeven.surplus)
        assertTrue(
            "more should go to principal once the higher phase starts",
            monthSeven.extraToTarget > monthSix.extraToTarget,
        )
    }

    @Test
    fun `balances fall faster after the phase change`() {
        val debts = listOf(debt("loan", "400000", 12.0))
        val plan = DebtPlanner.simulate(
            debts,
            twoPhasePlan(first = "20000", second = "50000", living = "8000"),
            start,
            PayoffStrategy.AVALANCHE,
        )
        fun balanceAt(i: Int) = plan.months.single { it.index == i }.balances.getValue("loan")

        val droppedInPhaseOne = balanceAt(1) - balanceAt(6)
        val droppedInPhaseTwo = balanceAt(7) - balanceAt(12)
        assertTrue("phase two should clear more principal", droppedInPhaseTwo > droppedInPhaseOne)
    }

    // ---- two debts at different rates -----------------------------------------------------------

    @Test
    fun `each debt accrues at its own rate`() {
        val debts = listOf(debt("cheap", "100000", 6.0), debt("dear", "100000", 24.0))
        // 100000 at 6% is 500 a month; at 24% it is 2000. Together, 2500.
        assertEquals(BigDecimal("500.00"), debts[0].monthlyInterest)
        assertEquals(BigDecimal("2000.00"), debts[1].monthlyInterest)

        val plan = DebtPlanner.simulate(debts, flatPlan("60000", "20000"), start, PayoffStrategy.AVALANCHE)
        assertEquals(BigDecimal("2500.00"), plan.months.first().interestCharged)
    }

    @Test
    fun `avalanche targets the dearer debt, snowball the smaller one`() {
        val debts = listOf(debt("big-cheap", "200000", 8.0), debt("small-dear", "50000", 26.0))
        val income = flatPlan("70000", "20000")

        val avalanche = DebtPlanner.simulate(debts, income, start, PayoffStrategy.AVALANCHE)
        val snowball = DebtPlanner.simulate(debts, income, start, PayoffStrategy.SNOWBALL)

        assertEquals("small-dear", avalanche.months.first().targetDebtId)
        assertEquals("small-dear", snowball.months.first().targetDebtId)

        // Make the dear one the larger, so the two strategies genuinely disagree.
        val swapped = listOf(debt("big-dear", "200000", 26.0), debt("small-cheap", "50000", 8.0))
        assertEquals(
            "big-dear",
            DebtPlanner.simulate(swapped, income, start, PayoffStrategy.AVALANCHE).months.first().targetDebtId,
        )
        assertEquals(
            "small-cheap",
            DebtPlanner.simulate(swapped, income, start, PayoffStrategy.SNOWBALL).months.first().targetDebtId,
        )
    }

    @Test
    fun `the recommendation is the one that pays less interest`() {
        val debts = listOf(debt("big-dear", "200000", 26.0), debt("small-cheap", "50000", 8.0))
        val comparison = DebtPlanner.compare(debts, flatPlan("70000", "20000"), start)

        assertEquals(PayoffStrategy.AVALANCHE, comparison.recommended.strategy)
        assertTrue(
            "recommended must not pay more interest than the alternative",
            comparison.recommended.totalInterestPaid <= comparison.alternative.totalInterestPaid,
        )
        assertTrue("the saving is worth naming", comparison.interestSaved > BigDecimal.ZERO)
        assertNotNull(comparison.monthsSaved)
    }

    @Test
    fun `equal rates are broken by the smaller balance`() {
        val debts = listOf(debt("larger", "90000", 18.0), debt("smaller", "30000", 18.0))
        val plan = DebtPlanner.simulate(debts, flatPlan("60000", "20000"), start, PayoffStrategy.AVALANCHE)
        assertEquals("smaller", plan.months.first().targetDebtId)
        assertEquals("smaller", plan.firstTarget?.id)
    }

    // ---- a debt with no interest -----------------------------------------------------------------

    @Test
    fun `an interest-free debt is paid down and charges nothing`() {
        val debts = listOf(debt("friend", "24000", 0.0))
        val plan = DebtPlanner.simulate(debts, flatPlan("20000", "12000"), start, PayoffStrategy.AVALANCHE)

        assertEquals(BigDecimal("0.00"), plan.totalInterestPaid)
        assertEquals(BigDecimal("0.00"), plan.months.first().interestCharged)
        // 8000 a month against 24000.
        assertEquals(3, plan.monthsToDebtFree)
        assertEquals(start.plusMonths(2), plan.debtFreeMonth)
    }

    @Test
    fun `an interest-free debt is attacked last by avalanche`() {
        val debts = listOf(debt("free", "20000", 0.0), debt("charged", "20000", 20.0))
        val plan = DebtPlanner.simulate(debts, flatPlan("50000", "20000"), start, PayoffStrategy.AVALANCHE)
        assertEquals("charged", plan.firstTarget?.id)
    }

    // ---- the surplus not covering the interest ----------------------------------------------------

    @Test
    fun `a phase whose surplus misses the interest is reported, with the shortfall`() {
        // 500000 at 24% costs 10000 a month; the surplus is 4000.
        val debts = listOf(debt("heavy", "500000", 24.0))
        val comparison = DebtPlanner.compare(debts, flatPlan("18000", "14000"), start, horizonMonths = 24)

        assertFalse(comparison.isFullyAffordable)
        val phase = comparison.unaffordablePhases.single()
        assertEquals(BigDecimal("4000.00"), phase.surplus)
        assertTrue("the shortfall should be named", phase.shortfall > BigDecimal.ZERO)
        assertNull("no payoff date for a plan that never finishes", comparison.recommended.monthsToDebtFree)
    }

    @Test
    fun `an unaffordable month is flagged on the row itself`() {
        val debts = listOf(debt("heavy", "500000", 24.0))
        val plan = DebtPlanner.simulate(debts, flatPlan("18000", "14000"), start, PayoffStrategy.AVALANCHE, 12)
        assertTrue(plan.months.none { it.coveredInterest })
    }

    @Test
    fun `only the phase that cannot keep up is flagged`() {
        // Tight for the first six months, comfortable after.
        val debts = listOf(debt("loan", "300000", 24.0))
        val comparison = DebtPlanner.compare(
            debts,
            twoPhasePlan(first = "14000", second = "70000", living = "9000"),
            start,
        )
        assertEquals(listOf("Phase one"), comparison.unaffordablePhases.map { it.label })
        assertTrue(comparison.phases.single { it.label == "Phase two" }.coversInterest)
    }

    @Test
    fun `a comfortable plan is fully affordable and finishes`() {
        val debts = listOf(debt("a", "60000", 14.0), debt("b", "25000", 9.0))
        val comparison = DebtPlanner.compare(debts, twoPhasePlan("26000", "58000", "12000"), start)

        assertTrue(comparison.isFullyAffordable)
        assertNotNull(comparison.recommended.monthsToDebtFree)
        assertEquals(2, comparison.recommended.cleared.size)
    }

    // ---- minimum payments --------------------------------------------------------------------------

    @Test
    fun `an explicit instalment is paid on every debt, not only the target`() {
        val debts = listOf(
            debt("emi", "60000", 12.0, minimum = "5000"),
            debt("target", "20000", 20.0),
        )
        val plan = DebtPlanner.simulate(debts, flatPlan("40000", "15000"), start, PayoffStrategy.AVALANCHE)
        val first = plan.months.first()

        assertEquals("target", first.targetDebtId)
        // The instalment debt still shrank, despite not being the target.
        assertTrue(first.balances.getValue("emi") < BigDecimal("60000"))
    }

    @Test
    fun `with no instalment the minimum is that month's interest`() {
        val debts = listOf(debt("a", "100000", 12.0), debt("b", "100000", 12.0))
        val plan = DebtPlanner.simulate(debts, flatPlan("29000", "27000"), start, PayoffStrategy.AVALANCHE, 6)
        // 2000 available, interest is 1000 each: both covered, neither grows.
        assertTrue(plan.months.all { it.coveredInterest })
    }

    // ---- edges ---------------------------------------------------------------------------------------

    @Test
    fun `no debts means nothing to plan`() {
        val plan = DebtPlanner.simulate(emptyList(), flatPlan("50000", "20000"), start, PayoffStrategy.AVALANCHE)
        assertEquals(0, plan.monthsToDebtFree)
        assertTrue(plan.months.isEmpty())
    }

    @Test
    fun `a settled debt is ignored`() {
        val debts = listOf(debt("gone", "0", 18.0), debt("live", "10000", 18.0))
        val plan = DebtPlanner.simulate(debts, flatPlan("40000", "20000"), start, PayoffStrategy.AVALANCHE)
        assertEquals("live", plan.cleared.single().id)
    }

    @Test
    fun `clearing one debt frees its minimum for the next`() {
        val debts = listOf(debt("first", "10000", 18.0), debt("second", "10000", 18.0))
        val plan = DebtPlanner.simulate(debts, flatPlan("25000", "20000"), start, PayoffStrategy.SNOWBALL)
        val gapToFirst = plan.cleared[0].monthIndex
        val gapToSecond = plan.cleared[1].monthIndex - plan.cleared[0].monthIndex
        assertTrue("the second should not take longer than the first", gapToSecond <= gapToFirst)
    }

    @Test
    fun `every month row names its phase and target`() {
        val debts = listOf(debt("a", "30000", 15.0))
        val plan = DebtPlanner.simulate(debts, twoPhasePlan("25000", "50000", "10000"), start, PayoffStrategy.AVALANCHE)
        plan.months.forEach { row ->
            assertTrue("a row should name its phase", row.phaseLabel.isNotBlank())
            assertEquals(start.plusMonths((row.index - 1).toLong()), row.month)
        }
    }

    @Test
    fun `interest already run up has to be cleared before the debt is gone`() {
        val start = YearMonth.of(2030, 1)
        val income = IncomePlan(
            phases = listOf(IncomePhase("Job", BigDecimal("26000"), start)),
            monthlyLivingCost = BigDecimal("6000"),
        )
        val withoutArrears = PlannedDebt(
            id = "a",
            name = "Lender",
            holder = "Me",
            principal = BigDecimal("100000"),
            annualRatePercent = 0.0,
        )
        val withArrears = withoutArrears.copy(openArrears = BigDecimal("40000"))

        val clean = DebtPlanner.compare(listOf(withoutArrears), income, start)
        val owing = DebtPlanner.compare(listOf(withArrears), income, start)

        assertEquals(BigDecimal("100000.00"), clean.totalOwed)
        assertEquals(BigDecimal("140000.00"), owing.totalOwed)

        val cleanMonths = requireNotNull(clean.recommended.monthsToDebtFree)
        val owingMonths = requireNotNull(owing.recommended.monthsToDebtFree)
        // 40,000 more to find at 20,000 a month is two more months, not none.
        assertEquals(cleanMonths + 2, owingMonths)
    }

    @Test
    fun `a debt that is nothing but arrears is still planned for`() {
        val start = YearMonth.of(2030, 1)
        val income = IncomePlan(
            phases = listOf(IncomePhase("Job", BigDecimal("25000"), start)),
            monthlyLivingCost = BigDecimal("10000"),
        )
        val arrearsOnly = PlannedDebt(
            id = "a",
            name = "Settled principal, unpaid interest",
            holder = "Me",
            principal = BigDecimal.ZERO,
            annualRatePercent = 18.0,
            openArrears = BigDecimal("30000"),
        )

        val plan = DebtPlanner.compare(listOf(arrearsOnly), income, start)

        assertEquals(BigDecimal("30000.00"), plan.totalOwed)
        assertEquals(2, plan.recommended.monthsToDebtFree)
        // Arrears do not themselves earn interest, so nothing is charged along the way.
        assertEquals(BigDecimal("0.00"), plan.recommended.totalInterestPaid)
    }
}
