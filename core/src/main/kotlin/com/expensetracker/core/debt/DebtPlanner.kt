package com.expensetracker.core.debt

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth

/** One month of a simulated plan — a row of the table the user reads. */
data class PlanMonth(
    /** 1-based, counting from the plan's first month. */
    val index: Int,
    val month: YearMonth,
    val phaseLabel: String,
    val income: BigDecimal,
    val surplus: BigDecimal,
    val interestCharged: BigDecimal,
    /** Interest actually handed over this month, which is less than [interestCharged] in a month
     * the surplus could not cover. */
    val interestPaid: BigDecimal,
    /** Instalments and interest that had to be paid this month regardless of the target. */
    val requiredPayments: BigDecimal,
    /**
     * Surplus left once everything required was paid. Negative means the month did not cover its
     * obligations. This is the cash-stress measure: a plan can be cheap and still leave no room
     * to breathe in a bad month.
     */
    val cashLeftAfterRequired: BigDecimal,
    /** The debt everything above the minimums went to, if any. */
    val targetDebtId: String?,
    val targetDebtName: String?,
    /** What actually came off the target, after any charge for paying early. */
    val extraToTarget: BigDecimal,
    /** Put aside towards the emergency fund this month, before any debt saw a rupee. */
    val toCushion: BigDecimal,
    /** Taken by the lender for the privilege of paying early. Money spent, not debt cleared. */
    val prepaymentCharged: BigDecimal,
    /** Late fees that landed this month, and on how many debts. */
    val penaltyCharged: BigDecimal,
    val penaltyDebtCount: Int,
    /** Remaining balance of every debt still owed at the end of this month. */
    val balances: Map<String, BigDecimal>,
    /** False when the surplus could not cover the month's interest, so the debt grew. */
    val coveredInterest: Boolean,
)

/** When one debt finished. */
data class DebtCleared(
    val id: String,
    val name: String,
    val owner: DebtOwner,
    val monthIndex: Int,
    val month: YearMonth,
    val interestPaid: BigDecimal,
)

/**
 * How one phase of the income plan fares against the interest bill, read off the simulation
 * rather than estimated.
 */
data class PhaseFeasibility(
    val label: String,
    val startMonth: YearMonth,
    val endMonth: YearMonth?,
    val surplus: BigDecimal,
    /** The largest monthly interest bill seen during this phase. */
    val worstMonthlyInterest: BigDecimal,
    val coversInterest: Boolean,
) {
    /** What would have to be found each month during this phase to stop the debt growing. */
    val shortfall: BigDecimal
        get() = if (coversInterest) {
            BigDecimal.ZERO
        } else {
            (worstMonthlyInterest - surplus).setScale(2, RoundingMode.HALF_UP)
        }
}

data class PayoffPlan(
    val strategy: PayoffStrategy,
    val months: List<PlanMonth>,
    val cleared: List<DebtCleared>,
    /** The month the last debt goes, or null if it does not inside the horizon. */
    val debtFreeMonth: YearMonth?,
    val monthsToDebtFree: Int?,
    val totalInterestPaid: BigDecimal,
    val totalPrepaymentCharges: BigDecimal,
    val totalPenaltiesCharged: BigDecimal,
    val interestByOwner: Map<DebtOwner, BigDecimal>,
    val interestByDebt: Map<String, BigDecimal>,
    /** How many months any debt incurred a late fee. */
    val penaltyMonths: Int,
    /** The tightest month: the least left over after everything required was paid. */
    val worstMonthCashLeft: BigDecimal,
) {
    val firstTarget: DebtCleared? get() = cleared.minByOrNull { it.monthIndex }

    /** Everything this plan costs: interest plus what the lenders took in charges and fees. */
    val totalCost: BigDecimal
        get() = (totalInterestPaid + totalPrepaymentCharges + totalPenaltiesCharged)
            .setScale(2, RoundingMode.HALF_UP)

    val clearsEverything: Boolean get() = debtFreeMonth != null

    /**
     * What this plan had cost by the end of month [months].
     *
     * Needed to compare against the do-nothing baseline fairly. The baseline never finishes, so
     * its lifetime total is whatever the horizon happens to be — comparing a three-year plan
     * against fifty years of paying interest produces a saving figure that is true only in the
     * most useless sense.
     */
    fun costThrough(months: Int): BigDecimal =
        this.months.take(months)
            .fold(BigDecimal.ZERO) { sum, m -> sum + m.interestPaid + m.prepaymentCharged + m.penaltyCharged }
            .setScale(2, RoundingMode.HALF_UP)
}

