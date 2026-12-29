package com.expensetracker.app.ui.income

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.expensetracker.app.data.db.IncomePhaseEntity
import com.expensetracker.app.ui.AppViewModelFactory
import com.expensetracker.app.ui.theme.Credit
import com.expensetracker.core.debt.MonthInput
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Where the payoff plan gets its numbers.
 *
 * Two things are asked for and nothing is guessed: what comes in each month, in phases, and what
 * living costs. The surplus is the subtraction, shown next to each phase so the arithmetic is
 * visible rather than hidden inside the plan.
 */
@Composable
fun IncomePlanScreen(
    factory: AppViewModelFactory,
    onDone: () -> Unit = {},
) {
    val viewModel: IncomePlanViewModel = viewModel(factory = factory)
    val state by viewModel.uiState.collectAsState()
    val inr = remember { NumberFormat.getCurrencyInstance(Locale("en", "IN")) }
    val monthLabel = remember { DateTimeFormatter.ofPattern("MMM yyyy") }

    var livingText by remember { mutableStateOf("") }
    var bufferText by remember { mutableStateOf("") }
    var cushionTargetText by remember { mutableStateOf("") }
    var cushionSavedText by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<PhaseEditTarget?>(null) }

    // Fill the fields from storage once it has loaded, without stamping over typing afterwards.
    LaunchedEffect(state.hasSettings) {
        if (state.hasSettings) {
            if (livingText.isBlank()) livingText = state.monthlyLivingCost.toPlainString()
            if (bufferText.isBlank() && state.monthlyBuffer > BigDecimal.ZERO) {
                bufferText = state.monthlyBuffer.toPlainString()
            }
            if (cushionTargetText.isBlank() && state.cushionTarget > BigDecimal.ZERO) {
                cushionTargetText = state.cushionTarget.toPlainString()
            }
            if (cushionSavedText.isBlank() && state.cushionSaved > BigDecimal.ZERO) {
                cushionSavedText = state.cushionSaved.toPlainString()
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("Income and living cost", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "The payoff plan is built from these, not from your past transactions. Your income " +
                    "is about to change in ways last year's spending cannot show, so it is asked for " +
                    "rather than guessed.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            OutlinedTextField(
                value = livingText,
                onValueChange = { livingText = it },
                label = { Text("Monthly living cost (₹)") },
                supportingText = { Text("Rent, food, travel, phone — everything that is not debt repayment.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            OutlinedTextField(
                value = bufferText,
                onValueChange = { bufferText = it },
                label = { Text("Safety buffer (₹, optional)") },
                supportingText = { Text("Held back each month and never put towards debt. Leave blank for none.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            OutlinedTextField(
                value = cushionTargetText,
                onValueChange = { cushionTargetText = it },
                label = { Text("Cushion target (₹)") },
                supportingText = {
                    Text("An emergency fund to build before spare money starts going at the debts.")
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            OutlinedTextField(
                value = cushionSavedText,
                onValueChange = { cushionSavedText = it },
                label = { Text("Cushion saved so far (₹)") },
                supportingText = { Text("Once this reaches the target, every spare rupee goes at the debts.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Button(
                onClick = {
                    viewModel.saveLivingCost(
                        livingCost = livingText.toAmountOrZero(),
                        buffer = bufferText.toAmountOrZero(),
                        cushionTarget = cushionTargetText.toAmountOrZero(),
                        cushionSaved = cushionSavedText.toAmountOrZero(),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save living cost and cushion") }
        }

        // The plan needs both halves. Adding phases and never tapping Save leaves the Family tab
        // saying there is no plan, with no hint as to why — which looks like the screen is broken.
        if (!state.hasSettings) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Text(
                        "Not saved yet. The plan needs your living cost as well as your income " +
                            "phases, so tap Save above or the Family tab will keep saying there is " +
                            "no plan.",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        }

        item { HorizontalDivider() }

        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Income phases", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                TextButton(onClick = { editing = PhaseEditTarget(null) }) { Text("Add phase") }
            }
            Text(
                "One per stretch of known income — a stipend, then the salary after it. Leave the " +
                    "last one open-ended.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (state.phases.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Text(
                        "No income entered yet, so there is no plan to show. Add the phase you are in " +
                            "now, then the one that follows it.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        }

        items(state.phases, key = { it.phase.id }) { row ->
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(row.phase.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "${inr.format(row.phase.monthlyIncome)} a month, from " +
                            "${row.phase.startMonth.format(monthLabel)} " +
                            (row.phase.endMonth?.let { "to ${it.format(monthLabel)}" } ?: "onwards"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Leaves ${inr.format(row.surplus)} a month for debt",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = if (row.surplus > BigDecimal.ZERO) Credit else MaterialTheme.colorScheme.error,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { editing = PhaseEditTarget(row.phase) }) { Text("Edit") }
                        TextButton(onClick = { viewModel.deletePhase(row.phase) }) { Text("Remove") }
                    }
                }
            }
        }

        item {
            OutlinedButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Done") }
        }
    }

    editing?.let { target ->
        PhaseDialog(
            existing = target.phase,
            onDismiss = { editing = null },
            onSave = { label, income, start, end ->
                viewModel.savePhase(target.phase, label, income, start, end)
                editing = null
            },
        )
    }
}

private data class PhaseEditTarget(val phase: IncomePhaseEntity?)

@Composable
private fun PhaseDialog(
    existing: IncomePhaseEntity?,
    onDismiss: () -> Unit,
    onSave: (String, BigDecimal, YearMonth, YearMonth?) -> Unit,
) {
    var label by remember { mutableStateOf(existing?.label.orEmpty()) }
    var income by remember { mutableStateOf(existing?.monthlyIncome?.toPlainString().orEmpty()) }
    // Month and year are separate fields on purpose. A single "MM/YYYY" box needs a slash, and
    // the number keypad Android shows for a numeric field has no slash key — so the month could
    // not be typed at all, the field stayed red, and Save never enabled.
    val now = YearMonth.now()
    var startMonthText by remember { mutableStateOf((existing?.startMonth ?: now).monthValue.toString()) }
    var startYearText by remember { mutableStateOf((existing?.startMonth ?: now).year.toString()) }
    var openEnded by remember { mutableStateOf(existing?.endMonth == null) }
    var endMonthText by remember { mutableStateOf(existing?.endMonth?.monthValue?.toString().orEmpty()) }
    var endYearText by remember { mutableStateOf(existing?.endMonth?.year?.toString().orEmpty()) }

    val startMonth = monthFrom(startMonthText, startYearText)
    val endMonth = if (openEnded) null else monthFrom(endMonthText, endYearText)
    val canSave = startMonth != null &&
        income.toAmountOrNull() != null &&
        (openEnded || (endMonth != null && endMonth >= startMonth))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add income phase" else "Edit income phase") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("What is it") },
                    placeholder = { Text("Internship, Job, After raise") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = income,
                    onValueChange = { income = it },
                    label = { Text("Monthly in-hand income (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                )
                Text("Starts", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = startMonthText,
                        onValueChange = { startMonthText = it.filter(Char::isDigit).take(2) },
                        label = { Text("Month") },
                        placeholder = { Text("1-12") },
                        isError = startMonth == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = startYearText,
                        onValueChange = { startYearText = it.filter(Char::isDigit).take(4) },
                        label = { Text("Year") },
                        isError = startMonth == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1.2f),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = openEnded, onCheckedChange = { openEnded = it })
                    Text(
                        "  Carries on from here",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (!openEnded) {
                    Text("Last month", style = MaterialTheme.typography.labelMedium)
                    val endBad = endMonth == null || (startMonth != null && endMonth < startMonth)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = endMonthText,
                            onValueChange = { endMonthText = it.filter(Char::isDigit).take(2) },
                            label = { Text("Month") },
                            placeholder = { Text("1-12") },
                            isError = endBad,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = endYearText,
                            onValueChange = { endYearText = it.filter(Char::isDigit).take(4) },
                            label = { Text("Year") },
                            isError = endBad,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1.2f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    val s = startMonth ?: return@TextButton
                    val amount = income.toAmountOrNull() ?: return@TextButton
                    onSave(label, amount, s, endMonth)
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A month from the two fields, reusing the parser that is already tested. */
private fun monthFrom(monthText: String, yearText: String): YearMonth? =
    MonthInput.parse("${monthText.trim()}/${yearText.trim()}")

internal fun String.toAmountOrNull(): BigDecimal? =
    trim().replace(",", "").takeIf { it.isNotEmpty() }?.toBigDecimalOrNull()

internal fun String.toAmountOrZero(): BigDecimal = toAmountOrNull() ?: BigDecimal.ZERO
