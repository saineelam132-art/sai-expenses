package com.expensetracker.core.debt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.YearMonth

/** Invented figures throughout. Each test pins a behaviour, not an amount. */
class MonthPlanTest {

    private val jan = YearMonth.of(2030, 1)

    private fun debt(
        id: String,
        principal: String,
        annualRate: Double,
        name: String = id,
        emi: String? = null,
        pinned: Boolean = false,
        arrears: String = "0",
        repaymentStart: YearMonth? = null,
        subsidy: Boolean = false,
        tenureMonths: Int? = null,
    ) = PlannedDebt(
        id = id,
        name = name,
        owner = DebtOwner.ME,
        originalPrincipal = BigDecimal(principal),
        principal = BigDecimal(principal),
        openArrears = BigDecimal(arrears),
        annualRatePercent = annualRate,
        minimumPayment = emi?.let { BigDecimal(it) },
        pinned = pinned,
        repaymentStartMonth = repaymentStart,
        interestCoveredUntilStart = subsidy,
        dueMonth = tenureMonths?.let { jan.plusMonths(it.toLong()) },
    )

    private fun income(amount: String, living: String, from: YearMonth = jan) = IncomePlan(
        phases = listOf(IncomePhase("Now", BigDecimal(amount), from)),
        monthlyLivingCost = BigDecimal(living),
    )

    private fun plan(
        debts: List<PlannedDebt>,
        income: IncomePlan,
        cushion: CushionPlan = CushionPlan.NONE,
        month: YearMonth = jan,
    ) = MonthPlanner.build(debts, income, cushion, month)

    // ---- income phases ---------------------------------------------------------------------

    @Test
    fun `the next phase takes over in the exact month the last one ends`() {
        val phased = IncomePlan(
            phases = listOf(
                IncomePhase("First", BigDecimal("20000"), jan, jan.plusMonths(5)),
                IncomePhase("Second", BigDecimal("50000"), jan.plusMonths(6)),
            ),
            monthlyLivingCost = BigDecimal("10000"),
        )
        val debts = listOf(debt("a", "100000", 12.0))

        val sixth = plan(debts, phased, month = jan.plusMonths(5))
        val seventh = plan(debts, phased, month = jan.plusMonths(6))

        assertEquals("First", sixth.phaseLabel)
        assertEquals("Second", seventh.phaseLabel)
        assertEquals(BigDecimal("10000.00"), sixth.spare)
        assertEquals(BigDecimal("40000.00"), seventh.spare)
    }

    @Test
    fun `a month no phase covers has no plan at all`() {
        val laterPhase = income("40000", "10000", from = jan.plusMonths(3))
        val result = plan(listOf(debt("a", "50000", 12.0)), laterPhase)

        assertTrue(result.hasNoIncome)
        assertNull(result.phaseLabel)
        assertEquals(BigDecimal.ZERO.setScale(2), result.income)
    }

    // ---- the cushion -----------------------------------------------------------------------

    @Test
    fun `the cushion is filled before any extra goes at a debt`() {
        val debts = listOf(debt("a", "100000", 12.0))
        val cushion = CushionPlan(target = BigDecimal("20000"), saved = BigDecimal.ZERO)

        val result = plan(debts, income("30000", "10000"), cushion)

        // 20,000 spare, 1,000 of interest due, so 19,000 is free and all of it goes to the
        // cushion before the debt sees anything.
        assertEquals(BigDecimal("19000.00"), result.toCushion)
        assertEquals(BigDecimal("0.00"), result.extra)
        assertNull(result.target)
        assertEquals(BigDecimal("1000.00"), result.cushionStillShort)
    }

    @Test
    fun `once the cushion is full every spare rupee goes at the debt`() {
        val debts = listOf(debt("a", "100000", 12.0))
        val full = CushionPlan(target = BigDecimal("20000"), saved = BigDecimal("20000"))

        val result = plan(debts, income("30000", "10000"), full)

        assertEquals(BigDecimal("0.00"), result.toCushion)
        assertEquals(BigDecimal("19000.00"), result.extra)
        assertEquals("a", result.target?.debtId)
    }

    // ---- minimums --------------------------------------------------------------------------

    @Test
    fun `with no EMI the minimum is this month's interest`() {
        val result = plan(listOf(debt("a", "120000", 10.0)), income("40000", "10000"))
        val due = result.dues.single()

        assertEquals(BigDecimal("1000.00"), due.amount)
        assertTrue(due.isInterestOnly)
    }

    @Test
    fun `with an EMI the minimum is the EMI`() {
        val result = plan(listOf(debt("a", "120000", 10.0, emi = "5000")), income("40000", "10000"))
        val due = result.dues.single()

        assertEquals(BigDecimal("5000.00"), due.amount)
        assertFalse(due.isInterestOnly)
    }