/**
 * Runs one ordering of the debts, month by month, against an income that changes over time.
 *
 * ### Each month
 *  1. Every debt accrues one month of interest at **its own** rate.
 *  2. Every debt is paid its minimum: an explicit instalment where one exists, otherwise that
 *     month's interest. Skipping this on the debts not being targeted would quietly let them
 *     grow while the plan showed a payoff date that could never happen.
 *  3. A debt whose minimum was not met in full is charged its late fee, where it has one.
 *  4. Whatever is left of the surplus goes to one debt — the target, chosen by the
 *     [PayoffStrategy]. Where that lender charges for paying early, part of the money is taken
 *     as a charge and never touches the balance.
 *  5. A cleared debt stops costing its minimum, which rolls into the next target. That is why
 *     later debts fall far faster than the first.
 *
 * The surplus comes from [IncomePlan] and is read **per month**, so a plan spanning a change of
 * income — a stipend ending, a salary landing — changes pace at exactly the month it happens
 * instead of averaging across it. A [WhatIf] layers a scenario on top without altering the plan.
 *
 * Where the surplus cannot cover step 2, the shortfall goes unpaid: it capitalises for a
 * [Accrual.COMPOUNDING] debt and sits as arrears for a [Accrual.SIMPLE] one. Those months are
 * flagged, and the phases containing them are reported by [PhaseFeasibility] rather than being
 * folded into a payoff date — because in such a phase the total owed is rising, and no ordering
 * changes that.
 */
/**
 * An emergency fund that is filled before any spare money goes at the debts.
 *
 * Carried into the simulation rather than netted off the surplus beforehand, because it stops
 * once it is full: a forecast that subtracted it for the whole run would push every payoff date
 * out by months that never happen.
 */
data class CushionPlan(
    val target: BigDecimal,
    val saved: BigDecimal,
) {
    val shortfall: BigDecimal get() = (target - saved).max(BigDecimal.ZERO)
    val isFull: Boolean get() = shortfall <= BigDecimal.ZERO

    companion object {
        val NONE = CushionPlan(BigDecimal.ZERO, BigDecimal.ZERO)
    }
}

object DebtPlanner {

    /** How far ahead to simulate before giving up: long enough that any real plan finishes,
     * short enough that an impossible one terminates. */
    const val HORIZON_MONTHS = 600

    /** Label used for a month no income phase covers. */
    const val NO_PHASE = "No income entered"

