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
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.ScrollableTabRow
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
import com.expensetracker.app.data.db.SisterExpenseEntity
import com.expensetracker.app.data.db.LenderType
import com.expensetracker.app.data.db.RepaidBy
import com.expensetracker.app.data.db.annualRatePercent
import com.expensetracker.app.data.db.evaluateAsOf
import com.expensetracker.app.data.db.isMine
import com.expensetracker.app.data.db.notYetRepaying
import com.expensetracker.app.data.db.resolvedDueDate
import com.expensetracker.app.ui.AppViewModelFactory
import com.expensetracker.app.ui.charts.DebtStack
import com.expensetracker.app.ui.charts.DebtStackChart
import com.expensetracker.app.ui.theme.Caution
import com.expensetracker.app.ui.theme.Credit
import com.expensetracker.core.debt.DebtPlanComparison
import com.expensetracker.core.debt.PayoffPlan
import com.expensetracker.core.debt.PlanPick
import com.expensetracker.core.debt.PlanWeights
import com.expensetracker.core.debt.RatioBand
import com.expensetracker.core.debt.WhatIf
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
    var settleTarget by remember { mutableStateOf<FamilyDebtEntity?>(null) }
    var showAddSisterExpense by remember { mutableStateOf(false) }
    var showAllPlans by remember { mutableStateOf(false) }
    var showWhatIf by remember { mutableStateOf(false) }
    var showCharts by remember { mutableStateOf(false) }
    var showWeights by remember { mutableStateOf(false) }
    var showMarkPaid by remember { mutableStateOf(false) }
    var showAddExtra by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    val ratiosById = remember(state.comparison) {
        state.comparison?.ratios.orEmpty().associateBy { it.debtId }
    }

    Column(Modifier.fillMaxSize()) {
        // "Everyone" first, because the question on opening this tab is usually "where do we
        // stand", not "what does one particular person owe". Hopping four tabs to assemble that
        // in your head was the complaint.
        ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 0.dp) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Everyone") })
            DebtHolder.entries.forEachIndexed { index, holder ->
                Tab(
                    selected = selectedTab == index + 1,
                    onClick = { selectedTab = index + 1 },
                    text = { Text(holder.displayName) },
                )
            }
        }

        run {
            val holder = DebtHolder.entries.getOrNull(selectedTab - 1)
            val summary = holder?.let { h -> state.holderSummaries.firstOrNull { it.holder == h } }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Everything above the per-person list scrolls with it. Pinning it
                // meant the month card squeezed the tabs off a small screen.
                item { FamilyTotalCard(state, inr) }

                // The one card that answers the question people actually have on the first of the month.
                // Everything that compares eight orderings on four factors is still here, behind
                // "Advanced" at the bottom — useful once, not every month.
                item {
                    val monthPlan = state.monthPlan
                    when {
                        monthPlan == null && state.needsIncomePlan -> IncomeNeededCard(onOpenIncomePlan)
                        monthPlan != null && monthPlan.hasNoIncome ->
                            NoIncomeForThisMonthCard(monthPlan.month, onOpenIncomePlan)
                        monthPlan != null -> ThisMonthCard(
                            plan = monthPlan,
                            inr = inr,
                            onMarkPaid = { showMarkPaid = true },
                            onAddExtra = { showAddExtra = true },
                            onOpenIncomePlan = onOpenIncomePlan,
                        )
                    }
                }

                state.monthPlan?.takeIf { !it.hasNoIncome }?.let { monthPlan ->
                    item { OutlookList(monthPlan, inr) }
                }

                // Tab 0: everyone at once. Each person's debts under their own heading, then
                // one bar per lender showing what was borrowed against what the interest has
                // added. No tab-hopping to assemble the picture in your head.
                if (holder == null) {
                    item { EveryoneOverviewCard(state, inr) }
                    state.holderSummaries.filter { it.debts.any { row -> !row.debt.isSettled } }
                        .forEach { personSummary ->
                            item {
                                Text(
                                    "${personSummary.holder.displayName} — ${inr.format(personSummary.totalPayableNow)}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            items(
                                personSummary.debts.filterNot { it.debt.isSettled },
                                key = { "overview-" + it.debt.id },
                            ) { row ->
                                OverviewDebtRow(row, state.emiWarnings[row.debt.id] != null, inr)
                            }
                        }
                } else {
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
                                // What these debts demand every month regardless of any plan: the
                                // instalments where there are any, the interest where there are not.
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Minimum Every Month")
                                    Text(
                                        inr.format(summary?.monthlyPayment ?: BigDecimal.ZERO),
                                        fontWeight = FontWeight.SemiBold,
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

                    // How the recommended plan treats this person in particular. The plan is run
                    // across the whole family, so without this a person can see what they owe but
                    // never what is being done about it.
                    state.comparison?.let { comparison ->
                        item {
                            PersonPlanCard(
                                holder = holder,
                                summary = summary,
                                comparison = comparison,
                                inr = inr,
                            )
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
                            // A debt somebody else repays is dimmed like a settled one: it is on the
                            // list because it is part of the family picture, not because it is mine
                            // to pay. It is in no plan and in no net worth figure.
                            val notMine = !d.isMine()
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (d.isSettled || notMine) {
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
                                            "${annualRateText(d.annualRatePercent())} a year (${d.compounding.label})" +
                                            (d.resolvedDueDate()?.let { " • due ${it.format(dateFormatter)}" } ?: "") +
                                            (d.minimumPayment?.let { " • ${inr.format(it)}/mo" } ?: ""),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    // The two interest ratios, flagged against the thresholds from
                                    // Settings. A loan that has already cost a fifth of what was
                                    // borrowed should say so where the loan is, not only in a summary.
                                    if (notMine) {
                                        Text(
                                            "Repaid by someone else",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (d.notYetRepaying()) {
                                        Text(
                                            d.repaymentStartDate?.let {
                                                "Repayment starts ${it.format(dateFormatter)}" +
                                                    if (d.interestCoveredBySubsidy) {
                                                        " — interest covered until then"
                                                    } else {
                                                        ""
                                                    }
                                            }.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Credit,
                                        )
                                    }
                                    if (d.pinned) {
                                        Text(
                                            "Pinned — paid before the others",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Caution,
                                        )
                                    }
                                    // Section 6: the instalment that will not finish the job.
                                    state.emiWarnings[d.id]?.let { check ->
                                        Text(
                                            "This EMI will not clear the loan in ${check.tenureMonths} " +
                                                "months. About ${inr.format(check.requiredEmi)} a month " +
                                                "is needed.",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                    ratiosById[d.id]?.takeIf { !d.isSettled }?.let { ratio ->
                                        Text(
                                            "Interest: ${percent(ratio.accruedRatio)} of what was borrowed so far, " +
                                                "${percent(ratio.projectedRatio)} more to come on minimums only",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (ratio.worstBand == RatioBand.OK) {
                                                FontWeight.Normal
                                            } else {
                                                FontWeight.Bold
                                            },
                                            color = bandColor(ratio.worstBand),
                                        )
                                    }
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
                                            AssistChip(
                                                onClick = { settleTarget = d },
                                                label = { Text("Settle up") },
                                            )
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

                    if (holder == DebtHolder.SISTER) {
                        sisterExpenseSection(
                            state = state,
                            inr = inr,
                            dateFormatter = dateFormatter,
                            onAdd = { showAddSisterExpense = true },
                            onRemove = viewModel::deleteSisterExpense,
                        )
                    }

                }

                // The eight-plan comparison, the charts, the what-if panel and the weight
                // sliders. All still here and still tested — just not the first thing you
                // see every month, which is what they had become.
                item {
                    TextButton(onClick = { showAdvanced = !showAdvanced }) {
                        Text(if (showAdvanced) "Hide advanced" else "Advanced")
                    }
                }
                if (showAdvanced) {
                    item {
                        state.comparison?.let { comparison ->
                            PlanPicksCard(
                                comparison = comparison,
                                actual = state.actualVsPlanned,
                                inr = inr,
                                onOpenIncomePlan = onOpenIncomePlan,
                                onOpenPlans = { showAllPlans = true },
                                onOpenWhatIf = { showWhatIf = true },
                                onOpenCharts = { showCharts = true },
                                onOpenWeights = { showWeights = true },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showMarkPaid) {
        state.monthPlan?.let { monthPlan ->
            MarkMonthPaidDialog(
                plan = monthPlan,
                inr = inr,
                onConfirm = { draft ->
                    viewModel.markMonthPaid(draft)
                    showMarkPaid = false
                },
                onDismiss = { showMarkPaid = false },
            )
        }
    }

    if (showAddExtra) {
        AddExtraMoneyDialog(
            targetDebtName = state.monthPlan?.target?.debtName,
            onConfirm = { amount, type, note ->
                viewModel.addExtraMoney(amount, type, note, state.monthPlan?.target?.debtId)
                showAddExtra = false
            },
            onDismiss = { showAddExtra = false },
        )
    }

    if (showWeights) {
        WeightsDialog(
            weights = state.weights,
            onChange = viewModel::setWeight,
            onReset = viewModel::resetWeights,
            onDismiss = { showWeights = false },
        )
    }

    if (showCharts) {
        state.comparison?.let { comparison ->
            DebtChartsDialog(comparison, inr) { showCharts = false }
        }
    }

    if (showWhatIf) {
        state.comparison?.let { comparison ->
            WhatIfDialog(
                comparison = comparison,
                current = state.whatIf,
                inr = inr,
                onChange = viewModel::setWhatIf,
                onReset = viewModel::clearWhatIf,
                onDismiss = { showWhatIf = false },
            )
        }
    }

    if (showAllPlans) {
        state.comparison?.let { comparison ->
            AllPlansDialog(comparison, inr) { showAllPlans = false }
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

    settleTarget?.let { debt ->
        SettleDebtDialog(
            debt = debt,
            inr = inr,
            onDismiss = { settleTarget = null },
            onConfirm = { amount ->
                viewModel.settleDebt(debt, amount)
                settleTarget = null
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
    var repaidByMe by remember { mutableStateOf(true) }
    var pinned by remember { mutableStateOf(false) }
    var subsidy by remember { mutableStateOf(false) }
    var repaymentStartText by remember { mutableStateOf("") }

    val principal = principalText.trim().toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
    val rate = rateText.trim().toBigDecimalOrNull()?.takeIf { it >= BigDecimal.ZERO }
    val date = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()
    val dueDate = dueDateText.trim().takeIf { it.isNotEmpty() }
        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val dueDateInvalid = dueDateText.isNotBlank() && dueDate == null
    val repaymentStart = repaymentStartText.trim().takeIf { it.isNotEmpty() }
        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val repaymentStartInvalid = repaymentStartText.isNotBlank() && repaymentStart == null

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

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = repaidByMe, onCheckedChange = { repaidByMe = it })
                    Column {
                        Text(
                            if (repaidByMe) "  I repay this" else "  Someone else repays it",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            "  Kept off your plan and your net worth when someone else pays it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = pinned, onCheckedChange = { pinned = it })
                    Column {
                        Text("  Pay this one first", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "  For a lender who will not wait, whatever the rates say.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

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
                        value = repaymentStartText,
                        onValueChange = { repaymentStartText = it },
                        label = { Text("Repayment starts (YYYY-MM-DD, optional)") },
                        supportingText = {
                            Text("Leave blank if you are already repaying it. Before this date nothing is due.")
                        },
                        isError = repaymentStartInvalid,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = subsidy, onCheckedChange = { subsidy = it })
                        Column {
                            Text(
                                "  Interest covered until then",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "  Someone else pays the interest until repayment starts, so none of it is yours.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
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
                date != null && !dueDateInvalid && !repaymentStartInvalid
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
                            repaidBy = if (repaidByMe) RepaidBy.ME else RepaidBy.OTHER,
                            repaymentStartDate = repaymentStart,
                            interestCoveredBySubsidy = subsidy,
                            pinned = pinned,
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
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("No payoff plan yet", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Tell the app what you earn each month and what it costs you to live, and it will " +
                    "compare eight ways of clearing these debts and say which to pay first.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onOpenIncomePlan) { Text("Enter income and living cost") }
        }
    }
}

/**
 * The plan card, above the per-person tabs.
 *
 * It leads with whether the surplus covers the interest, because every other number depends on
 * that answer. Then three picks rather than one: the cheapest plan is often not the one that
 * leaves money in hand in a bad month, and pretending there is a single right answer would mean
 * hiding that. The card stays collapsed by default — it sits above the tabs, and at full height
 * on a small screen it would push them off.
 */
@Composable
private fun PlanPicksCard(
    comparison: DebtPlanComparison,
    actual: ActualVsPlanned?,
    inr: NumberFormat,
    onOpenIncomePlan: () -> Unit,
    onOpenPlans: () -> Unit,
    onOpenWhatIf: () -> Unit,
    onOpenCharts: () -> Unit,
    onOpenWeights: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var showTable by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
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

            if (comparison.whatIf.isActive) {
                Text(
                    "Showing a what-if, not your actual plan.",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Caution,
                )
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

            // Whether the money is there at all, phase by phase. This decides whether a payoff
            // date means anything.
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
                comparison.unaffordablePhases.forEach { phase ->
                    Text(
                        "${phase.label}: short by ${inr.format(phase.shortfall)} a month. Until that " +
                            "is found — earned or not spent — what is owed grows, whichever debt " +
                            "you pay first, so there is no honest payoff date for those months.",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            HorizontalDivider()

            PickRow("Cheapest", comparison.cheapest, inr, MaterialTheme.colorScheme.primary)
            PickRow("Safest", comparison.safest, inr, Credit)
            PickRow("Balanced", comparison.balanced, inr, Caution)
            TextButton(onClick = onOpenWeights) { Text("Change my weighting") }

            if (comparison.cheapestIsAlsoSafest) {
                Text(
                    "The cheapest plan is also the safest here, so nothing is being traded away.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (comparison.flaggedDebts.isNotEmpty()) {
                HorizontalDivider()
                Text(
                    "Interest flags",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                )
                comparison.flaggedDebts.take(if (expanded) Int.MAX_VALUE else 2).forEach { ratio ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            ratio.debtName,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "${percent(ratio.accruedRatio)} so far · ${percent(ratio.projectedRatio)} to come",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = bandColor(ratio.worstBand),
                        )
                    }
                }
            }

            if (expanded) {
                comparison.cheapest.outcome.plan.firstTarget?.let { first ->
                    HorizontalDivider()
                    Text(
                        "Clear ${first.name} first (${first.owner.label}).",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "Gone by ${monthText(first.month)}, and its payment then rolls into the next one.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                val order = comparison.cheapest.outcome.plan.cleared
                if (order.size > 1) {
                    Text("Order", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    order.forEachIndexed { index, step ->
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

                if (actual != null && actual.isWorthShowing) {
                    HorizontalDivider()
                    Text(
                        "Last month (${monthText(actual.month)}) the app recorded " +
                            "${inr.format(actual.actualIncome)} in and ${inr.format(actual.actualSpending)} " +
                            "spent, against ${inr.format(actual.plannedIncome)} and " +
                            "${inr.format(actual.plannedSpending)} in this plan. If that is the new " +
                            "normal, edit the income.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Less" else "More detail")
                }
                TextButton(onClick = onOpenPlans) { Text("All plans") }
                TextButton(onClick = onOpenCharts) { Text("Charts") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onOpenWhatIf) { Text("What if…") }
                if (comparison.cheapest.outcome.plan.months.isNotEmpty()) {
                    TextButton(onClick = { showTable = true }) { Text("Month by month") }
                }
            }
        }
    }

    if (showTable) {
        MonthByMonthDialog(
            plan = comparison.cheapest.outcome.plan,
            debtNames = comparison.debtNames,
            inr = inr,
            onDismiss = { showTable = false },
        )
    }
}

/** One of the three recommendations: what it is, what it costs, and why it was picked. */
@Composable
private fun PickRow(
    label: String,
    pick: PlanPick,
    inr: NumberFormat,
    accent: Color,
) {
    val outcome = pick.outcome
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "$label · ${outcome.strategy.label}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = accent,
                modifier = Modifier.weight(1f),
            )
            Text(
                inr.format(outcome.totalCost),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            outcome.debtFreeMonth?.let { "Debt-free by ${monthText(it)}." }
                ?: "Does not clear at this surplus.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            pick.reason,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Every month of a plan: what came in, what was left over, which debt the spare money went to,
 * and what is still owed on each at the end of it.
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
        title = { Text("Month by month · ${plan.strategy.label}") },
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
                                "Extra ${inr.format(month.extraToTarget)} → ${month.targetDebtName}" +
                                    if (month.prepaymentCharged > BigDecimal.ZERO) {
                                        " (plus ${inr.format(month.prepaymentCharged)} charged for paying early)"
                                    } else {
                                        ""
                                    },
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
                        if (month.penaltyDebtCount > 0) {
                            Text(
                                "Late fee ${inr.format(month.penaltyCharged)} on " +
                                    "${month.penaltyDebtCount} ${if (month.penaltyDebtCount == 1) "debt" else "debts"}.",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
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

/** How many months the table draws at once. Not a limit on how long a plan may be. */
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

private fun percent(ratio: Double): String = String.format(Locale.US, "%.0f%%", ratio * 100.0)

@Composable
private fun bandColor(band: RatioBand): Color = when (band) {
    RatioBand.OK -> MaterialTheme.colorScheme.onSurfaceVariant
    RatioBand.AMBER -> Caution
    RatioBand.RED -> MaterialTheme.colorScheme.error
}

private fun monthsPhrase(months: Int): String = when {
    months <= 1 -> "a month"
    months < 12 -> "$months months"
    months % 12 == 0 -> "${months / 12} ${if (months / 12 == 1) "year" else "years"}"
    else -> "${months / 12}y ${months % 12}m"
}

/**
 * Every ordering side by side, including the do-nothing baseline.
 *
 * The picks above answer "which one"; this answers "what else was considered, and by how much
 * did it lose". A recommendation nobody can check is just an assertion.
 */
@Composable
private fun AllPlansDialog(
    comparison: DebtPlanComparison,
    inr: NumberFormat,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("All plans") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val baseline = comparison.baseline
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        baseline.strategy.label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        baseline.strategy.idea,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        baseline.monthsToDebtFree?.let { "Clears in ${monthsPhrase(it)}." }
                            ?: "Never clears the debts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    HorizontalDivider()
                }

                comparison.plans.forEach { outcome ->
                    val tags = buildList {
                        if (outcome.strategy == comparison.cheapest.outcome.strategy) add("cheapest")
                        if (outcome.strategy == comparison.safest.outcome.strategy) add("safest")
                        if (outcome.strategy == comparison.balanced.outcome.strategy) add("balanced")
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                outcome.strategy.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            if (tags.isNotEmpty()) {
                                Text(
                                    tags.joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        Text(
                            outcome.strategy.idea,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Costs in total", style = MaterialTheme.typography.bodySmall)
                            Text(
                                inr.format(outcome.totalCost),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Debt-free", style = MaterialTheme.typography.bodySmall)
                            Text(
                                outcome.debtFreeMonth?.let { monthText(it) } ?: "never",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Tightest month leaves", style = MaterialTheme.typography.bodySmall)
                            Text(
                                inr.format(outcome.plan.worstMonthCashLeft),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (outcome.plan.worstMonthCashLeft < BigDecimal.ZERO) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    Credit
                                },
                            )
                        }
                        if (outcome.plan.penaltyMonths > 0) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Months exposed to a late fee", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    outcome.plan.penaltyMonths.toString(),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        if (outcome.plan.totalPrepaymentCharges > BigDecimal.ZERO) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Charged for paying early", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    inr.format(outcome.plan.totalPrepaymentCharges),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Caution,
                                )
                            }
                        }
                        Text(
                            if (outcome.savedVsBaseline >= BigDecimal.ZERO) {
                                "Saves ${inr.format(outcome.savedVsBaseline)} against minimums only, over the same months."
                            } else {
                                "Costs ${inr.format(outcome.savedVsBaseline.abs())} more than minimums only, over the same months."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * The what-if panel: what would change if more money turned up, or less.
 *
 * Every plan is re-simulated as the sliders move, so the answer is the real one rather than an
 * estimate. The scenario is never saved — it is a question being asked, not a fact about the
 * user's life, and storing it would quietly turn "what if I got a bonus" into "I get a bonus".
 */
@Composable
private fun WhatIfDialog(
    comparison: DebtPlanComparison,
    current: WhatIf,
    inr: NumberFormat,
    onChange: (WhatIf) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    // A lump sum worth asking about is sized against what is actually owed, not a fixed cap.
    val lumpCeiling = remember(comparison.totalOwed) {
        comparison.totalOwed
            .divide(BigDecimal(2), 0, java.math.RoundingMode.CEILING)
            .toFloat()
            .coerceIn(50_000f, 1_000_000f)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("What if…") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Nothing here is saved. It only changes what the plans are compared against " +
                        "while this panel is open.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text(
                    "Extra every month: ${inr.format(current.extraMonthly)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                )
                Slider(
                    value = current.extraMonthly.toFloat(),
                    onValueChange = { onChange(current.copy(extraMonthly = it.toBigDecimalRounded(500))) },
                    valueRange = 0f..30_000f,
                    steps = 59,
                )

                Text(
                    "One-off, such as a bonus: ${inr.format(current.lumpSum)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                )
                Slider(
                    value = current.lumpSum.toFloat().coerceAtMost(lumpCeiling),
                    onValueChange = { onChange(current.copy(lumpSum = it.toBigDecimalRounded(5_000))) },
                    valueRange = 0f..lumpCeiling,
                    steps = 19,
                )
                if (current.lumpSum > BigDecimal.ZERO) {
                    Text(
                        "Lands in ${monthText(comparison.cheapest.outcome.plan.months.firstOrNull()?.month ?: YearMonth.now())}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = current.incomeScale < 1.0,
                        onCheckedChange = { onChange(current.copy(incomeScale = if (it) 0.8 else 1.0)) },
                    )
                    Text("  Income down 20%", style = MaterialTheme.typography.bodyMedium)
                }

                HorizontalDivider()

                Text(
                    "Which plans still work",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (!comparison.isFullyAffordable) {
                    Text(
                        "Not enough to cover the interest in " +
                            comparison.unaffordablePhases.joinToString(", ") { it.label } +
                            ", so nothing clears during those months.",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                comparison.plans.forEach { outcome ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            outcome.strategy.label,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            outcome.debtFreeMonth?.let { monthText(it) } ?: "does not clear",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = if (outcome.debtFreeMonth == null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                Credit
                            },
                        )
                    }
                }

                HorizontalDivider()
                Text(
                    "Cheapest under this scenario: ${comparison.cheapest.outcome.strategy.label}, " +
                        "${inr.format(comparison.cheapest.outcome.totalCost)} in total.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = {
            TextButton(onClick = onReset, enabled = current.isActive) { Text("Reset") }
        },
    )
}

/** Slider positions snapped to a round rupee figure, because ₹4,837 a month is not a plan. */
private fun Float.toBigDecimalRounded(step: Int): BigDecimal =
    BigDecimal((this / step).toInt().toLong() * step.toLong())


/**
 * Her exam expenses, as a section of her own tab rather than instead of it.
 *
 * Before this the Sister tab showed these and nothing else, so a debt entered against her was
 * invisible: it counted towards the family total at the top and appeared on no tab. She can
 * have both, so both are here.
 */
private fun LazyListScope.sisterExpenseSection(
    state: FamilyUiState,
    inr: NumberFormat,
    dateFormatter: DateTimeFormatter,
    onAdd: () -> Unit,
    onRemove: (SisterExpenseEntity) -> Unit,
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
                        Button(onClick = { onAdd() }) { Text("+ Add Expense") }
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
                            TextButton(onClick = { onRemove(exp) }) {
                                Text("Remove", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
}
/**
 * What the recommended plan means for one person.
 *
 * The plan is worked out across the whole family, so a tab that showed only what someone owes
 * would answer half the question. This answers the other half: what comes out each month for
 * their debts, which of them the plan clears and when, how much of the interest bill is theirs,
 * and whether any of their debts is flagged.
 */
@Composable
private fun PersonPlanCard(
    holder: DebtHolder,
    summary: HolderDebtSummary?,
    comparison: DebtPlanComparison,
    inr: NumberFormat,
) {
    val owner = holder.toOwner()
    val plan = comparison.cheapest.outcome.plan
    val theirs = plan.cleared.filter { it.owner == owner }
    val theirInterest = plan.interestByOwner[owner] ?: BigDecimal.ZERO
    val theirIds = comparison.debtOwners.filterValues { it == owner }.keys
    val theirFlags = comparison.flaggedDebts.filter { it.debtId in theirIds }
    val stillOwed = (summary?.totalPayableNow ?: BigDecimal.ZERO)

    if (stillOwed <= BigDecimal.ZERO && theirs.isEmpty()) return

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Under the ${comparison.cheapest.outcome.strategy.label.lowercase()} plan",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Goes out each month", style = MaterialTheme.typography.bodySmall)
                Text(
                    inr.format(summary?.monthlyPayment ?: BigDecimal.ZERO),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Interest paid on these debts", style = MaterialTheme.typography.bodySmall)
                Text(
                    inr.format(theirInterest),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (theirs.isEmpty()) {
                Text(
                    "None of ${holder.displayName}'s debts clear inside the plan at this surplus.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                HorizontalDivider()
                theirs.forEach { step ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            step.name,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "clear by ${monthText(step.month)}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = Credit,
                        )
                    }
                }
            }

            if (theirFlags.isNotEmpty()) {
                HorizontalDivider()
                theirFlags.forEach { ratio ->
                    Text(
                        "${ratio.debtName}: ${percent(ratio.accruedRatio)} of what was borrowed has " +
                            "already gone on interest, ${percent(ratio.projectedRatio)} more to come " +
                            "on minimums only.",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = bandColor(ratio.worstBand),
                    )
                }
            }
        }
    }
}

/**
 * The sliders behind the balanced plan.
 *
 * Two of these factors — how patient the lender is, and whose debt it is — have nothing to do
 * with money, and that is deliberate: paying a relative back sooner can matter more than the
 * arithmetic says it should. Which is exactly why the result is labelled as a weighting and not
 * as an answer. A number on a screen reads as a fact whether or not it is one.
 */
@Composable
private fun WeightsDialog(
    weights: PlanWeights,
    onChange: (String, Double) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("My weighting") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "This plan orders your debts by what you say matters. It is your judgement, " +
                        "not a mathematical optimum — the cheapest and safest plans above are the " +
                        "ones that answer those questions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PlanWeights.sliders(weights).forEach { slider ->
                    Text(
                        "${slider.label}: ${weightWord(slider.value)}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Slider(
                        value = slider.value.toFloat(),
                        onValueChange = { onChange(slider.label, it.toDouble()) },
                        valueRange = 0f..2f,
                        steps = 7,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = onReset) { Text("Reset") } },
    )
}

/** Weights in words, because "0.75" tells nobody how much it counts. */
private fun weightWord(value: Double): String = when {
    value < 0.15 -> "ignore"
    value < 0.5 -> "a little"
    value < 0.9 -> "somewhat"
    value < 1.3 -> "a lot"
    else -> "above all else"
}

/** The family-wide total, at the top of whichever person's tab is open. */
@Composable
private fun FamilyTotalCard(state: FamilyUiState, inr: NumberFormat) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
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
            ExtraMoneyTotals(
                totals = state.extraMoney
                    .groupBy { it.type }
                    .mapValues { (_, rows) ->
                        rows.fold(BigDecimal.ZERO) { sum, row -> sum + row.amount }
                    },
                inr = inr,
            )
        }
    }
}

/**
 * Closes a debt for what was actually paid to close it.
 *
 * Pre-filled with what is owed today, because that is usually the figure — but editable, because
 * a settled debt is very often settled for less, and that difference is the single most useful
 * thing to record. Marking it settled without a figure threw that away.
 */
@Composable
private fun SettleDebtDialog(
    debt: FamilyDebtEntity,
    inr: NumberFormat,
    onDismiss: () -> Unit,
    onConfirm: (BigDecimal) -> Unit,
) {
    val owed = remember(debt.id) { debt.evaluateAsOf(LocalDate.now()).totalPayableToday }
    var amountText by remember(debt.id) { mutableStateOf(owed.toPlainString()) }
    val amount = amountText.trim().toBigDecimalOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settle up: ${debt.lenderName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Owed today: ${inr.format(owed)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount you actually paid (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val difference = amount?.let { owed - it }
                when {
                    difference == null -> Unit
                    difference > BigDecimal.ZERO -> Text(
                        "${inr.format(difference)} written off. The debt closes at zero either way.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Credit,
                    )
                    difference < BigDecimal.ZERO -> Text(
                        "${inr.format(difference.negate())} more than was owed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Caution,
                    )
                    else -> Text(
                        "Paid in full.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Credit,
                    )
                }
                Text(
                    "This closes the debt and writes the figure into its notes. It stops counting " +
                        "towards the plan, the family total and your net worth.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = amount != null && amount >= BigDecimal.ZERO,
                onClick = { amount?.let(onConfirm) },
            ) { Text("Settle") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * The whole picture on one card: every live debt as a bar, principal against interest.
 *
 * The bars are drawn from today's valuations, so they lengthen as interest accrues and shorten
 * the moment a payment or a settlement is recorded. A debt whose blue segment never moves while
 * its orange one keeps growing is an interest-only loan, and that is the shape worth seeing.
 */
@Composable
private fun EveryoneOverviewCard(state: FamilyUiState, inr: NumberFormat) {
    val stacks = remember(state.holderSummaries) {
        state.holderSummaries.flatMap { summary ->
            summary.debts.map { row ->
                DebtStack(
                    lenderName = row.debt.lenderName,
                    owner = summary.holder.displayName,
                    principal = row.valuation.remainingPrincipal.toDouble(),
                    interest = row.valuation.accruedInterest.toDouble(),
                    annualRatePercent = row.debt.annualRatePercent(),
                    settled = row.debt.isSettled,
                )
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Every debt, biggest first",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            DebtStackChart(stacks = stacks, valueLabel = { inr.format(it) })
        }
    }
}

/** A debt on the overview: compact, with its owner, rate and a flag if the EMI will not do. */
@Composable
private fun OverviewDebtRow(
    row: EvaluatedDebt,
    emiFlagged: Boolean,
    inr: NumberFormat,
) {
    val debt = row.debt
    val notMine = !debt.isMine()
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (notMine) {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    debt.lenderName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    inr.format(row.valuation.totalPayableToday),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                "${inr.format(row.valuation.remainingPrincipal)} borrowed + " +
                    "${inr.format(row.valuation.accruedInterest)} interest · " +
                    "${annualRateText(debt.annualRatePercent())} a year",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (notMine) {
                Text(
                    "Repaid by someone else",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (debt.pinned) {
                Text(
                    "Pinned — paid first",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Caution,
                )
            }
            if (emiFlagged) {
                Text(
                    "This EMI will not clear the loan in its tenure",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