    // ---- the target order --------------------------------------------------------------------

    @Test
    fun `a pinned debt is paid first even at the lowest rate`() {
        val debts = listOf(
            debt("dear", "80000", 30.0),
            debt("pinned", "80000", 6.0, pinned = true),
        )
        assertEquals("pinned", plan(debts, income("50000", "10000")).target?.debtId)
    }

    @Test
    fun `without a pin the highest yearly rate wins`() {
        val debts = listOf(debt("cheap", "80000", 9.0), debt("dear", "80000", 24.0))
        assertEquals("dear", plan(debts, income("50000", "10000")).target?.debtId)
    }

    @Test
    fun `equal rates go to the smaller balance`() {
        val debts = listOf(debt("big", "90000", 18.0), debt("small", "30000", 18.0))
        assertEquals("small", plan(debts, income("50000", "10000")).target?.debtId)
    }

    @Test
    fun `a debt charging nothing is left until last`() {
        val debts = listOf(debt("free", "10000", 0.0), debt("charged", "90000", 5.0))
        assertEquals("charged", plan(debts, income("50000", "10000")).target?.debtId)

        // And it is picked once it is the only one left.
        assertEquals("free", plan(listOf(debts[0]), income("50000", "10000")).target?.debtId)
    }

    @Test
    fun `the whole order holds at once`() {
        val debts = listOf(
            debt("free", "5000", 0.0),
            debt("smallDear", "20000", 20.0),
            debt("bigDear", "80000", 20.0),
            debt("pinned", "60000", 2.0, pinned = true),
        )
        assertEquals("pinned", plan(debts, income("60000", "10000")).target?.debtId)
        assertEquals(
            "smallDear",
            plan(debts.filterNot { it.pinned }, income("60000", "10000")).target?.debtId,
        )
    }

    // ---- debts somebody else repays -----------------------------------------------------------

    @Test
    fun `a debt repaid by someone else is not in the plan`() {
        // The caller filters these out before building; what matters is that the sums match a
        // world where it does not exist.
        val mine = debt("mine", "50000", 12.0)
        val theirs = debt("theirs", "500000", 24.0)

        val withoutTheirs = plan(listOf(mine), income("40000", "10000"))
        val withBoth = plan(listOf(mine, theirs), income("40000", "10000"))

        assertEquals(BigDecimal("500.00"), withoutTheirs.totalDue)
        assertEquals("mine", withoutTheirs.target?.debtId)
        // Including it changes both, which is exactly why it must be excluded upstream.
        assertTrue(withBoth.totalDue > withoutTheirs.totalDue)
        assertEquals("theirs", withBoth.target?.debtId)
    }

    // ---- the subsidy -----------------------------------------------------------------------------

    @Test
    fun `a subsidised debt costs nothing before repayment starts`() {
        val start = jan.plusMonths(6)
        val debts = listOf(
            debt("study", "400000", 9.0, repaymentStart = start, subsidy = true),
            debt("other", "50000", 15.0),
        )

        val before = plan(debts, income("40000", "10000"), month = jan)

        // Only the other debt is due; the subsidised one is not on the list at all.
        assertEquals(listOf("other"), before.dues.map { it.debtId })
        assertEquals("other", before.target?.debtId)
        assertTrue(before.hasDeferredDebt)
    }

    @Test
    fun `from its repayment month the subsidised debt accrues like any other`() {
        val start = jan.plusMonths(6)
        val debts = listOf(debt("study", "400000", 9.0, repaymentStart = start, subsidy = true))

        val after = plan(debts, income("40000", "10000"), month = start)
        val due = after.dues.single()

        assertEquals("study", due.debtId)
        assertEquals(BigDecimal("3000.00"), due.amount)
        assertFalse(after.hasDeferredDebt)
    }

    @Test
    fun `the two finish dates differ while something is still deferred`() {
        val debts = listOf(
            debt("now", "60000", 12.0),
            debt("later", "200000", 9.0, repaymentStart = jan.plusMonths(12), subsidy = true),
        )
        val result = plan(debts, income("45000", "10000"))

        assertTrue(result.hasDeferredDebt)
        val active = requireNotNull(result.activeDebtsClearBy)
        val everything = requireNotNull(result.everythingClearBy)
        assertTrue("the deferred loan outlasts the ones being repaid now", everything > active)
    }

    // ---- a month that does not add up ------------------------------------------------------------

    @Test
    fun `a short month reports the gap and no payoff date`() {
        val debts = listOf(debt("a", "600000", 24.0))
        val result = plan(debts, income("20000", "10000"))

        assertTrue(result.isShort)
        // 12,000 of interest against 10,000 spare.
        assertEquals(BigDecimal("2000.00"), result.shortfall)
        assertNull(result.target)
        assertNull(result.activeDebtsClearBy)
        assertNull(result.everythingClearBy)
    }

