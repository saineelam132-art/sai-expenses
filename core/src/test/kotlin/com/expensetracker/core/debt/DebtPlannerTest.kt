package com.expensetracker.core.debt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.YearMonth

/**
 * Every figure here is invented. The point of each test is a behaviour, not an amount, so the
 * numbers are chosen to make the behaviour visible and nothing else.
 */
class DebtPlannerTest {

    private val start = YearMonth.of(2030, 1)

    private fun debt(
        id: String,
        principal: String,
        annualRate: Double,
        name: String = id,
        owner: DebtOwner = DebtOwner.ME,
        accrual: Accrual = Accrual.SIMPLE,
        minimum: String? = null,
        due: YearMonth? = null,
        prepayPercent: Double = 0.0,
        penalty: String = "0",
        arrears: String = "0",
        chargedSoFar: String? = null,
        original: String? = null,
        lender: LenderKind = LenderKind.INFORMAL,
        flexibility: Flexibility = Flexibility.FLEXIBLE,
    ) = PlannedDebt(
        id = id,
        name = name,
        owner = owner,
        originalPrincipal = BigDecimal(original ?: principal),
        principal = BigDecimal(principal),
        openArrears = BigDecimal(arrears),
        interestChargedSoFar = BigDecimal(chargedSoFar ?: arrears),
        annualRatePercent = annualRate,
        accrual = accrual,
        lenderKind = lender,
        flexibility = flexibility,
        dueMonth = due,
        minimumPayment = minimum?.let { BigDecimal(it) },
        prepaymentChargePercent = prepayPercent,
        latePenaltyAmount = BigDecimal(penalty),
    )

    private fun flatPlan(income: String, living: String) = IncomePlan(
        phases = listOf(IncomePhase("Steady", BigDecimal(income), start)),
        monthlyLivingCost = BigDecimal(living),
    )

    private fun twoPhasePlan(first: String, second: String, living: String) = IncomePlan(
        phases = listOf(
            IncomePhase("Phase one", BigDecimal(first), start, start.plusMonths(5)),
            IncomePhase("Phase two", BigDecimal(second), start.plusMonths(6)),
        ),
        monthlyLivingCost = BigDecimal(living),
    )

    // ---- the income phases -------------------------------------------------------------------

    @Test
    fun `the plan changes pace in the month the second phase starts`() {
        val debts = listOf(debt("a", "400000", 12.0))
        val plan = DebtPlanner.simulate(
            debts,
            twoPhasePlan(first = "25000", second = "60000", living = "9000"),
            start,
            PayoffStrategy.HIGHEST_RATE,
        )

        val monthSix = plan.months[5]
        val monthSeven = plan.months[6]
        assertEquals("Phase one", monthSix.phaseLabel)
        assertEquals("Phase two", monthSeven.phaseLabel)
        assertEquals(BigDecimal("16000.00"), monthSix.surplus)
        assertEquals(BigDecimal("51000.00"), monthSeven.surplus)
        // The jump shows up as a jump in what comes off the debt, not as an average.
        assertTrue(monthSeven.extraToTarget > monthSix.extraToTarget)
    }

    @Test
    fun `a month no phase covers has no income rather than the last one's`() {
        val gapped = IncomePlan(
            phases = listOf(IncomePhase("Short contract", BigDecimal("40000"), start, start.plusMonths(2))),
            monthlyLivingCost = BigDecimal("10000"),
        )
        assertEquals(BigDecimal("30000.00"), gapped.surplusFor(start))
        assertEquals(BigDecimal("-10000.00"), gapped.surplusFor(start.plusMonths(4)))
    }

    // ---- interest mechanics ------------------------------------------------------------------

    @Test
    fun `each debt accrues at its own rate, not a shared one`() {
        val debts = listOf(debt("cheap", "100000", 6.0), debt("dear", "100000", 36.0))
        val plan = DebtPlanner.simulate(debts, flatPlan("50000", "20000"), start, PayoffStrategy.MINIMUMS_ONLY, horizonMonths = 1)

        // 0.5% and 3% of a lakh.
        assertEquals(BigDecimal("3500.00"), plan.months.single().interestCharged)
    }

