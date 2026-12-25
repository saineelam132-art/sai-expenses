package com.expensetracker.app.ui.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.expensetracker.app.ui.charts.BarRow
import com.expensetracker.app.ui.charts.ChartCard
import com.expensetracker.app.ui.charts.DebtChartColors
import com.expensetracker.app.ui.charts.FactorGrid
import com.expensetracker.app.ui.charts.GridRow
import com.expensetracker.app.ui.charts.LabeledBarChart
import com.expensetracker.app.ui.charts.LineSeries
import com.expensetracker.app.ui.charts.MultiLineChart
import com.expensetracker.app.ui.charts.PayoffTimeline
import com.expensetracker.app.ui.charts.RatioBarChart
import com.expensetracker.app.ui.charts.RatioRow
import com.expensetracker.app.ui.charts.TimelineLane
import com.expensetracker.app.ui.charts.VerticalMarker
import com.expensetracker.app.ui.theme.Terracotta
import com.expensetracker.core.debt.DebtPlanComparison
import com.expensetracker.core.debt.PayoffPlan
import com.expensetracker.core.debt.PlanOutcome
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * Every chart for the comparison, on one scrolling screen.
 *
 * Full-screen rather than a dialog box: eight charts in a small box would mean eight unreadable
 * charts. Each carries its own sentence on how to read it, because a chart nobody can interpret
 * is decoration.
 */
@Composable
fun DebtChartsDialog(
    comparison: DebtPlanComparison,
    inr: NumberFormat,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    Text(
                        "Charts",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    if (comparison.whatIf.isActive) {
                        Text(
                            "Drawn from the what-if you set, not your actual plan.",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                item { BalanceOverTimeChart(comparison) }
                item { TotalCostChart(comparison, inr) }
                item { DebtFreeChart(comparison) }
                item { RatiosChart(comparison) }
                item { SurplusVsInterestChart(comparison, inr) }
                item { TimelineChart(comparison) }
                item { InterestByOwnerChart(comparison, inr) }
                item { FactorGridChart(comparison) }

                item {
                    TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Close") }
                }
            }
        }
    }
}

// (a) --------------------------------------------------------------------------------------------

@Composable
private fun BalanceOverTimeChart(comparison: DebtPlanComparison) {
    // Four lines at most, and never a generated colour: the three picks plus the do-nothing
    // baseline, deduplicated when two picks are the same plan.
    val chosen = linkedSetOf(
        comparison.cheapest.outcome,
        comparison.safest.outcome,
        comparison.balanced.outcome,
        comparison.baseline,
    ).toList()

    ChartCard(
        title = "What is still owed, month by month",
        subtitle = "Each line is one plan. The flat line is paying only the minimums — it never " +
            "reaches the bottom.",
    ) {
        MultiLineChart(
            series = chosen.mapIndexed { index, outcome ->
                LineSeries(
                    label = outcome.strategy.label,
                    color = DebtChartColors.forIndex(index),
                    points = outcome.plan.months.map { month ->
                        month.balances.values.fold(BigDecimal.ZERO) { sum, b -> sum + b }.toFloat()
                    },
                )
            },
            yMaxLabel = "Owed",
            xStartLabel = chosen.firstOrNull()?.plan?.months?.firstOrNull()?.month?.let(::chartMonth).orEmpty(),
            xEndLabel = chosen.maxByOrNull { it.plan.months.size }?.plan?.months?.lastOrNull()
                ?.month?.let(::chartMonth).orEmpty(),
        )
    }
}

// (b) --------------------------------------------------------------------------------------------

@Composable
private fun TotalCostChart(comparison: DebtPlanComparison, inr: NumberFormat) {
    ChartCard(
        title = "What each plan costs in total",
        subtitle = "Interest, plus anything the lenders take in early-payment charges and late fees.",
    ) {
        LabeledBarChart(
            rows = comparison.plans.map { outcome ->
                BarRow(
                    label = outcome.strategy.label,
                    value = outcome.totalCost.toDouble(),
                    valueLabel = inr.format(outcome.totalCost),
                    color = Terracotta,
                    tag = tagFor(outcome, comparison),
                )
            },
        )
    }
}

// (c) --------------------------------------------------------------------------------------------

@Composable
private fun DebtFreeChart(comparison: DebtPlanComparison) {
    val longest = comparison.plans.mapNotNull { it.monthsToDebtFree }.maxOrNull() ?: 1
    ChartCard(
        title = "How long each plan takes",
        subtitle = "Months until the last debt is gone. A plan that does not clear at this " +
            "surplus is drawn full-length and labelled.",
    ) {
        LabeledBarChart(
            rows = comparison.plans.map { outcome ->
                val months = outcome.monthsToDebtFree
                BarRow(
                    label = outcome.strategy.label,
                    value = (months ?: longest).toDouble(),
                    valueLabel = months?.let { monthsLabel(it) } ?: "never",
                    color = if (months == null) MaterialTheme.colorScheme.error else DebtChartColors.Aqua,
                    tag = tagFor(outcome, comparison),
                )
            },
        )
    }
}

// (d) --------------------------------------------------------------------------------------------

