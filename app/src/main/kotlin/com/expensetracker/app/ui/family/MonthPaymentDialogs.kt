package com.expensetracker.app.ui.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.expensetracker.app.data.db.ExtraMoneyType
import com.expensetracker.core.debt.MonthPlan
import java.math.BigDecimal
import java.text.NumberFormat

/**
 * Confirms what was actually paid, with every figure editable first.
 *
 * The plan is a suggestion; what gets recorded is what happened. Pre-filling the suggested
 * amounts and letting them be changed is what keeps next month's card honest — if it recorded
 * the plan rather than the payment, the balances would drift away from reality a little every
 * month and the whole thing would quietly become fiction.
 */
@Composable
fun MarkMonthPaidDialog(
    plan: MonthPlan,
    inr: NumberFormat,
    onConfirm: (MonthPaymentDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    val interestFields = remember(plan.month) {
        mutableStateMapOf<String, String>().apply {
            plan.dues.forEach { put(it.debtId, it.amount.toPlainString()) }
        }
    }
    var extraText by remember(plan.month) {
        mutableStateOf(plan.target?.amount?.toPlainString().orEmpty())
    }
    var cushionText by remember(plan.month) {
        mutableStateOf(plan.toCushion.takeIf { it > BigDecimal.ZERO }?.toPlainString().orEmpty())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mark ${monthName(plan.month)} paid") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Change anything you paid differently. Next month's plan is built from these " +
                        "balances, so what you enter here is what it will work from.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                plan.dues.forEach { due ->
                    OutlinedTextField(
                        value = interestFields[due.debtId].orEmpty(),
                        onValueChange = { interestFields[due.debtId] = it },
                        label = { Text(due.debtName) },
                        supportingText = {
                            Text(if (due.isInterestOnly) "Interest paid" else "Instalment paid")
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (plan.toCushion > BigDecimal.ZERO) {
                    OutlinedTextField(
                        value = cushionText,
                        onValueChange = { cushionText = it },
                        label = { Text("Added to cushion") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                plan.target?.let { target ->
                    HorizontalDivider()
                    OutlinedTextField(
                        value = extraText,
                        onValueChange = { extraText = it },
                        label = { Text("Extra onto ${target.debtName}") },
                        supportingText = { Text("Clears any interest owed first, then the principal.") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        MonthPaymentDraft(
                            interestPaid = interestFields
                                .mapValues { (_, text) -> text.toAmount() }
                                .filterValues { it > BigDecimal.ZERO },
                            extraDebtId = plan.target?.debtId,
                            extraAmount = extraText.toAmount(),
                            addedToCushion = cushionText.toAmount(),
                        ),
                    )
                },
            ) { Text("Record") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Logs money that turned up outside the monthly income.
 *
 * Only ever after it arrives. The plan does not forecast a windfall, an IPO profit or a gift:
 * building a payoff date on money that has not been paid out is the one way to make the whole
 * card untrustworthy.
 */
@Composable
fun AddExtraMoneyDialog(
    targetDebtName: String?,
    onConfirm: (BigDecimal, ExtraMoneyType, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var amountText by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(ExtraMoneyType.WINDFALL) }
    val amount = amountText.toAmount()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add extra money") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Where it came from", style = MaterialTheme.typography.labelMedium)
                ExtraMoneyType.entries.forEach { option ->
                    FilterChip(
                        selected = type == option,
                        onClick = { type = option },
                        label = { Text(option.label) },
                    )
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    if (targetDebtName != null) {
                        "This goes straight onto $targetDebtName — any interest owed first, then " +
                            "the principal."
                    } else {
                        "There is no target debt right now, so this is only logged."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = amount > BigDecimal.ZERO,
                onClick = { onConfirm(amount, type, note) },
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** One line per type, so the log is visible without opening anything. */
@Composable
fun ExtraMoneyTotals(totals: Map<ExtraMoneyType, BigDecimal>, inr: NumberFormat) {
    if (totals.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            "Extra money logged",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
        )
        ExtraMoneyType.entries.forEach { type ->
            val total = totals[type] ?: return@forEach
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    type.label,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                Text(inr.format(total), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun String.toAmount(): BigDecimal =
    trim().replace(",", "").toBigDecimalOrNull()?.max(BigDecimal.ZERO) ?: BigDecimal.ZERO