    @Test
    fun `unpaid interest capitalises on a compounding debt and sits as arrears on a simple one`() {
        val tight = flatPlan("20000", "19000")
        val simple = DebtPlanner.simulate(
            listOf(debt("s", "100000", 24.0, accrual = Accrual.SIMPLE)),
            tight, start, PayoffStrategy.MINIMUMS_ONLY, horizonMonths = 24,
        )
        val compounding = DebtPlanner.simulate(
            listOf(debt("c", "100000", 24.0, accrual = Accrual.COMPOUNDING)),
            tight, start, PayoffStrategy.MINIMUMS_ONLY, horizonMonths = 24,
        )

        assertNull(simple.monthsToDebtFree)
        assertNull(compounding.monthsToDebtFree)
        // Both holes deepen; the compounding one deepens faster, because its unpaid interest
        // starts earning too.
        val lastSimple = simple.months.last().balances.getValue("s")
        val lastCompounding = compounding.months.last().balances.getValue("c")
        assertTrue(lastCompounding > lastSimple)
    }

    @Test
    fun `a mix of simple and compound debts is handled in one plan`() {
        val debts = listOf(
            debt("simple", "80000", 18.0, accrual = Accrual.SIMPLE),
            debt("compound", "80000", 18.0, accrual = Accrual.COMPOUNDING),
        )
        val plan = DebtPlanner.simulate(debts, flatPlan("45000", "15000"), start, PayoffStrategy.HIGHEST_RATE)

        assertEquals(2, plan.cleared.size)
        assertNotNull(plan.debtFreeMonth)
    }

    @Test
    fun `interest already run up has to be cleared before the debt is gone`() {
        val income = flatPlan("26000", "6000")
        val clean = debt("a", "100000", 0.0)
        val owing = clean.copy(openArrears = BigDecimal("40000"))

        val cleanPlan = DebtPlanner.simulate(listOf(clean), income, start, PayoffStrategy.HIGHEST_RATE)
        val owingPlan = DebtPlanner.simulate(listOf(owing), income, start, PayoffStrategy.HIGHEST_RATE)

        // 40,000 more to find at 20,000 a month is two more months, not none.
        assertEquals(
            requireNotNull(cleanPlan.monthsToDebtFree) + 2,
            requireNotNull(owingPlan.monthsToDebtFree),
        )
    }

    @Test
    fun `a zero-interest debt never grows and still gets cleared`() {
        val debts = listOf(debt("free", "30000", 0.0), debt("dear", "30000", 24.0))
        val plan = DebtPlanner.simulate(debts, flatPlan("40000", "25000"), start, PayoffStrategy.HIGHEST_RATE)

        assertEquals("dear", plan.cleared.first().id)
        assertEquals(BigDecimal("0.00"), plan.interestByDebt.getValue("free"))
    }

    // ---- minimums, penalties and charges -------------------------------------------------------

    @Test
    fun `an instalment is paid on every debt, not only the target`() {
        val debts = listOf(
            debt("emi", "60000", 12.0, minimum = "5000"),
            debt("target", "20000", 20.0),
        )
        val plan = DebtPlanner.simulate(debts, flatPlan("40000", "15000"), start, PayoffStrategy.HIGHEST_RATE)
        val first = plan.months.first()

        assertEquals("target", first.targetDebtId)
        assertTrue(first.balances.getValue("emi") < BigDecimal("60000"))
    }

    @Test
    fun `with no instalment the minimum is that month's interest`() {
        val debts = listOf(debt("a", "100000", 12.0), debt("b", "100000", 12.0))
        val plan = DebtPlanner.simulate(debts, flatPlan("29000", "27000"), start, PayoffStrategy.MINIMUMS_ONLY, horizonMonths = 6)

        // 2,000 available, interest 1,000 each: both covered, neither grows.
        assertTrue(plan.months.all { it.coveredInterest })
        assertEquals(BigDecimal("0.00"), plan.months.last().cashLeftAfterRequired)
    }