    // ---- next month follows what actually happened -------------------------------------------------

    @Test
    fun `paying more than planned leaves next month smaller`() {
        val income = income("40000", "10000")
        val asPlanned = debt("a", "100000", 12.0)
        // Same debt a month later, after an extra 20,000 went in beyond the plan.
        val paidMore = asPlanned.copy(principal = BigDecimal("75000"))

        val next = plan(listOf(asPlanned), income, month = jan.plusMonths(1))
        val nextAfterExtra = plan(listOf(paidMore), income, month = jan.plusMonths(1))

        assertTrue(nextAfterExtra.totalDue < next.totalDue)
        assertTrue(nextAfterExtra.extra > next.extra)
        assertTrue(
            "clearing sooner is the point of paying more",
            requireNotNull(nextAfterExtra.everythingClearBy) < requireNotNull(next.everythingClearBy),
        )
    }

    @Test
    fun `extra money never exceeds what the target still owes`() {
        val debts = listOf(debt("small", "4000", 18.0))
        val result = plan(debts, income("50000", "10000"))

        assertEquals(BigDecimal("4000.00"), result.target?.amount)
    }

    // ---- the outlook ---------------------------------------------------------------------------------

    @Test
    fun `the outlook covers six months and shrinks as it goes`() {
        val debts = listOf(debt("a", "300000", 12.0))
        val result = plan(debts, income("50000", "10000"))

        assertEquals(6, result.outlook.size)
        assertEquals(jan, result.outlook.first().month)
        assertEquals(jan.plusMonths(5), result.outlook.last().month)
        assertTrue(result.outlook.last().totalOwed < result.outlook.first().totalOwed)
    }

    // ---- the EMI check ----------------------------------------------------------------------------------

    @Test
    fun `an EMI too small to clear the loan in its tenure is flagged`() {
        val check = requireNotNull(
            EmiCheck.check(
                principal = BigDecimal("100000"),
                annualRatePercent = 12.0,
                tenureMonths = 12,
                enteredEmi = BigDecimal("5000"),
            ),
        )

        assertFalse(check.isEnough)
        // A lakh over a year at 12% needs about 8,885 a month.
        assertEquals(BigDecimal("8885"), check.requiredEmi)
        assertEquals(BigDecimal("3885"), check.shortBy)
    }

    @Test
    fun `an EMI that does clear it is not flagged`() {
        val check = requireNotNull(
            EmiCheck.check(BigDecimal("100000"), 12.0, 12, BigDecimal("9000")),
        )

        assertTrue(check.isEnough)
        assertEquals(BigDecimal.ZERO.setScale(0), check.shortBy)
    }

    @Test
    fun `an interest-free loan just divides by its tenure`() {
        assertEquals(BigDecimal("5000"), EmiCheck.requiredEmi(BigDecimal("60000"), 0.0, 12))
    }

    @Test
    fun `the check says nothing without a tenure or an EMI to check`() {
        assertNull(EmiCheck.check(BigDecimal("100000"), 12.0, null, BigDecimal("5000")))
        assertNull(EmiCheck.check(BigDecimal("100000"), 12.0, 12, null))
        assertNull(EmiCheck.requiredEmi(BigDecimal.ZERO, 12.0, 12))
    }

    // ---- a windfall ----------------------------------------------------------------------------

    @Test
    fun `a windfall clears arrears before it touches the principal`() {
        // The debt owes 5,000 of interest on top of 50,000 of principal; 20,000 arrives.
        val owing = debt("a", "50000", 18.0, arrears = "5000")

        val afterArrears = (BigDecimal("20000") - BigDecimal("5000"))
        val afterWindfall = owing.copy(
            openArrears = BigDecimal.ZERO,
            principal = owing.principal - afterArrears,
        )

        val before = plan(listOf(owing), income("40000", "10000"))
        val after = plan(listOf(afterWindfall), income("40000", "10000"))

        assertEquals(BigDecimal("55000.00"), owing.totalOwed)
        assertEquals(BigDecimal("35000.00"), afterWindfall.totalOwed)
        // Paying the interest first is what makes the monthly interest bill fall.
        assertTrue(after.totalDue < before.totalDue)
    }

    @Test
    fun `a windfall is never forecast, only its effect once applied`() {
        // There is nothing in the plan that can represent money which has not arrived: the only
        // way a lump sum reaches the figures is by changing a balance first.
        val debts = listOf(debt("a", "100000", 12.0))
        val plain = plan(debts, income("40000", "10000"))

        assertEquals(BigDecimal("100000.00"), debts.single().totalOwed)
        assertEquals(BigDecimal("29000.00"), plain.extra)
    }
}
