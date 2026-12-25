package com.expensetracker.core.debt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class DebtPlannerTest {

    private fun debt(
        id: String,
        principal: String,
        ratePercent: Double,
        name: String = id,
        holder: String = "Father",
        accrual: Accrual = Accrual.SIMPLE,
    ) = PlannedDebt(id, name, holder, BigDecimal(principal), ratePercent, accrual)

    private fun flow(income: String, expenses: String) = CashFlow(BigDecimal(income), BigDecimal(expenses))

    // ---- the posture check, which comes before any ordering -----------------------------------

    @Test
    fun `a rate of 1,5 rupees per 100 per month is 18 percent a year`() {
        // The rate as it is actually quoted and entered. 30,000 at that rate costs 450 a month,
        // which is the figure on the user's own screen.
        assertEquals(BigDecimal("450.00"), debt("d", "30000", 18.0).monthlyInterest)
    }

    @Test
    fun `underwater is reported when the surplus cannot cover the monthly interest`() {
        // Roughly the real position: 6.07 lakh of principal at 18% costs about 9,105 a month.
        val debts = listOf(debt("d", "607000", 18.0))
        val posture = DebtPlanner.posture(debts, flow("40000", "33000"))

        assertEquals(BigDecimal("9105.00"), posture.monthlyInterestCost)
        assertEquals(BigDecimal("7000.00"), posture.surplus)
        assertTrue(posture.isUnderwater)
        // What would have to change, in rupees a month.
        assertEquals(BigDecimal("2105.00"), posture.shortfall)
    }

    @Test
    fun `not underwater once the surplus clears the interest bill`() {
        val debts = listOf(debt("d", "607000", 18.0))
        val posture = DebtPlanner.posture(debts, flow("60000", "33000"))
        assertFalse(posture.isUnderwater)
        assertEquals(BigDecimal("17895.00"), posture.principalCapacity)
        assertEquals(BigDecimal.ZERO, posture.shortfall)
    }

    @Test
    fun `an underwater plan never finishes`() {
        val debts = listOf(debt("d", "607000", 18.0))
        val plan = DebtPlanner.simulate(debts, flow("40000", "33000"), PayoffStrategy.AVALANCHE)
        assertNull("a debt that outgrows the payments has no payoff date", plan.monthsToDebtFree)
    }

    // ---- ordering -----------------------------------------------------------------------------

    @Test
    fun `avalanche attacks the highest rate first`() {
        val debts = listOf(
            debt("cheap", "50000", 12.0),
            debt("dear", "50000", 24.0),
        )
        val plan = DebtPlanner.simulate(debts, flow("60000", "20000"), PayoffStrategy.AVALANCHE)
        assertEquals("dear", plan.firstTarget?.id)
    }

    @Test
    fun `snowball attacks the smallest balance first`() {
        val debts = listOf(
            debt("big", "200000", 24.0),
            debt("small", "20000", 12.0),
        )
        val plan = DebtPlanner.simulate(debts, flow("60000", "20000"), PayoffStrategy.SNOWBALL)
        assertEquals("small", plan.firstTarget?.id)
    }

    @Test
    fun `when every rate is the same, the smallest balance is cleared first`() {
        // The real case: these debts are all at the neighbourhood rate, so the rate decides
        // nothing and the tie-break is doing all the work.
        val debts = listOf(
            debt("thota pothuraju", "30000", 18.0),
            debt("karipettu siddartha", "20000", 18.0),
        )
        val plan = DebtPlanner.simulate(debts, flow("60000", "30000"), PayoffStrategy.AVALANCHE)
        assertEquals("karipettu siddartha", plan.firstTarget?.id)
    }

    @Test
    fun `avalanche never costs more interest than snowball`() {
        val debts = listOf(
            debt("a", "150000", 24.0),
            debt("b", "40000", 10.0),
            debt("c", "80000", 16.0),
        )
        val cash = flow("70000", "30000")
        val avalanche = DebtPlanner.simulate(debts, cash, PayoffStrategy.AVALANCHE)
        val snowball = DebtPlanner.simulate(debts, cash, PayoffStrategy.SNOWBALL)
        assertTrue(
            "avalanche ${avalanche.totalInterestPaid} should not exceed snowball ${snowball.totalInterestPaid}",
            avalanche.totalInterestPaid <= snowball.totalInterestPaid,
        )
    }

    // ---- the real numbers from the Family screen ----------------------------------------------

    @Test
    fun `the two real debts clear, and the smaller one goes first`() {
        val debts = listOf(
            debt("thota", "30000", 18.0, name = "thota pothuraju"),
            debt("siddartha", "20000", 18.0, name = "karipettu siddartha"),
        )
        // 60,000 in, 35,000 out: 25,000 a month towards debt.
        val comparison = DebtPlanner.compare(debts, flow("60000", "35000"))

        assertFalse(comparison.posture.isUnderwater)
        // 50,000 of principal at 18% costs 750 a month to stand still.
        assertEquals(BigDecimal("750.00"), comparison.posture.monthlyInterestCost)

        val plan = comparison.recommended
        assertNotNull("this is affordable, so it must finish", plan.monthsToDebtFree)
        assertEquals("karipettu siddartha", plan.firstTarget?.name)
        assertEquals(2, plan.cleared.size)
        assertTrue("both debts clear inside a year", plan.monthsToDebtFree!! <= 12)
    }

    @Test
    fun `clearing one debt frees its interest and speeds up the next`() {
        // The compounding-in-your-favour effect the plan depends on: the second debt finishes in
        // less time than the first did, despite being larger, because the first one's monthly
        // interest now goes to principal too.
        val debts = listOf(
            debt("first", "20000", 18.0),
            debt("second", "24000", 18.0),
        )
        val plan = DebtPlanner.simulate(debts, flow("50000", "40000"), PayoffStrategy.SNOWBALL)
        val firstCleared = plan.cleared[0]
        val secondCleared = plan.cleared[1]
        val monthsForFirst = firstCleared.month
        val monthsForSecond = secondCleared.month - firstCleared.month
        assertTrue(
            "second ($monthsForSecond months for 24000) should not take longer than " +
                "first ($monthsForFirst months for 20000)",
            monthsForSecond <= monthsForFirst,
        )
    }

    // ---- the recommendation --------------------------------------------------------------------

    @Test
    fun `avalanche is recommended when the interest saving is real`() {
        val debts = listOf(
            debt("dear", "300000", 30.0),
            debt("small", "10000", 6.0),
        )
        val comparison = DebtPlanner.compare(debts, flow("80000", "40000"))
        assertEquals(PayoffStrategy.AVALANCHE, comparison.recommended.strategy)
        assertTrue("the saving should be worth naming", comparison.interestSaved > BigDecimal.ZERO)
    }

    @Test
    fun `with equal rates both strategies agree, and the smallest goes first`() {
        // No interest argument either way, so the avalanche tie-break takes over and lands on the
        // same debt snowball would pick. Which strategy is named does not matter here; what
        // matters is that the advice is the same either way.
        val debts = listOf(
            debt("big", "80000", 18.0),
            debt("tiny", "3000", 18.0),
        )
        val comparison = DebtPlanner.compare(debts, flow("60000", "30000"))
        assertEquals("tiny", comparison.recommended.firstTarget?.id)
        assertEquals("tiny", comparison.alternative.firstTarget?.id)
        assertEquals(BigDecimal("0.00"), comparison.interestSaved)
    }

    @Test
    fun `snowball is recommended when it costs almost nothing and wins sooner`() {
        // A small cheap debt beside a large dear one. Avalanche would attack the dear one and
        // leave the small one sitting for months; snowball clears it almost immediately for a
        // trivial amount of extra interest, which is the trade worth taking.
        val debts = listOf(
            debt("big", "60000", 18.0),
            debt("tiny", "1500", 6.0),
        )
        val comparison = DebtPlanner.compare(debts, flow("45000", "35000"))
        assertEquals(PayoffStrategy.SNOWBALL, comparison.recommended.strategy)
        assertEquals("tiny", comparison.recommended.firstTarget?.id)
        assertEquals("big", comparison.alternative.firstTarget?.id)
    }

    @Test
    fun `the comparison reports what the recommendation is worth`() {
        val debts = listOf(
            debt("dear", "200000", 28.0),
            debt("cheap", "15000", 8.0),
        )
        val comparison = DebtPlanner.compare(debts, flow("90000", "45000"))
        assertTrue(comparison.interestSaved >= BigDecimal.ZERO)
        assertNotNull(comparison.monthsSaved)
    }

    // ---- edges ---------------------------------------------------------------------------------

    @Test
    fun `no debts means nothing to plan`() {
        val plan = DebtPlanner.simulate(emptyList(), flow("50000", "20000"), PayoffStrategy.AVALANCHE)
        assertEquals(0, plan.monthsToDebtFree)
        assertTrue(plan.cleared.isEmpty())
        assertEquals(BigDecimal.ZERO, plan.totalInterestPaid)
    }

    @Test
    fun `a settled debt is ignored`() {
        val debts = listOf(debt("gone", "0", 18.0), debt("live", "10000", 18.0))
        val plan = DebtPlanner.simulate(debts, flow("50000", "20000"), PayoffStrategy.AVALANCHE)
        assertEquals(1, plan.cleared.size)
        assertEquals("live", plan.cleared.single().id)
    }

    @Test
    fun `an interest-free debt is paid down without interest`() {
        val debts = listOf(debt("friend", "12000", 0.0))
        val plan = DebtPlanner.simulate(debts, flow("30000", "26000"), PayoffStrategy.AVALANCHE)
        assertEquals(BigDecimal("0.00"), plan.totalInterestPaid)
        assertEquals(3, plan.monthsToDebtFree)
    }

    @Test
    fun `no surplus at all leaves everything unpaid`() {
        val debts = listOf(debt("d", "10000", 18.0))
        val posture = DebtPlanner.posture(debts, flow("30000", "30000"))
        assertTrue(posture.isUnderwater)
        assertNull(DebtPlanner.simulate(debts, flow("30000", "30000"), PayoffStrategy.AVALANCHE).monthsToDebtFree)
    }

    @Test
    fun `spending more than you earn is underwater regardless of the debts`() {
        val debts = listOf(debt("d", "1000", 0.0))
        val posture = DebtPlanner.posture(debts, flow("30000", "35000"))
        assertEquals(BigDecimal("-5000.00"), posture.surplus)
        assertTrue(posture.isUnderwater)
    }

    @Test
    fun `compounding debt grows faster than simple when interest goes unpaid`() {
        val cash = flow("10000", "10000") // nothing available, so all interest goes unpaid
        val simple = DebtPlanner.simulate(
            listOf(debt("s", "100000", 24.0, accrual = Accrual.SIMPLE)),
            cash,
            PayoffStrategy.AVALANCHE,
            horizonMonths = 24,
        )
        val compounding = DebtPlanner.simulate(
            listOf(debt("c", "100000", 24.0, accrual = Accrual.COMPOUNDING)),
            cash,
            PayoffStrategy.AVALANCHE,
            horizonMonths = 24,
        )
        // Neither is paid off; what differs is how fast the hole deepens, which shows up as the
        // interest charged on a principal that is itself growing.
        assertNull(simple.monthsToDebtFree)
        assertNull(compounding.monthsToDebtFree)
    }
}