    @Test
    fun `a missed instalment draws a late fee, and the fee is owed too`() {
        val debts = listOf(debt("card", "50000", 24.0, minimum = "9000", penalty = "600", flexibility = Flexibility.FIXED_DEADLINE))
        val plan = DebtPlanner.simulate(debts, flatPlan("18000", "14000"), start, PayoffStrategy.MINIMUMS_ONLY, horizonMonths = 3)

        assertEquals(3, plan.penaltyMonths)
        assertEquals(BigDecimal("1800.00"), plan.totalPenaltiesCharged)
        assertTrue(plan.months.all { it.penaltyDebtCount == 1 })
    }

    @Test
    fun `no late fee while the instalment is being met`() {
        val debts = listOf(debt("card", "50000", 24.0, minimum = "9000", penalty = "600"))
        val plan = DebtPlanner.simulate(debts, flatPlan("40000", "15000"), start, PayoffStrategy.HIGHEST_RATE)

        assertEquals(0, plan.penaltyMonths)
        assertEquals(BigDecimal("0.00"), plan.totalPenaltiesCharged)
    }

    @Test
    fun `a charge for paying early takes a cut of every extra rupee`() {
        val income = flatPlan("40000", "20000")
        val free = debt("a", "100000", 12.0)
        val charged = free.copy(prepaymentChargePercent = 4.0)

        val freePlan = DebtPlanner.simulate(listOf(free), income, start, PayoffStrategy.HIGHEST_RATE)
        val chargedPlan = DebtPlanner.simulate(listOf(charged), income, start, PayoffStrategy.HIGHEST_RATE)

        assertEquals(BigDecimal("0.00"), freePlan.totalPrepaymentCharges)
        assertTrue(chargedPlan.totalPrepaymentCharges > BigDecimal.ZERO)
        // Less of each payment reaches the balance, so it takes longer and costs more overall.
        assertTrue(
            requireNotNull(chargedPlan.monthsToDebtFree) >= requireNotNull(freePlan.monthsToDebtFree),
        )
        assertTrue(chargedPlan.totalCost > freePlan.totalCost)
    }

    @Test
    fun `an informal flexible debt carries no penalty risk`() {
        val relative = debt("uncle", "40000", 18.0, lender = LenderKind.INFORMAL, flexibility = Flexibility.FLEXIBLE)
        val bank = debt("bank", "40000", 11.0, lender = LenderKind.BANK, flexibility = Flexibility.FIXED_DEADLINE, minimum = "4000", penalty = "500")

        assertTrue(!relative.carriesPenaltyRisk)
        assertTrue(bank.carriesPenaltyRisk)

        // Even when the money runs short, the flexible one never adds a fee.
        val plan = DebtPlanner.simulate(listOf(relative), flatPlan("12000", "11500"), start, PayoffStrategy.MINIMUMS_ONLY, horizonMonths = 6)
        assertEquals(0, plan.penaltyMonths)
        assertTrue(plan.months.none { it.coveredInterest })
    }

    // ---- the orderings themselves ---------------------------------------------------------------

    @Test
    fun `each ordering picks the debt its own rule says it should`() {
        val debts = listOf(
            debt("dear", "90000", 36.0),
            debt("small", "20000", 10.0),
            debt("soon", "70000", 12.0, due = start.plusMonths(3)),
            debt("costly", "80000", 11.0, chargedSoFar = "40000", original = "80000"),
            debt("fee", "75000", 9.0, penalty = "800", flexibility = Flexibility.FIXED_DEADLINE),
        )
        val income = flatPlan("80000", "20000")

        fun firstTarget(strategy: PayoffStrategy) =
            DebtPlanner.simulate(debts, income, start, strategy, horizonMonths = 1).months.single().targetDebtId

        assertEquals("dear", firstTarget(PayoffStrategy.HIGHEST_RATE))
        assertEquals("small", firstTarget(PayoffStrategy.SMALLEST_BALANCE))
        assertEquals("soon", firstTarget(PayoffStrategy.EARLIEST_DUE))
        assertEquals("costly", firstTarget(PayoffStrategy.HIGHEST_INTEREST_RATIO))
        assertEquals("fee", firstTarget(PayoffStrategy.PENALTY_RISK))
        assertNull("the baseline never targets anything", firstTarget(PayoffStrategy.MINIMUMS_ONLY))
    }

