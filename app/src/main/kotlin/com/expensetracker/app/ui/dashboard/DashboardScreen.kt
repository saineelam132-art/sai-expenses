package com.expensetracker.app.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.expensetracker.app.data.db.AccountEntity
import com.expensetracker.app.data.db.TransactionEntity
import com.expensetracker.app.data.db.sectorLabel
import com.expensetracker.app.ui.AppViewModelFactory
import com.expensetracker.core.model.Category
import com.expensetracker.core.model.TransactionKind
import com.expensetracker.core.model.TransactionType
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun DashboardScreen(
    factory: AppViewModelFactory,
    onOpenNeedsReview: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenTransactions: () -> Unit,
    onOpenPeople: () -> Unit,
    onOpenAccounts: () -> Unit,
) {
    val viewModel: DashboardViewModel = viewModel(factory = factory)
    val state by viewModel.uiState.collectAsState()
    val inr = remember { NumberFormat.getCurrencyInstance(Locale("en", "IN")) }
    val monthFormatter = remember { DateTimeFormatter.ofPattern("MMMM yyyy") }
    val dayFormatter = remember { DateTimeFormatter.ofPattern("dd MMM, hh:mm a") }

    var manualEntryMode by remember { mutableStateOf<Boolean?>(null) } // false = Expense, true = Income/Credit
    var showCalendar by remember { mutableStateOf(true) }
    var showYearSnapshot by remember { mutableStateOf(false) }
    var selectedSector by remember { mutableStateOf<String?>(null) }
    val customCategories = remember { mutableStateListOf<String>() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (!state.setupDone) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Finish setting up banks & contacts",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = onOpenSetup) { Text("Set up") }
                    }
                }
            }
        }

        // 1. Month-to-Month Selector & Snapshot Header
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { viewModel.previousMonth() }) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous month")
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                state.selectedMonth.format(monthFormatter),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "Monthly Financial Snapshot",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { viewModel.nextMonth() }) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next month")
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SnapshotMetricBox(
                            label = "Incoming",
                            value = inr.format(state.totalIncome),
                            accent = Color(0xFF1B7A43),
                            modifier = Modifier.weight(1f),
                        )
                        SnapshotMetricBox(
                            label = "Expenses",
                            value = inr.format(state.totalSpent),
                            accent = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SnapshotMetricBox(
                            label = "Investments",
                            value = inr.format(state.totalInvested),
                            accent = Color(0xFF285EA8),
                            modifier = Modifier.weight(1f),
                        )
                        SnapshotMetricBox(
                            label = if (state.netSurplus >= BigDecimal.ZERO) "Net Left" else "Net Deficit",
                            value = inr.format(state.netSurplus),
                            accent = if (state.netSurplus >= BigDecimal.ZERO) Color(0xFF1B7A43) else MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = showCalendar,
                            onClick = { showCalendar = !showCalendar },
                            label = { Text(if (showCalendar) "Hide Calendar" else "Day Calendar") },
                            leadingIcon = {
                                Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                        )
                        FilterChip(
                            selected = showYearSnapshot,
                            onClick = { showYearSnapshot = !showYearSnapshot },
                            label = { Text("${state.selectedMonth.year} Months") },
                        )
                    }
                }
            }
        }

        // 2. Year-Wide Month-to-Month Comparison Grid
        if (showYearSnapshot) {
            item {
                YearMonthsCard(
                    year = state.selectedMonth.year,
                    selectedMonth = state.selectedMonth,
                    snapshots = state.yearlyMonthlySnapshots,
                    inr = inr,
                    onSelectMonth = {
                        viewModel.selectMonth(it)
                        showYearSnapshot = false
                    },
                )
            }
        }

        // 3. Interactive Month Calendar
        if (showCalendar) {
            item {
                MonthCalendarCard(
                    yearMonth = state.selectedMonth,
                    selectedDay = state.selectedDay,
                    dailyMap = state.dailyMap,
                    inr = inr,
                    onSelectDay = { viewModel.selectDay(it) },
                )
            }
        }

        // Selected Day Transactions Drill-down
        if (state.selectedDay != null) {
            item {
                val day = state.selectedDay!!
                val activity = state.dailyMap[day]
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                day.format(DateTimeFormatter.ofPattern("EEEE, dd MMM yyyy")),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            TextButton(onClick = { viewModel.selectDay(null) }) { Text("Close") }
                        }
                        if (activity == null || activity.transactions.isEmpty()) {
                            Text("No transactions recorded on this day.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text(
                                "Spent: ${inr.format(activity.spent)}  •  Incoming: ${inr.format(activity.income)}  •  Invested: ${inr.format(activity.invested)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            activity.transactions.forEach { tx ->
                                CompactTransactionLine(tx = tx, inr = inr, dayFormatter = dayFormatter)
                            }
                        }
                    }
                }
            }
        }

        // 4. Quick Action Bar: Log Expense, Log Income/Credit
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { manualEntryMode = false },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Expense")
                }
                FilledTonalGreenButton(
                    onClick = { manualEntryMode = true },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (state.needsReviewCount > 0) {
            item {
                Card(
                    onClick = onOpenNeedsReview,
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${state.needsReviewCount} transactions need review",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "Review →",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        // 5. Bank & Cash Account Balances
        if (state.accountBalances.isNotEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Accounts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            TextButton(onClick = onOpenAccounts) { Text("Manage") }
                        }
                        state.accountBalances.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(item.account.bankLabel, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    inr.format(item.balance),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 6. Monthly Sector Spending Breakdown
        if (state.sectorBreakdown.isNotEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Where Your Money Went (${state.selectedMonth.format(DateTimeFormatter.ofPattern("MMM"))})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "Tap to view",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        state.sectorBreakdown.forEach { sector ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { selectedSector = sector.sector }
                                    .padding(vertical = 4.dp, horizontal = 2.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        sector.sector,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        "${inr.format(sector.total)} (${(sector.share * 100).toInt()}%) ›",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { sector.share },
                                    modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape),
                                )
                            }
                        }
                    }
                }
            }
        }

        // 7. Recent Transactions in Selected Month
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Transactions (${state.selectedMonth.format(DateTimeFormatter.ofPattern("MMM yyyy"))})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Row {
                    TextButton(onClick = onOpenPeople) { Text("Friends") }
                    TextButton(onClick = onOpenTransactions) { Text("See all") }
                }
            }
        }

        if (state.recentTransactions.isEmpty()) {
            item {
                Text(
                    "No transactions recorded for ${state.selectedMonth.format(monthFormatter)}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(state.recentTransactions, key = { it.id }) { tx ->
                Card(shape = RoundedCornerShape(14.dp)) {
                    CompactTransactionLine(
                        tx = tx,
                        inr = inr,
                        dayFormatter = dayFormatter,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }
    }

    // Category Transactions Drill-down Dialog
    selectedSector?.let { sectorName ->
        val categoryTransactions = remember(sectorName, state.dailyMap) {
            state.dailyMap.values
                .flatMap { it.transactions }
                .filter { tx ->
                    tx.kind == TransactionKind.EXPENSE &&
                        tx.sectorLabel.equals(sectorName, ignoreCase = true)
                }
                .sortedByDescending { it.transactionDateTime }
        }
        val sectorTotal = categoryTransactions.fold(BigDecimal.ZERO) { acc, tx ->
            acc + (tx.amount ?: BigDecimal.ZERO)
        }
        CategoryTransactionsDialog(
            categoryName = sectorName,
            monthLabel = state.selectedMonth.format(monthFormatter),
            total = sectorTotal,
            transactions = categoryTransactions,
            inr = inr,
            dayFormatter = dayFormatter,
            onDismiss = { selectedSector = null },
        )
    }

    manualEntryMode?.let { isCredit ->
        ManualEntryDialog(
            initialIsCredit = isCredit,
            accounts = state.accountBalances.map { it.account },
            defaultDate = state.selectedDay ?: LocalDate.now(),
            customCategories = customCategories,
            onAddCustomCategory = { newName ->
                val trimmed = newName.trim()
                if (trimmed.isNotEmpty() && customCategories.none { it.equals(trimmed, ignoreCase = true) }) {
                    customCategories.add(trimmed)
                }
            },
            onDismiss = { manualEntryMode = null },
            onConfirm = { amount, credit, merchant, category, customCategoryName, accountId, notes, date ->
                viewModel.addManualEntry(amount, credit, merchant, category, accountId, notes, date)
                if (!credit && customCategoryName != null) {
                    // If your DashboardViewModel supports persisting custom categories, wire it there too.
                    viewModel.addManualEntry(
                        amount = BigDecimal.ZERO,
                        isCredit = false,
                        merchant = "",
                        category = Category.UNCATEGORIZED,
                        accountId = null,
                        notes = null,
                        date = date,
                    )
                }
                manualEntryMode = null
            },
        )
    }
}

@Composable
private fun CategoryTransactionsDialog(
    categoryName: String,
    monthLabel: String,
    total: BigDecimal,
    transactions: List<TransactionEntity>,
    inr: NumberFormat,
    dayFormatter: DateTimeFormatter,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(categoryName, fontWeight = FontWeight.Bold)
                Text(
                    "$monthLabel • ${transactions.size} txn${if (transactions.size == 1) "" else "s"} • ${inr.format(total)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            if (transactions.isEmpty()) {
                Text(
                    "No transactions found for $categoryName in $monthLabel.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(transactions, key = { it.id }) { tx ->
                        Column {
                            CompactTransactionLine(
                                tx = tx,
                                inr = inr,
                                dayFormatter = dayFormatter,
                                modifier = Modifier.padding(vertical = 4.dp),
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun FilledTonalGreenButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFF1B7A43),
            contentColor = Color.White,
        ),
    ) {
        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text("Income / Credit")
    }
}

@Composable
private fun SnapshotMetricBox(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = accent.copy(alpha = 0.08f),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(2.dp))
            Text(
                value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun YearMonthsCard(
    year: Int,
    selectedMonth: YearMonth,
    snapshots: List<MonthlyOverview>,
    inr: NumberFormat,
    onSelectMonth: (YearMonth) -> Unit,
) {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "$year Month-by-Month Overview (Tap a month)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            snapshots.chunked(3).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowItems.forEach { snap ->
                        val isSelected = snap.yearMonth == selectedMonth
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectMonth(snap.yearMonth) }
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    shape = RoundedCornerShape(10.dp),
                                ),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f) else MaterialTheme.colorScheme.surface,
                        ) {
                            Column(Modifier.padding(8.dp)) {
                                Text(
                                    snap.yearMonth.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    "Out: ${inr.format(snap.totalSpent)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "Inv: ${inr.format(snap.totalInvested)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF285EA8),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthCalendarCard(
    yearMonth: YearMonth,
    selectedDay: LocalDate?,
    dailyMap: Map<LocalDate, DailyActivity>,
    inr: NumberFormat,
    onSelectDay: (LocalDate) -> Unit,
) {
    val firstDay = yearMonth.atDay(1)
    val startOffset = (firstDay.dayOfWeek.value - DayOfWeek.MONDAY.value + 7) % 7
    val totalDays = yearMonth.lengthOfMonth()
    val cells = buildList<LocalDate?> {
        repeat(startOffset) { add(null) }
        for (d in 1..totalDays) add(yearMonth.atDay(d))
        while (size % 7 != 0) add(null)
    }

    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth()) {
                listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { dow ->
                    Text(
                        dow,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            cells.chunked(7).forEach { week ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    week.forEach { date ->
                        if (date == null) {
                            Box(Modifier.weight(1f).aspectRatio(1f))
                        } else {
                            val activity = dailyMap[date]
                            val isSelected = date == selectedDay
                            val isToday = date == LocalDate.now()
                            val hasSpend = (activity?.spent ?: BigDecimal.ZERO) > BigDecimal.ZERO
                            val hasCredit = (activity?.income ?: BigDecimal.ZERO) > BigDecimal.ZERO
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onSelectDay(date) }
                                    .border(
                                        width = if (isSelected || isToday) 1.5.dp else 0.5.dp,
                                        color = when {
                                            isSelected -> MaterialTheme.colorScheme.primary
                                            isToday -> Color(0xFF1B7A43)
                                            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                    ),
                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent,
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxSize().padding(2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        date.dayOfMonth.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Normal,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        if (hasSpend) {
                                            Box(
                                                Modifier
                                                    .size(5.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary),
                                            )
                                        }
                                        if (hasCredit) {
                                            Box(
                                                Modifier
                                                    .size(5.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF1B7A43)),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactTransactionLine(
    tx: TransactionEntity,
    inr: NumberFormat,
    dayFormatter: DateTimeFormatter,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                tx.merchant ?: "Unknown",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${if (tx.kind == TransactionKind.EXPENSE) tx.sectorLabel else tx.kind.displayName} • ${tx.transactionDateTime.format(dayFormatter)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = (if (tx.type == TransactionType.CREDIT) "+ " else "- ") + (tx.amount?.let { inr.format(it) } ?: "—"),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = if (tx.type == TransactionType.CREDIT) Color(0xFF1B7A43) else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ManualEntryDialog(
    initialIsCredit: Boolean,
    accounts: List<AccountEntity>,
    defaultDate: LocalDate,
    customCategories: List<String>,
    onAddCustomCategory: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (BigDecimal, Boolean, String, Category, String?, String?, String?, LocalDate) -> Unit,
) {
    var isCredit by remember { mutableStateOf(initialIsCredit) }
    var amountText by remember { mutableStateOf("") }
    var merchant by remember { mutableStateOf("") }
    var selectedCategory by remember {
        mutableStateOf(
            Category.entries.firstOrNull { it != Category.UNCATEGORIZED } ?: Category.UNCATEGORIZED,
        )
    }
    var selectedCustomCategory by remember { mutableStateOf<String?>(null) }
    var showAddCategoryDialog by remember { mutableStateOf(false) }
    var newCategoryText by remember { mutableStateOf("") }

    var selectedAccountId by remember { mutableStateOf<String?>(accounts.firstOrNull()?.id) }
    var notes by remember { mutableStateOf("") }
    var selectedDate by remember { mutableStateOf(defaultDate) }
    var showDatePicker by remember { mutableStateOf(false) }

    val displayDateFormatter = remember { DateTimeFormatter.ofPattern("dd MMM yyyy") }
    val parsedAmount = amountText.trim().toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }

    if (showDatePicker) {
        val initialMillis = selectedDate
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val millis = datePickerState.selectedDateMillis
                        if (millis != null) {
                            selectedDate = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                        }
                        showDatePicker = false
                    },
                ) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("Cancel") }
            },
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showAddCategoryDialog) {
        AlertDialog(
            onDismissRequest = { showAddCategoryDialog = false },
            title = { Text("Add Category") },
            text = {
                OutlinedTextField(
                    value = newCategoryText,
                    onValueChange = { newCategoryText = it },
                    label = { Text("Category name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = newCategoryText.trim()
                        if (trimmed.isNotEmpty()) {
                            onAddCustomCategory(trimmed)
                            selectedCustomCategory = trimmed
                            newCategoryText = ""
                            showAddCategoryDialog = false
                        }
                    },
                    enabled = newCategoryText.isNotBlank(),
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showAddCategoryDialog = false }) { Text("Cancel") }
            },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isCredit) "Log Income / Credit" else "Log Expense") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !isCredit,
                        onClick = { isCredit = false },
                        label = { Text("Expense (-)") },
                    )
                    FilterChip(
                        selected = isCredit,
                        onClick = { isCredit = true },
                        label = { Text("Income / Credit (+)") },
                    )
                }

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = merchant,
                    onValueChange = { merchant = it },
                    label = { Text(if (isCredit) "From whom / Source" else "Paid to / Description") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedButton(
                    onClick = { showDatePicker = true },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Date: ${selectedDate.format(displayDateFormatter)}")
                }

                if (accounts.isNotEmpty()) {
                    Text("Account", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = selectedAccountId == null,
                            onClick = { selectedAccountId = null },
                            label = { Text("Cash / None") },
                        )
                        accounts.take(3).forEach { acc ->
                            FilterChip(
                                selected = selectedAccountId == acc.id,
                                onClick = { selectedAccountId = acc.id },
                                label = { Text(acc.bankLabel) },
                            )
                        }
                    }
                }

                if (!isCredit) {
                    Text("Category", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Category.entries.filter { it != Category.UNCATEGORIZED }.forEach { cat ->
                            FilterChip(
                                selected = selectedCustomCategory == null && selectedCategory == cat,
                                onClick = {
                                    selectedCustomCategory = null
                                    selectedCategory = cat
                                },
                                label = { Text(cat.displayName) },
                            )
                        }
                        customCategories.forEach { customName ->
                            FilterChip(
                                selected = selectedCustomCategory == customName,
                                onClick = { selectedCustomCategory = customName },
                                label = { Text(customName) },
                            )
                        }
                        FilterChip(
                            selected = false,
                            onClick = { showAddCategoryDialog = true },
                            label = { Text("+ Add Category") },
                            leadingIcon = {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                        )
                    }
                }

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
                    if (parsedAmount != null) {
                        onConfirm(
                            parsedAmount,
                            isCredit,
                            merchant,
                            selectedCategory,
                            selectedCustomCategory,
                            selectedAccountId,
                            notes,
                            selectedDate,
                        )
                    }
                },
                enabled = parsedAmount != null,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}