    fun simulate(
        debts: List<PlannedDebt>,
        income: IncomePlan,
        startMonth: YearMonth,
        strategy: PayoffStrategy,
        weights: PlanWeights = PlanWeights.DEFAULT,
        whatIf: WhatIf = WhatIf.NONE,
        cushion: CushionPlan = CushionPlan.NONE,
        horizonMonths: Int = HORIZON_MONTHS,
    ): PayoffPlan {
        val live = debts.filter { it.totalOwed > BigDecimal.ZERO }.map { Running(it) }
        if (live.isEmpty()) {
            return PayoffPlan(
                strategy = strategy,
                months = emptyList(),
                cleared = emptyList(),
                debtFreeMonth = startMonth,
                monthsToDebtFree = 0,
                totalInterestPaid = BigDecimal.ZERO,
                totalPrepaymentCharges = BigDecimal.ZERO,
                totalPenaltiesCharged = BigDecimal.ZERO,
                interestByOwner = emptyMap(),
                interestByDebt = emptyMap(),
                penaltyMonths = 0,
                worstMonthCashLeft = BigDecimal.ZERO,
            )
        }

        val rows = mutableListOf<PlanMonth>()
        val cleared = mutableListOf<DebtCleared>()
        var totalInterest = BigDecimal.ZERO
        var totalCharges = BigDecimal.ZERO
        var totalPenalties = BigDecimal.ZERO
        var penaltyMonths = 0
        var worstCashLeft: BigDecimal? = null
        var cushionLeft = cushion.shortfall

        for (index in 1..horizonMonths) {
            val month = startMonth.plusMonths((index - 1).toLong())
            val outstanding = live.filter { !it.isCleared }
            if (outstanding.isEmpty()) break

            // 1. Accrue, each at its own rate.
            var interestThisMonth = BigDecimal.ZERO
            outstanding.forEach { d ->
                // A subsidised loan costs nothing until repayment begins. Accruing it and
                // forgiving it later would show arrears nobody ever has to pay.
                val interest = if (d.source.interestIsCoveredIn(month)) {
                    BigDecimal.ZERO
                } else {
                    (d.principal * d.source.monthlyRate).setScale(2, RoundingMode.HALF_UP)
                }
                d.accruedThisMonth = interest
                interestThisMonth += interest
            }

            val surplus = whatIf.surplusFor(income, month, startMonth)
            var available = surplus.max(BigDecimal.ZERO)

            // 2. Minimums on everything, and 3. the late fee where one was missed.
            var interestCovered = true
            var interestPaidThisMonth = BigDecimal.ZERO
            var requiredThisMonth = BigDecimal.ZERO
            var penaltyThisMonth = BigDecimal.ZERO
            var penaltyDebts = 0
            outstanding.forEach { d ->
                // Nothing is due on a debt whose repayment has not started.
                val due = if (d.source.isDormantIn(month)) {
                    BigDecimal.ZERO
                } else {
                    (d.source.minimumPayment ?: d.accruedThisMonth)
                        .min(d.principal + d.arrears + d.accruedThisMonth)
                }
                requiredThisMonth += due
                val paid = due.min(available)
                available -= paid

                // A payment covers this month's interest before it touches anything older.
                val toInterest = d.accruedThisMonth.min(paid)
                d.interestPaid += toInterest
                interestPaidThisMonth += toInterest
                totalInterest += toInterest
                var rest = paid - toInterest

                val toArrears = d.arrears.min(rest)
                d.arrears -= toArrears
                rest -= toArrears
                d.principal -= rest

                val unpaidInterest = d.accruedThisMonth - toInterest
                if (unpaidInterest > BigDecimal.ZERO) {
                    interestCovered = false
                    when (d.source.accrual) {
                        Accrual.COMPOUNDING -> d.principal += unpaidInterest
                        Accrual.SIMPLE -> d.arrears += unpaidInterest
                    }
                }

                if (paid < due && d.source.latePenaltyAmount > BigDecimal.ZERO) {
                    // The fee is owed whether or not there was money for it, so it joins the
                    // arrears rather than being quietly skipped.
                    d.arrears += d.source.latePenaltyAmount
                    penaltyThisMonth += d.source.latePenaltyAmount
                    totalPenalties += d.source.latePenaltyAmount
                    penaltyDebts++
                }
            }
            if (penaltyDebts > 0) penaltyMonths++

            val cashLeft = (surplus - requiredThisMonth).setScale(2, RoundingMode.HALF_UP)
            worstCashLeft = worstCashLeft?.min(cashLeft) ?: cashLeft

            // 4. The cushion comes first, and only while it is still short.
            var toCushionThisMonth = BigDecimal.ZERO
            if (cushionLeft > BigDecimal.ZERO && available > BigDecimal.ZERO) {
                toCushionThisMonth = cushionLeft.min(available).setScale(2, RoundingMode.HALF_UP)
                cushionLeft -= toCushionThisMonth
                available -= toCushionThisMonth
            }

            // 5. Everything left attacks one debt — unless this is the do-nothing baseline.
            var extraToTarget = BigDecimal.ZERO
            var chargeThisMonth = BigDecimal.ZERO
            var targetId: String? = null
            var targetName: String? = null
            if (!strategy.isBaseline && available > BigDecimal.ZERO) {
                val candidates = outstanding.filterNot { it.isSettledNow || it.source.isDormantIn(month) }
                val target = pickTarget(candidates, strategy, weights, month)
                if (target != null) {
                    targetId = target.source.id
                    targetName = target.source.name

                    // The lender's cut comes off what is sent, so paying X of debt costs
                    // X * (1 + p). Work backwards from the money in hand.
                    val chargeRate = BigDecimal.valueOf(target.source.prepaymentChargePercent / 100.0)
                    val divisor = BigDecimal.ONE + chargeRate
                    val owed = target.principal.max(BigDecimal.ZERO) + target.arrears
                    val payable = (available.divide(divisor, 2, RoundingMode.DOWN)).min(owed)

                    val toArrears = target.arrears.min(payable)
                    target.arrears -= toArrears
                    val toPrincipal = (payable - toArrears).min(target.principal.max(BigDecimal.ZERO))
                    target.principal -= toPrincipal

                    extraToTarget = (toArrears + toPrincipal).setScale(2, RoundingMode.HALF_UP)
                    chargeThisMonth = (extraToTarget * chargeRate).setScale(2, RoundingMode.HALF_UP)
                    totalCharges += chargeThisMonth
                    available -= (extraToTarget + chargeThisMonth)
                }
            }

            // 5. Anything that just finished stops costing its minimum from next month.
            outstanding.forEach { d ->
                if (!d.isCleared && d.isSettledNow) {
                    d.isCleared = true
                    cleared += DebtCleared(
                        id = d.source.id,
                        name = d.source.name,
                        owner = d.source.owner,
                        monthIndex = index,
                        month = month,
                        interestPaid = d.interestPaid.setScale(2, RoundingMode.HALF_UP),
                    )
                }
            }

            rows += PlanMonth(
                index = index,
                month = month,
                phaseLabel = income.phaseFor(month)?.label ?: NO_PHASE,
                income = income.incomeFor(month),
                surplus = surplus,
                interestCharged = interestThisMonth.setScale(2, RoundingMode.HALF_UP),
                interestPaid = interestPaidThisMonth.setScale(2, RoundingMode.HALF_UP),
                requiredPayments = requiredThisMonth.setScale(2, RoundingMode.HALF_UP),
                cashLeftAfterRequired = cashLeft,
                targetDebtId = targetId,
                targetDebtName = targetName,
                extraToTarget = extraToTarget,
                toCushion = toCushionThisMonth,
                prepaymentCharged = chargeThisMonth,
                penaltyCharged = penaltyThisMonth.setScale(2, RoundingMode.HALF_UP),
                penaltyDebtCount = penaltyDebts,
                balances = live.filterNot { it.isCleared }
                    .associate { it.source.id to (it.principal + it.arrears).setScale(2, RoundingMode.HALF_UP) },
                coveredInterest = interestCovered,
            )
        }

        val allGone = live.all { it.isCleared }
        val lastIndex = cleared.maxOfOrNull { it.monthIndex }
        return PayoffPlan(
            strategy = strategy,
            months = rows,
            cleared = cleared.sortedBy { it.monthIndex },
            debtFreeMonth = if (allGone) cleared.maxByOrNull { it.monthIndex }?.month else null,
            monthsToDebtFree = if (allGone) lastIndex else null,
            totalInterestPaid = totalInterest.setScale(2, RoundingMode.HALF_UP),
            totalPrepaymentCharges = totalCharges.setScale(2, RoundingMode.HALF_UP),
            totalPenaltiesCharged = totalPenalties.setScale(2, RoundingMode.HALF_UP),
            interestByOwner = live
                .groupBy { it.source.owner }
                .mapValues { (_, group) ->
                    group.fold(BigDecimal.ZERO) { sum, d -> sum + d.interestPaid }
                        .setScale(2, RoundingMode.HALF_UP)
                },
            interestByDebt = live.associate {
                it.source.id to it.interestPaid.setScale(2, RoundingMode.HALF_UP)
            },
            penaltyMonths = penaltyMonths,
            worstMonthCashLeft = (worstCashLeft ?: BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP),
        )
    }