    @Test
    fun `frees-the-most-cash goes for the biggest instalment per rupee owed`() {
        val debts = listOf(
            debt("heavy", "20000", 8.0, minimum = "9000"),
            debt("light", "20000", 8.0, minimum = "1000"),
        )
        val plan = DebtPlanner.simulate(debts, flatPlan("60000", "20000"), start, PayoffStrategy.FREES_MOST_CASH, horizonMonths = 1)

        assertEquals("heavy", plan.months.single().targetDebtId)
    }

    @Test
    fun `the weighted plan follows the weights it is given`() {
        val debts = listOf(
            debt("dear", "90000", 36.0),
            debt("fee", "90000", 9.0, penalty = "900", flexibility = Flexibility.FIXED_DEADLINE),
        )
        val income = flatPlan("80000", "20000")

        fun target(weights: PlanWeights) =
            DebtPlanner.simulate(debts, income, start, PayoffStrategy.WEIGHTED, weights, horizonMonths = 1)
                .months.single().targetDebtId

        assertEquals("dear", target(PlanWeights(rate = 1.0, penaltyRisk = 0.0, lenderFlexibility = 0.0)))
        assertEquals("fee", target(PlanWeights(rate = 0.0, penaltyRisk = 1.0, lenderFlexibility = 1.0)))
    }

    @Test
    fun `a cleared debt frees its payment for the next one`() {
        val debts = listOf(debt("first", "10000", 18.0), debt("second", "10000", 18.0))
        val plan = DebtPlanner.simulate(debts, flatPlan("25000", "20000"), start, PayoffStrategy.SMALLEST_BALANCE)
        val toFirst = plan.cleared[0].monthIndex
        val toSecond = plan.cleared[1].monthIndex - plan.cleared[0].monthIndex

        assertTrue("the second should not take longer than the first", toSecond <= toFirst)
    }

    // ---- edges -----------------------------------------------------------------------------------

    @Test
    fun `no debts means nothing to plan`() {
        val plan = DebtPlanner.simulate(emptyList(), flatPlan("50000", "20000"), start, PayoffStrategy.HIGHEST_RATE)
        assertEquals(0, plan.monthsToDebtFree)
        assertTrue(plan.months.isEmpty())
    }

    @Test
    fun `a settled debt is ignored`() {
        val debts = listOf(debt("gone", "0", 18.0), debt("live", "10000", 18.0))
        val plan = DebtPlanner.simulate(debts, flatPlan("40000", "20000"), start, PayoffStrategy.HIGHEST_RATE)
        assertEquals("live", plan.cleared.single().id)
    }

    @Test
    fun `a debt that is nothing but arrears is still planned for`() {
        val arrearsOnly = debt("a", "0", 18.0, arrears = "30000", original = "50000")
        val plan = DebtPlanner.simulate(listOf(arrearsOnly), flatPlan("25000", "10000"), start, PayoffStrategy.HIGHEST_RATE)

        assertEquals(2, plan.monthsToDebtFree)
        // Arrears do not themselves earn interest, so nothing is charged along the way.
        assertEquals(BigDecimal("0.00"), plan.totalInterestPaid)
    }

    @Test
    fun `interest is attributed to whoever the debt belongs to`() {
        val debts = listOf(
            debt("dad", "50000", 24.0, owner = DebtOwner.FATHER),
            debt("mine", "50000", 24.0, owner = DebtOwner.ME),
        )
        val plan = DebtPlanner.simulate(debts, flatPlan("60000", "20000"), start, PayoffStrategy.HIGHEST_RATE)

        assertEquals(setOf(DebtOwner.FATHER, DebtOwner.ME), plan.interestByOwner.keys)
        assertTrue(plan.interestByOwner.values.all { it > BigDecimal.ZERO })
    }
}