@Composable
private fun RatiosChart(comparison: DebtPlanComparison) {
    ChartCard(
        title = "What each debt costs in interest",
        subtitle = "Against what was borrowed. The two lines are your amber and red thresholds " +
            "from Settings.",
    ) {
        RatioBarChart(
            rows = comparison.ratios.map { ratio ->
                RatioRow(
                    label = "${ratio.debtName} (${ratio.owner.label})",
                    accrued = ratio.accruedRatio,
                    projected = ratio.projectedRatio,
                    color = Terracotta,
                )
            },
            amber = comparison.amberThreshold,
            red = comparison.redThreshold,
        )
    }
}

// (e) --------------------------------------------------------------------------------------------

@Composable
private fun SurplusVsInterestChart(comparison: DebtPlanComparison, inr: NumberFormat) {
    val plan = comparison.cheapest.outcome.plan
    // Where the income phase changes. This is the whole reason the plan is not an average.
    val phaseChanges = plan.months
        .zipWithNext()
        .filter { (before, after) -> before.phaseLabel != after.phaseLabel }
        .map { (_, after) -> VerticalMarker(after.index - 1, "${after.phaseLabel} starts") }

    ChartCard(
        title = "What you have, against what the interest costs",
        subtitle = "Where the surplus line sits below the interest line, what is owed grows. The " +
            "dashed rule is the month your income changes.",
    ) {
        MultiLineChart(
            series = listOf(
                LineSeries("Spare each month", DebtChartColors.Blue, plan.months.map { it.surplus.toFloat() }),
                LineSeries("Interest charged", DebtChartColors.Orange, plan.months.map { it.interestCharged.toFloat() }),
            ),
            yMaxLabel = inr.format(
                plan.months.maxOfOrNull { maxOf(it.surplus, it.interestCharged) } ?: BigDecimal.ZERO,
            ),
            xStartLabel = plan.months.firstOrNull()?.month?.let(::chartMonth).orEmpty(),
            xEndLabel = plan.months.lastOrNull()?.month?.let(::chartMonth).orEmpty(),
            markers = phaseChanges,
        )
    }
}

// (f) --------------------------------------------------------------------------------------------

@Composable
private fun TimelineChart(comparison: DebtPlanComparison) {
    val plan: PayoffPlan = comparison.cheapest.outcome.plan
    val span = plan.months.size.coerceAtLeast(1)
    val clearedById = plan.cleared.associateBy { it.id }

    ChartCard(
        title = "When each debt goes",
        subtitle = "Under the ${plan.strategy.label.lowercase()} plan. The bar runs from today to " +
            "the month that debt is cleared.",
    ) {
        PayoffTimeline(
            lanes = comparison.debtNames.entries.mapIndexed { index, (id, name) ->
                val cleared = clearedById[id]
                TimelineLane(
                    label = name,
                    clearedAtFraction = cleared?.let { it.monthIndex.toFloat() / span } ?: 1f,
                    clearedLabel = cleared?.let { chartMonth(it.month) } ?: "not cleared",
                    color = DebtChartColors.forIndex(index),
                )
            },
        )
    }
}

// (g) --------------------------------------------------------------------------------------------

@Composable
private fun InterestByOwnerChart(comparison: DebtPlanComparison, inr: NumberFormat) {
    val byOwner = comparison.cheapest.outcome.plan.interestByOwner
    ChartCard(
        title = "Whose debts the interest is paid on",
        subtitle = "Under the ${comparison.cheapest.outcome.strategy.label.lowercase()} plan, over " +
            "its whole run.",
    ) {
        LabeledBarChart(
            rows = byOwner.entries
                .sortedByDescending { it.value }
                .mapIndexed { index, (owner, amount) ->
                    BarRow(
                        label = owner.label,
                        value = amount.toDouble(),
                        valueLabel = inr.format(amount),
                        color = DebtChartColors.forIndex(index),
                    )
                },
        )
    }
}

// (h) --------------------------------------------------------------------------------------------

@Composable
private fun FactorGridChart(comparison: DebtPlanComparison) {
    val grid = comparison.factorGrid()
    ChartCard(
        title = "Every plan against every factor",
        subtitle = "Darker is better. No plan wins on all four — that is why there are three picks " +
            "rather than one.",
    ) {
        FactorGrid(
            columns = listOf("Cost", "Speed", "Cash", "No fees"),
            rows = grid.map { row ->
                GridRow(
                    label = row.strategy.label,
                    scores = listOf(row.interest, row.time, row.cashComfort, row.penaltySafety),
                )
            },
        )
    }
}

// ---- shared ---------------------------------------------------------------------------------

private val CHART_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM yy")

private fun chartMonth(month: YearMonth): String = month.format(CHART_MONTH)

private fun monthsLabel(months: Int): String = when {
    months < 12 -> "$months mo"
    months % 12 == 0 -> "${months / 12}y"
    else -> "${months / 12}y ${months % 12}m"
}

private fun tagFor(outcome: PlanOutcome, comparison: DebtPlanComparison): String? = when (outcome.strategy) {
    comparison.cheapest.outcome.strategy -> "cheapest"
    comparison.safest.outcome.strategy -> "safest"
    comparison.balanced.outcome.strategy -> "balanced"
    else -> null
}
