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
import androidx.compose.material3.Switch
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
import com.expensetracker.app.data.db.DebtFlexibility
import com.expensetracker.app.data.db.DebtHolder
import com.expensetracker.app.data.db.FamilyDebtEntity
import com.expensetracker.app.data.db.InterestCompounding
import com.expensetracker.app.data.db.InterestRateMode
import com.expensetracker.app.data.db.LenderType
import com.expensetracker.app.data.db.annualRatePercent
import com.expensetracker.app.ui.AppViewModelFactory
import com.expensetracker.app.ui.theme.Credit
import com.expensetracker.core.debt.PayoffPlan
import com.expensetracker.core.debt.PayoffStrategy
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun FamilyScreen(
    factory: AppViewModelFactory,
    onOpenIncomePlan: () -> Unit = {},
) {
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
                        color = Credit,
                    )
                }
            }
        }

        if (state.needsIncomePlan) {
            IncomeNeededCard(onOpenIncomePlan)
        }
        state.plan?.let { PayoffPlanCard(it, state.actualVsPlanned, inr, onOpenIncomePlan) }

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
                                        color = if (d.isSettled) Credit else MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Text(
                                    "Started ${d.startDate.format(dateFormatter)} (${v.elapsedDays} days ago) • " +
                                        "Rate: ${d.rateValue} ${d.rateMode.unitSuffix} = " +
                                        "${annualRateText(d.annualRatePercent())} a year (${d.compounding.label})",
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
                                    color = Credit,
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
            onConfirm = { draft ->
                viewModel.addDebt(holder, draft)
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
    onConfirm: (DebtDraft) -> Unit,
) {
    var lender by remember { mutableStateOf("") }
    var principalText by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf(LocalDate.now().toString()) }
    var rateText by remember { mutableStateOf("") }
    var rateMode by remember { mutableStateOf(InterestRateMode.MONTHLY_RUPEES_PER_HUNDRED) }
    var compounding by remember { mutableStateOf(InterestCompounding.SIMPLE) }
    var lenderType by remember { mutableStateOf(LenderType.INFORMAL) }
    var notes by remember { mutableStateOf("") }

    // Everything a bank or app loan needs and an informal one does not. Hidden by default so the
    // common case — money borrowed from a relative at so much per hundred — stays a short form.
    var showMore by remember { mutableStateOf(false) }
    var dueDateText by remember { mutableStateOf("") }
    var tenureText by remember { mutableStateOf("") }
    var minimumText by remember { mutableStateOf("") }
    var prepayText by remember { mutableStateOf("") }
    var penaltyText by remember { mutableStateOf("") }
    var interestPaidText by remember { mutableStateOf("") }
    var fixedDeadline by remember { mutableStateOf(false) }

    val principal = principalText.trim().toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
    val rate = rateText.trim().toBigDecimalOrNull()?.takeIf { it >= BigDecimal.ZERO }
    val date = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()
    val dueDate = dueDateText.trim().takeIf { it.isNotEmpty() }
        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val dueDateInvalid = dueDateText.isNotBlank() && dueDate == null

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
                    isError = date == null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("Borrowed from", style = MaterialTheme.typography.labelMedium)
                LenderType.entries.forEach { type ->
                    FilterChip(
                        selected = lenderType == type,
                        onClick = {
                            lenderType = type
                            // A bank or an app has a date it expects its money on; a relative
                            // usually does not. Still editable below either way.
                            fixedDeadline = type != LenderType.INFORMAL
                        },
                        label = { Text(type.label) },
                    )
                }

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
                if (rate != null) {
                    Text(
                        "That is ${annualRateText(annualRateFrom(rate, rateMode))} a year.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Text("Interest Type", style = MaterialTheme.typography.labelMedium)
                InterestCompounding.entries.forEach { comp ->
                    FilterChip(
                        selected = compounding == comp,
                        onClick = { compounding = comp },
                        label = { Text(comp.label) },
                    )
                }

                TextButton(onClick = { showMore = !showMore }) {
                    Text(if (showMore) "Fewer options" else "Due date, EMI, charges")
                }

                if (showMore) {
                    OutlinedTextField(
                        value = dueDateText,
                        onValueChange = { dueDateText = it },
                        label = { Text("Due date (YYYY-MM-DD, optional)") },
                        isError = dueDateInvalid,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = tenureText,
                        onValueChange = { tenureText = it },
                        label = { Text("or tenure in months (optional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = minimumText,
                        onValueChange = { minimumText = it },
                        label = { Text("EMI / minimum per month (₹, optional)") },
                        supportingText = { Text("Leave blank for a loan where only the interest is due each month.") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = prepayText,
                        onValueChange = { prepayText = it },
                        label = { Text("Charge for paying early (%, optional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = penaltyText,
                        onValueChange = { penaltyText = it },
                        label = { Text("Late payment penalty (₹ per month, optional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = interestPaidText,
                        onValueChange = { interestPaidText = it },
                        label = { Text("Interest already paid (₹, optional)") },
                        supportingText = { Text("Cash handed over as interest. Comes off the accrued figure.") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = fixedDeadline, onCheckedChange = { fixedDeadline = it })
                        Text(
                            "  Has a hard deadline (something bad happens if it is late)",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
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
            val canSave = lender.isNotBlank() && principal != null && rate != null &&
                date != null && !dueDateInvalid
            Button(
                enabled = canSave,
                onClick = {
                    if (!canSave) return@Button
                    onConfirm(
                        DebtDraft(
                            lenderName = lender,
                            principal = principal,
                            startDate = date,
                            rateValue = rate,
                            rateMode = rateMode,
                            compounding = compounding,
                            lenderType = lenderType,
                            flexibility = if (fixedDeadline) {
                                DebtFlexibility.FIXED_DEADLINE
                            } else {
                                DebtFlexibility.FLEXIBLE
                            },
                            dueDate = dueDate,
                            tenureMonths = tenureText.trim().toIntOrNull()?.takeIf { it > 0 },
                            minimumPayment = minimumText.trim().toBigDecimalOrNull()
                                ?.takeIf { it > BigDecimal.ZERO },
                            prepaymentChargePercent = prepayText.trim().toDoubleOrNull()
                                ?.coerceIn(0.0, 100.0) ?: 0.0,
                            latePenaltyAmount = penaltyText.trim().toBigDecimalOrNull()
                                ?.coerceAtLeast(BigDecimal.ZERO) ?: BigDecimal.ZERO,
                            interestPaidAmount = interestPaidText.trim().toBigDecimalOrNull()
                                ?.coerceAtLeast(BigDecimal.ZERO) ?: BigDecimal.ZERO,
                            notes = notes,
                        ),
                    )
                },
            ) { Text("Save Debt") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The entered rate as a yearly percentage, whichever unit it was typed in. */
private fun annualRateFrom(rate: BigDecimal, mode: InterestRateMode): Double = when (mode) {
    InterestRateMode.ANNUAL_PERCENT -> rate.toDouble()
    InterestRateMode.MONTHLY_RUPEES_PER_HUNDRED -> rate.toDouble() * 12.0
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

/**
 * Shown when there are debts but no income has been entered yet.
 *
 * It asks rather than estimates. An earlier version averaged six months of recorded transactions
 * to guess what was left over each month, which answers the wrong question: a payoff plan is
 * about what happens next, and an income that is about to change is invisible in past spending.
 */
@Composable
private fun IncomeNeededCard(onOpenIncomePlan: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("No payoff plan yet", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Tell the app what you earn each month and what it costs you to live, and it will " +
                    "work out which debt to clear first and when all of this is over.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onOpenIncomePlan) { Text("Enter income and living cost") }
        }
    }
}

/**
 * The payoff plan, above the per-person tabs.
 *
 * It opens with whether the surplus covers the interest, because every other number depends on
 * that answer. A phase where it does not means the total owed grows no matter which debt is paid
 * first, and showing a confident payoff date for those months would be a lie told in a nice font.
 */
@Composable
private fun PayoffPlanCard(
    plan: DebtPlanState,
    actual: ActualVsPlanned?,
    inr: NumberFormat,
    onOpenIncomePlan: () -> Unit,
) {
    val comparison = plan.comparison
    val recommended = comparison.recommended
    var showTable by remember { mutableStateOf(false) }
    // Collapsed by default: this card sits above the per-person tabs, and at full height on a
    // small screen it would push them off. The headline answers are always visible; the
    // breakdowns are one tap away.
    var expanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (comparison.isFullyAffordable) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.errorContainer
            },
        ),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Plan", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                TextButton(onClick = onOpenIncomePlan) { Text("Edit income") }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Owed now, with interest run up", style = MaterialTheme.typography.bodySmall)
                Text(
                    inr.format(comparison.totalOwed),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Interest, per month", style = MaterialTheme.typography.bodySmall)
                Text(
                    inr.format(comparison.monthlyInterestNow),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                )
            }

            HorizontalDivider()

            // What you have, phase by phase. This is the check that decides whether a payoff date
            // means anything at all.
            val phasesToShow = if (expanded) comparison.phases else comparison.phases.take(1)
            phasesToShow.forEach { phase ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "${phase.label} (${monthRangeText(phase.startMonth, phase.endMonth)})",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${inr.format(phase.surplus)} / mo",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = if (phase.coversInterest) Credit else MaterialTheme.colorScheme.error,
                    )
                }
            }

            if (!comparison.isFullyAffordable) {
                HorizontalDivider()
                Text(
                    "The interest costs more than you have left in " +
                        if (comparison.unaffordablePhases.size == 1) {
                            "the ${comparison.unaffordablePhases.first().label} phase."
                        } else {
                            "${comparison.unaffordablePhases.size} of these phases."
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                )
                comparison.unaffordablePhases.forEach { phase ->
                    Text(
                        "${phase.label}: short by ${inr.format(phase.shortfall)} a month. " +
                            "Until that is found — earned or not spent — what is owed grows, " +
                            "whichever debt you pay first.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    "So there is no honest payoff date for those months. Everything below assumes " +
                        "the shortfall gets covered.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider()

            recommended.firstTarget?.let { first ->
                Text(
                    "Clear ${first.name} first (${first.holder}).",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "${strategyReason(recommended.strategy)} Gone by ${monthText(first.month)}, " +
                        "and its payment then rolls into the next one.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            val debtFree = recommended.debtFreeMonth
            if (debtFree != null) {
                Text(
                    "Debt-free by ${monthText(debtFree)}" +
                        (recommended.monthsToDebtFree?.let { " — ${monthsPhrase(it)} from now" } ?: "") + ".",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                )
            } else {
                Text(
                    "At this surplus the debts do not clear, so there is no payoff date to give.",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                "Interest paid along the way: ${inr.format(recommended.totalInterestPaid)}.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val saved = comparison.interestSaved
            val monthsSaved = comparison.monthsSaved
            if (saved > BigDecimal.ZERO || (monthsSaved != null && monthsSaved > 0)) {
                Text(
                    buildString {
                        append("This order saves ")
                        append(inr.format(saved))
                        if (monthsSaved != null && monthsSaved > 0) {
                            append(" and ")
                            append(monthsPhrase(monthsSaved))
                        }
                        append(" against ")
                        append(strategyName(comparison.alternative.strategy))
                        append('.')
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    "Paying them the other way round (${strategyName(comparison.alternative.strategy)}) " +
                        "costs the same here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (expanded && recommended.cleared.size > 1) {
                HorizontalDivider()
                Text("Order", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                recommended.cleared.forEachIndexed { index, step ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            "${index + 1}. ${step.name}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(monthText(step.month), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            if (expanded && actual != null && actual.isWorthShowing) {
                HorizontalDivider()
                Text(
                    "Last month (${monthText(actual.month)}) the app recorded " +
                        "${inr.format(actual.actualIncome)} in and ${inr.format(actual.actualSpending)} " +
                        "spent, against ${inr.format(actual.plannedIncome)} and " +
                        "${inr.format(actual.plannedSpending)} in this plan. " +
                        "If that is the new normal, edit the income.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Less" else "More detail")
                }
                if (recommended.months.isNotEmpty()) {
                    TextButton(onClick = { showTable = true }) { Text("Month by month") }
                }
            }
        }
    }

    if (showTable) {
        MonthByMonthDialog(
            plan = recommended,
            debtNames = comparison.debtNames,
            inr = inr,
            onDismiss = { showTable = false },
        )
    }
}

/**
 * Every month of the plan, in order: what came in, what was left over, which debt the spare money
 * went to, and what is still owed on each at the end of it.
 *
 * It is a dialog rather than part of the card because it is long, and because it is the thing you
 * open when you want to check the plan rather than follow it.
 */
@Composable
private fun MonthByMonthDialog(
    plan: PayoffPlan,
    debtNames: Map<String, String>,
    inr: NumberFormat,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Month by month") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                plan.months.take(MAX_TABLE_MONTHS).forEach { month ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                monthText(month.month),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                month.phaseLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            "In ${inr.format(month.income)} · spare ${inr.format(month.surplus)} · " +
                                "interest ${inr.format(month.interestCharged)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (month.coveredInterest) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                        if (month.targetDebtName != null && month.extraToTarget > BigDecimal.ZERO) {
                            Text(
                                "Extra ${inr.format(month.extraToTarget)} → ${month.targetDebtName}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else if (!month.coveredInterest) {
                            Text(
                                "Nothing spare: the interest was not fully covered this month.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (month.balances.isEmpty()) {
                            Text(
                                "Nothing left owed.",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = Credit,
                            )
                        } else {
                            month.balances.forEach { (id, balance) ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        debtNames[id] ?: "Debt",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(inr.format(balance), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
                val hidden = plan.months.size - MAX_TABLE_MONTHS
                if (hidden > 0) {
                    Text(
                        "…and $hidden more ${if (hidden == 1) "month" else "months"} after this.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** How many months the table draws. Everything is scrolled inside a dialog, so this is a limit
 * on how much is built at once, not on how long the plan may be. */
private const val MAX_TABLE_MONTHS = 60

private val MONTH_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM yyyy")

private fun monthText(month: YearMonth): String = month.format(MONTH_LABEL)

private fun monthRangeText(start: YearMonth, end: YearMonth?): String =
    if (end == null) "${monthText(start)} onwards" else "${monthText(start)}–${monthText(end)}"

/** The entered rate written as a yearly figure, which is the only way these are comparable. */
private fun annualRateText(annualPercent: Double): String =
    if (annualPercent % 1.0 == 0.0) {
        "${annualPercent.toInt()}%"
    } else {
        String.format(Locale.US, "%.2f%%", annualPercent)
    }

private fun strategyName(strategy: PayoffStrategy): String = when (strategy) {
    PayoffStrategy.AVALANCHE -> "highest rate first"
    PayoffStrategy.SNOWBALL -> "smallest balance first"
}

private fun strategyReason(strategy: PayoffStrategy): String = when (strategy) {
    PayoffStrategy.AVALANCHE -> "It is the dearest money you are borrowing."
    PayoffStrategy.SNOWBALL -> "Clearing the smallest frees its payment soonest, and here that works out cheaper overall."
}

private fun monthsPhrase(months: Int): String = when {
    months <= 1 -> "a month"
    months < 12 -> "$months months"
    months % 12 == 0 -> "${months / 12} ${if (months / 12 == 1) "year" else "years"}"
    else -> "${months / 12}y ${months % 12}m"
}