    /** Whether each income phase can keep up, read off the simulation rather than estimated. */
    fun phaseFeasibility(plan: PayoffPlan, income: IncomePlan): List<PhaseFeasibility> =
        income.phases.map { phase ->
            val monthsInPhase = plan.months.filter { phase.covers(it.month) }
            PhaseFeasibility(
                label = phase.label,
                startMonth = phase.startMonth,
                endMonth = phase.endMonth,
                surplus = monthsInPhase.firstOrNull()?.surplus ?: income.surplusFor(phase.startMonth),
                worstMonthlyInterest = monthsInPhase.maxOfOrNull { it.interestCharged } ?: BigDecimal.ZERO,
                // A phase the plan never reaches (every debt already gone) is trivially fine.
                coversInterest = monthsInPhase.all { it.coveredInterest },
            )
        }

    /**
     * The debt this month's spare money goes to.
     *
     * Each rule breaks its ties on the next most sensible rule rather than on list order, so the
     * answer does not depend on the order debts happen to have been entered in.
     */
    private fun pickTarget(
        outstanding: List<Running>,
        strategy: PayoffStrategy,
        weights: PlanWeights,
        month: YearMonth,
    ): Running? = when (strategy) {
        PayoffStrategy.MINIMUMS_ONLY -> null

        PayoffStrategy.HIGHEST_RATE -> outstanding.minWithOrNull(
            compareByDescending<Running> { it.source.annualRatePercent }.thenBy { it.balance },
        )

        PayoffStrategy.SMALLEST_BALANCE -> outstanding.minWithOrNull(
            compareBy<Running> { it.balance }.thenByDescending { it.source.annualRatePercent },
        )

        // A debt with no due date sorts last: having no deadline is itself a reason to wait.
        PayoffStrategy.EARLIEST_DUE -> outstanding.minWithOrNull(
            compareBy<Running> { it.source.dueMonth ?: YearMonth.of(9999, 12) }
                .thenByDescending { it.source.annualRatePercent },
        )

        PayoffStrategy.HIGHEST_INTEREST_RATIO -> outstanding.minWithOrNull(
            compareByDescending<Running> { it.source.accruedRatio }
                .thenByDescending { it.source.annualRatePercent },
        )

        // Monthly payment released per rupee still owed. Clearing a small debt with a large
        // instalment frees the most breathing room the soonest.
        PayoffStrategy.FREES_MOST_CASH -> outstanding.minWithOrNull(
            compareByDescending<Running> { it.cashFreedPerRupee() }
                .thenBy { it.balance },
        )

        PayoffStrategy.PENALTY_RISK -> outstanding.minWithOrNull(
            compareByDescending<Running> { it.source.carriesPenaltyRisk }
                .thenByDescending { it.source.latePenaltyAmount }
                .thenBy { it.source.dueMonth ?: YearMonth.of(9999, 12) },
        )

        // Pinned first; then the dearest money; ties to the smaller balance, because clearing it
        // outright frees its payment sooner. A debt charging nothing is left until last — there
        // is no hurry about money that is not growing.
        PayoffStrategy.SIMPLE_PLAN -> outstanding.minWithOrNull(
            compareByDescending<Running> { it.source.pinned }
                .thenBy { it.source.annualRatePercent <= 0.0 }
                .thenByDescending { it.source.annualRatePercent }
                .thenBy { it.balance },
        )

        PayoffStrategy.WEIGHTED -> {
            val peers = outstanding.map { it.source to it.balance }
            outstanding.maxByOrNull { WeightedScore.score(it.source, it.balance, peers, weights, month) }
        }
    }

    private class Running(val source: PlannedDebt) {
        var principal: BigDecimal = source.principal
        var arrears: BigDecimal = source.openArrears
        var interestPaid: BigDecimal = BigDecimal.ZERO
        var accruedThisMonth: BigDecimal = BigDecimal.ZERO
        var isCleared: Boolean = false

        val balance: BigDecimal get() = principal.max(BigDecimal.ZERO) + arrears

        val isSettledNow: Boolean
            get() = principal <= BigDecimal.ZERO && arrears <= BigDecimal.ZERO

        /** Monthly payment released by clearing this, per rupee it takes to clear it. */
        fun cashFreedPerRupee(): Double {
            val owed = balance.toDouble()
            if (owed <= 0.0) return Double.MAX_VALUE
            val monthly = (source.minimumPayment ?: accruedThisMonth).toDouble()
            return monthly / owed
        }
    }
}
