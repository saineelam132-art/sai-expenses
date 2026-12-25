package com.expensetracker.core.debt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.YearMonth

/** Invented figures throughout. */
class InterestRatiosTest {

    private val start = YearMonth.of(2030, 1)

    private fun debt(
        id: String = "a",
        principal: String = "100000",
        original: String = principal,
        chargedSoFar: String = "0",
        rate: Double = 18.0,
        minimum: String? = null,
        due: YearMonth? = null,
        accrual: Accrual = Accrual.SIMPLE,
    ) = PlannedDebt(
        id = id,
        name = id,
        owner = DebtOwner.ME,
        originalPrincipal = BigDecimal(original),
        principal = BigDecimal(principal),
        interestChargedSoFar = BigDecimal(chargedSoFar),
        annualRatePercent = rate,
        accrual = accrual,
        minimumPayment = minimum?.let { BigDecimal(it) },
        dueMonth = due,
    )

    // ---- the accrued ratio -------------------------------------------------------------------

    @Test
    fun `accrued ratio is what the loan has cost against what was borrowed`() {
        assertEquals(0.12, debt(original = "50000", chargedSoFar = "6000").accruedRatio, 1e-9)
    }

    @Test
    fun `the bands sit where Settings puts them`() {
        val thresholds = RatioThresholds(amber = 0.10, red = 0.15)

        assertEquals(RatioBand.OK, thresholds.band(0.099))
        assertEquals(RatioBand.AMBER, thresholds.band(0.10))
        assertEquals(RatioBand.AMBER, thresholds.band(0.149))
        assertEquals(RatioBand.RED, thresholds.band(0.15))
    }

    @Test
    fun `a debt past fifteen percent comes back red`() {
        val ratios = InterestRatios.forDebts(
            listOf(debt(original = "100000", chargedSoFar = "17000", principal = "100000")),
            start,
        )

        assertEquals(RatioBand.RED, ratios.single().accruedBand)
        assertEquals(RatioBand.RED, ratios.single().worstBand)
    }

    @Test
    fun `custom thresholds move the flags`() {
        val lenient = RatioThresholds(amber = 0.25, red = 0.40)
        val ratios = InterestRatios.forDebts(
            listOf(debt(original = "100000", chargedSoFar = "17000")),
            start,
            lenient,
        )

        assertEquals(RatioBand.OK, ratios.single().accruedBand)
    }

    // ---- the projected ratio -------------------------------------------------------------------

    @Test
    fun `an interest-only loan never shrinks, which is the whole point of the flag`() {
        // 18% a year on a lakh, paying only the interest: five years costs 90% of the principal
        // again and the principal is still a lakh at the end of it.
        val projected = InterestRatios.projectedRatio(debt(rate = 18.0), start)

        assertEquals(0.90, projected, 0.005)
        assertEquals(RatioBand.RED, RatioThresholds().band(projected))
    }

    @Test
    fun `an instalment that clears the debt keeps the projected ratio small`() {
        val projected = InterestRatios.projectedRatio(
            debt(principal = "100000", rate = 12.0, minimum = "10000", due = start.plusMonths(11)),
            start,
        )

        assertTrue("a year at 12% should be nowhere near the red line", projected < 0.10)
    }

    @Test
    fun `a debt with a deadline is projected to that deadline, not to the default window`() {
        val shortDated = debt(rate = 18.0, due = start.plusMonths(6))

        assertEquals(6, InterestRatios.projectionMonths(shortDated, start))
        assertEquals(
            InterestRatios.OPEN_ENDED_PROJECTION_MONTHS,
            InterestRatios.projectionMonths(debt(rate = 18.0), start),
        )
        // Six months of interest-only, not five years of it.
        assertEquals(0.09, InterestRatios.projectedRatio(shortDated, start), 0.005)
    }

    @Test
    fun `a zero-interest debt is flagged on neither ratio`() {
        val ratios = InterestRatios.forDebts(listOf(debt(rate = 0.0)), start)

        assertEquals(0.0, ratios.single().accruedRatio, 1e-9)
        assertEquals(0.0, ratios.single().projectedRatio, 1e-9)
        assertEquals(RatioBand.OK, ratios.single().worstBand)
    }

    @Test
    fun `a settled debt has nothing left to project`() {
        assertEquals(0.0, InterestRatios.projectedRatio(debt(principal = "0"), start), 1e-9)
    }

    @Test
    fun `the comparison surfaces the flagged debts`() {
        val income = IncomePlan(
            phases = listOf(IncomePhase("Steady", BigDecimal("40000"), start)),
            monthlyLivingCost = BigDecimal("15000"),
        )
        val comparison = DebtPlanComparer.compare(
            listOf(
                debt(id = "bad", original = "100000", chargedSoFar = "20000", rate = 24.0),
                debt(id = "fine", principal = "20000", original = "20000", rate = 0.0),
            ),
            income,
            start,
        )

        assertEquals(listOf("bad"), comparison.flaggedDebts.map { it.debtId })
    }
}
