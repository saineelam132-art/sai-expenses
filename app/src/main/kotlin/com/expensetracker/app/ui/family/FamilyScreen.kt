package com.expensetracker.app.ui.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.expensetracker.app.data.db.DebtHolder
import com.expensetracker.app.data.db.FamilyDebtEntity
import com.expensetracker.app.data.db.InterestCompounding
import com.expensetracker.app.data.db.InterestRateMode
import com.expensetracker.app.ui.AppViewModelFactory
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun FamilyScreen(factory: AppViewModelFactory) {
    val viewModel: FamilyViewModel = viewModel(factory = factory)
    val state by viewModel.uiState.collectAsState()
    val inr = remember { NumberFormat.getCurrencyInstance(Locale("en", "IN")) }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("dd MMM yyyy") }

    // 0 = Father, 1 = Mother, 2 = Me, 3 = Sister (Exam Expenses)
    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddDebtFor by remember { mutableStateOf<DebtHolder?>(null) }
    var repayTarget by remember { mutableStateOf<FamilyDebtEntity?>(null) }
    var showAddSisterExpense by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        // Family Total Payable Header Banner
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("Total Family Debt (Live Interest)", style = MaterialTheme.typography.labelMedium)
                    Text(
                        inr.format(state.combinedFamilyPayable),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Sister (This Month)", style = MaterialTheme.typography.labelSmall)
                    Text(
                        inr.format(state.sisterThisMonthTotal),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF1B7A43),
                    )
                }
            }
        }

        TabRow(selectedTabIndex = selectedTab) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Father") })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Mother") })
            Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Me") })
            Tab(selected = selectedTab == 3, onClick = { selectedTab = 3 }, text = { Text("Sister") })
        }

        if (selectedTab in 0..2) {
            val holder = DebtHolder.entries[selectedTab]
            val summary = state.holderSummaries.firstOrNull { it.holder == holder }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Card(shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${holder.displayName}'s Debt Summary",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Button(onClick = { showAddDebtFor = holder }) { Text("+ Add Debt") }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Principal Remaining")
                                Text(inr.format(summary?.totalPrincipal ?: BigDecimal.ZERO), fontWeight = FontWeight.SemiBold)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Live Accrued Interest")
                                Text(
                                    inr.format(summary?.totalAccruedInterest ?: BigDecimal.ZERO),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            HorizontalDivider()
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Total Payable Today", fontWeight = FontWeight.Bold)
                                Text(
                                    inr.format(summary?.totalPayableNow ?: BigDecimal.ZERO),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }

                val debts = summary?.debts.orEmpty()
                if (debts.isEmpty()) {
                    item {
                        Text(
                            "No debts recorded under ${holder.displayName} yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(debts, key = { it.debt.id }) { item ->
                        val d = item.debt
                        val v = item.valuation
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (d.isSettled) {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                            ),
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(d.lenderName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text(
                                        if (d.isSettled) "SETTLED" else inr.format(v.totalPayableToday),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (d.isSettled) Color(0xFF1B7A43) else MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Text(
                                    "Started ${d.startDate.format(dateFormatter)} (${v.elapsedDays} days ago) • Rate: ${d.rateValue} ${d.rateMode.unitSuffix} (${d.compounding.label})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (!d.isSettled) {
                                    Text(
                                        "Principal: ${inr.format(v.remainingPrincipal)}  +  Interest: ${inr.format(v.accruedInterest)}  (~${inr.format(v.monthlyInterestEstimate)}/mo)",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                                if (!d.notes.isNullOrBlank()) {
                                    Text(d.notes, style = MaterialTheme.typography.bodySmall)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (!d.isSettled) {
                                        AssistChip(onClick = { repayTarget = d }, label = { Text("Pay Principal") })
                                    }
                                    AssistChip(
                                        onClick = { viewModel.toggleSettled(d) },
                                        label = { Text(if (d.isSettled) "Reopen" else "Mark Settled") },
                                    )
                                    TextButton(onClick = { viewModel.deleteDebt(d) }) {
                                        Text("Delete", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // Sister's Exam Preparation Expenses Tab
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Card(shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Sister's Exam Preparation",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Button(onClick = { showAddSisterExpense = true }) { Text("+ Add Expense") }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("This Month Total")
                                Text(
                                    inr.format(state.sisterThisMonthTotal),
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF1B7A43),
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("All-Time Exam Support")
                                Text(inr.format(state.sisterAllTimeTotal), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                if (state.sisterExpenses.isEmpty()) {
                    item {
                        Text(
                            "No exam preparation expenses logged yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(state.sisterExpenses, key = { it.id }) { exp ->
                        Card(shape = RoundedCornerShape(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(exp.title, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        exp.date.format(dateFormatter) + (exp.notes?.let { " • $it" } ?: ""),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(inr.format(exp.amount), fontWeight = FontWeight.Bold)
                                    TextButton(onClick = { viewModel.deleteSisterExpense(exp) }) {
                                        Text("Remove", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    showAddDebtFor?.let { holder ->
        AddDebtDialog(
            holder = holder,
            onDismiss = { showAddDebtFor = null },
            onConfirm = { lender, principal, date, rate, mode, comp, notes ->
                viewModel.addDebt(holder, lender, principal, date, rate, mode, comp, notes)
                showAddDebtFor = null
            },
        )
    }

    repayTarget?.let { debt ->
        RepayDebtDialog(
            debt = debt,
            onDismiss = { repayTarget = null },
            onConfirm = { amount ->
                viewModel.recordRepayment(debt, amount)
                repayTarget = null
            },
        )
    }

    if (showAddSisterExpense) {
        AddSisterExpenseDialog(
            onDismiss = { showAddSisterExpense = false },
            onConfirm = { title, amount, date, notes ->
                viewModel.addSisterExpense(title, amount, date, notes)
                showAddSisterExpense = false
            },
        )
    }
}

@Composable
private fun AddDebtDialog(
    holder: DebtHolder,
    onDismiss: () -> Unit,
    onConfirm: (String, BigDecimal, LocalDate, BigDecimal, InterestRateMode, InterestCompounding, String?) -> Unit,
) {
    var lender by remember { mutableStateOf("") }
    var principalText by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf(LocalDate.now().toString()) }
    var rateText by remember { mutableStateOf("") }
    var rateMode by remember { mutableStateOf(InterestRateMode.MONTHLY_RUPEES_PER_HUNDRED) }
    var compounding by remember { mutableStateOf(InterestCompounding.SIMPLE) }
    var notes by remember { mutableStateOf("") }

    val principal = principalText.trim().toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
    val rate = rateText.trim().toBigDecimalOrNull()?.takeIf { it >= BigDecimal.ZERO }
    val date = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Debt (${holder.displayName})") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = lender,
                    onValueChange = { lender = it },
                    label = { Text("Lender Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = principalText,
                    onValueChange = { principalText = it },
                    label = { Text("Principal Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text("Start Date (YYYY-MM-DD)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Interest Rate Mode", style = MaterialTheme.typography.labelMedium)
                InterestRateMode.entries.forEach { mode ->
                    FilterChip(
                        selected = rateMode == mode,
                        onClick = { rateMode = mode },
                        label = { Text(mode.label) },
                    )
                }
                OutlinedTextField(
                    value = rateText,
                    onValueChange = { rateText = it },
                    label = { Text("Rate (${rateMode.unitSuffix})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Interest Type", style = MaterialTheme.typography.labelMedium)
                InterestCompounding.entries.forEach { comp ->
                    FilterChip(
                        selected = compounding == comp,
                        onClick = { compounding = comp },
                        label = { Text(comp.label) },
                    )
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (lender.isNotBlank() && principal != null && rate != null && date != null) {
                        onConfirm(lender, principal, date, rate, rateMode, compounding, notes)
                    }
                },
                enabled = lender.isNotBlank() && principal != null && rate != null && date != null,
            ) { Text("Save Debt") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RepayDebtDialog(
    debt: FamilyDebtEntity,
    onDismiss: () -> Unit,
    onConfirm: (BigDecimal) -> Unit,
) {
    var amountText by remember { mutableStateOf("") }
    val amount = amountText.trim().toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Repay Principal: ${debt.lenderName}") },
        text = {
            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it },
                label = { Text("Principal Paid Back (₹)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { if (amount != null) onConfirm(amount) }, enabled = amount != null) {
                Text("Record Payment")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AddSisterExpenseDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, BigDecimal, LocalDate, String?) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf(LocalDate.now().toString()) }
    var notes by remember { mutableStateOf("") }

    val amount = amountText.trim().toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
    val date = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log Sister's Exam Expense") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Purpose (e.g., Exam fee, Books, Coaching)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text("Date (YYYY-MM-DD)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Note (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (title.isNotBlank() && amount != null && date != null) {
                        onConfirm(title, amount, date, notes)
                    }
                },
                enabled = title.isNotBlank() && amount != null && date != null,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}