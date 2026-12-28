package com.expensetracker.app.ui.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.expensetracker.app.ui.theme.Caution
import com.expensetracker.app.ui.theme.Credit
import com.expensetracker.core.debt.MonthPlan
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val MONTH_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy")
private val SHORT_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM yyyy")

internal fun monthName(month: YearMonth): String = month.format(MONTH_LABEL)
internal fun shortMonth(month: YearMonth): String = month.format(SHORT_MONTH)

/**
 * What to pay this month, in sentences.
 *
 * No charts and no strategies. The earlier version compared eight payoff orderings on four
 * factors, which is the right answer to a question nobody asks on the first of the month. The
 * question then is "what do I pay now", and it has one answer. Everything else moved behind
 * Advanced.
 *
 * Rebuilt from the database every time this screen opens, never stored. Pay differently from
 * what it says and next month's card simply reflects the balances that resulted.
 */
@Composable
fun ThisMonthCard(
    plan: MonthPlan,
    inr: NumberFormat,
    onMarkPaid: () -> Unit,
    onAddExtra: () -> Unit,
    onOpenIncomePlan: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (plan.isShort) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    monthName(plan.month),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                plan.phaseLabel?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Text(
                "${inr.format(plan.income)} in, ${inr.format(plan.livingCost)} to live on, " +
                    "so ${inr.format(plan.spare)} spare.",
                style = MaterialTheme.typography.bodyMedium,
            )

            HorizontalDivider()

            var step = 0
            if (plan.toCushion > BigDecimal.ZERO) {
                step++
                Text(
                    "$step. Put ${inr.format(plan.toCushion)} into your cushion" +
                        if (plan.cushionStillShort > BigDecimal.ZERO) {
                            " — ${inr.format(plan.cushionStillShort)} to go."
                        } else {
                            " — that fills it."
                        },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            if (plan.dues.isNotEmpty()) {
                step++
                val interestOnly = plan.dues.count { it.isInterestOnly }
                Text(
                    "$step. Pay ${inr.format(plan.totalDue)} across ${plan.dues.size} " +
                        (if (plan.dues.size == 1) "debt" else "debts") +
                        if (interestOnly == plan.dues.size) " — this is the interest." else ".",
                    style = MaterialTheme.typography.bodyMedium,
                )
                plan.dues.forEach { due ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            "   ${due.debtName}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            inr.format(due.amount) + if (due.isInterestOnly) " interest" else " EMI",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            plan.target?.let { target ->
                step++
                Text(
                    "$step. Put the remaining ${inr.format(target.amount)} on ${target.debtName} " +
                        "(${target.reason}" +
                        (if (target.annualRatePercent > 0.0) ", ${rateText(target.annualRatePercent)} a year" else "") +
                        ").",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (plan.isShort) {
                Text(
                    "This month is ${inr.format(plan.shortfall)} short of what the debts need. " +
                        "Until that is found — earned or not spent — what you owe grows, whichever " +
                        "debt you pay first. No payoff date is worth showing while that is true.",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (!plan.isShort) {
                HorizontalDivider()
                plan.activeDebtsClearBy?.let {
                    Text(
                        if (plan.hasDeferredDebt) {
                            "The debts you are repaying now clear around ${shortMonth(it)}."
                        } else {
                            "Everything clears around ${shortMonth(it)}."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Credit,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (plan.hasDeferredDebt) {
                    plan.everythingClearBy?.let {
                        Text(
                            "Everything clears around ${shortMonth(it)}, counting the debt that " +
                                "has not started repaying yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (plan.activeDebtsClearBy == null) {
                    Text(
                        "At this spare amount the debts do not clear, so there is no date to give.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Caution,
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onMarkPaid, modifier = Modifier.weight(1f)) {
                    Text("Mark this month paid")
                }
                OutlinedButton(onClick = onAddExtra, modifier = Modifier.weight(1f)) {
                    Text("Add extra money")
                }
            }
            TextButton(onClick = onOpenIncomePlan) { Text("Edit income, living cost and cushion") }
        }
    }
}

/** Shown in place of the card when no income phase covers this month. */
@Composable
fun NoIncomeForThisMonthCard(month: YearMonth, onOpenIncomePlan: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Add your income for this month",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "No income phase covers ${monthName(month)}, so there is nothing to work the plan " +
                    "out from. Add the phase you are in now and it will appear.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onOpenIncomePlan) { Text("Add income") }
        }
    }
}

/** The next six months, as plain rows. Deliberately not a graph. */
@Composable
fun OutlookList(plan: MonthPlan, inr: NumberFormat) {
    if (plan.outlook.isEmpty()) return
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Next six months",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
            )
            plan.outlook.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        shortMonth(row.month),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(0.9f),
                    )
                    Text(
                        row.targetDebtName ?: "—",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1.4f),
                    )
                    Text(
                        inr.format(row.totalOwed),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Text(
                "Month, which debt gets the extra, and what is still owed at the end of it.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal fun rateText(annualPercent: Double): String =
    if (annualPercent % 1.0 == 0.0) {
        "${annualPercent.toInt()}%"
    } else {
        String.format(java.util.Locale.US, "%.2f%%", annualPercent)
    }
