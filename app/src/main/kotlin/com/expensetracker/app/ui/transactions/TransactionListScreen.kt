package com.expensetracker.app.ui.transactions

import android.Manifest
import android.app.TimePickerDialog
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.expensetracker.app.accounting.SLICE_LEDGER_ACCOUNT_ID
import com.expensetracker.app.data.GroupSplitParticipant
import com.expensetracker.app.data.db.ContactEntity
import com.expensetracker.app.data.db.LedgerAccountEntity
import com.expensetracker.app.data.db.TransactionEntity
import com.expensetracker.app.data.db.sectorLabel
import com.expensetracker.app.notify.FriendReminderScheduler
import com.expensetracker.app.ui.AppViewModelFactory
import com.expensetracker.app.ui.components.ReceiptCard
import com.expensetracker.app.ui.components.ReceiptPerforation
import com.expensetracker.app.ui.theme.Credit
import com.expensetracker.core.model.Category
import com.expensetracker.core.model.TransactionKind
import com.expensetracker.core.model.TransactionType
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun TransactionListScreen(
    factory: AppViewModelFactory,
    initialTransactionId: Long? = null,
    /** Deep-linked straight from the notification's Split action: opens the split dialog on the
     * named transaction rather than the ordinary edit sheet. */
    openSplit: Boolean = false,
) {
    val context = LocalContext.current
    val inr = remember { NumberFormat.getCurrencyInstance(Locale("en", "IN")) }
    val viewModel: TransactionListViewModel = viewModel(factory = factory)
    val allItems = viewModel.allTransactions.collectAsLazyPagingItems()
    val reviewItems = viewModel.needsReview.collectAsLazyPagingItems()
    val ignoredItems = viewModel.ignoredTransactions.collectAsLazyPagingItems()
    val totalCount by viewModel.totalCount.collectAsState()
    val needsReviewCount by viewModel.needsReviewCount.collectAsState()
    val ignoredCount by viewModel.ignoredCount.collectAsState()
    val contacts by viewModel.contacts.collectAsState()
    val loans by viewModel.loans.collectAsState()
    val customCategories by viewModel.customCategories.collectAsState()

    var tab by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<TransactionEntity?>(null) }
    var editingKind by remember { mutableStateOf<TransactionEntity?>(null) }
    var editingNote by remember { mutableStateOf<TransactionEntity?>(null) }
    var splittingTx by remember { mutableStateOf<TransactionEntity?>(null) }

    val deepLinked by viewModel.deepLinkedTransaction.collectAsState()
    LaunchedEffect(initialTransactionId) {
        if (initialTransactionId != null) viewModel.loadDeepLinkedTransaction(initialTransactionId)
    }
    LaunchedEffect(deepLinked) {
        deepLinked?.let {
            if (openSplit) splittingTx = it else editing = it
            viewModel.clearDeepLinkedTransaction()
        }
    }

    Column(Modifier.fillMaxWidth()) {
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("All ($totalCount)") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Review ($needsReviewCount)") })
            Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Ignored ($ignoredCount)") })
        }

        when (tab) {
            0 -> PagedTransactionList(
                items = allItems,
                onSelectCategory = { editing = it },
                onSelectKind = { editingKind = it },
                onSelectNote = { editingNote = it },
                onSplit = { splittingTx = it },
                onIgnore = { viewModel.ignoreTransaction(it, context) },
                onCancelReminder = { viewModel.clearReminder(it, context) },
            )
            1 -> PagedReviewList(
                items = reviewItems,
                reviewCount = needsReviewCount,
                onSelfTransfer = {
                    viewModel.setKindWithReminder(it, TransactionKind.SELF_TRANSFER, null, null, null, context)
                },
                onIncome = {
                    viewModel.setKindWithReminder(it, TransactionKind.INCOME, null, null, null, context)
                },
                onIgnore = { viewModel.ignoreTransaction(it, context) },
                onTagCategory = { editing = it },
                onSplit = { splittingTx = it },
            )
            else -> PagedIgnoredList(
                items = ignoredItems,
                onRestore = { viewModel.restoreIgnoredTransaction(it) },
            )
        }
    }

    splittingTx?.let { tx ->
        GroupSplitDialog(
            transaction = tx,
            existingContacts = contacts,
            onDismiss = { splittingTx = null },
            onConfirm = { myShare, participants ->
                viewModel.splitTransaction(tx, myShare, participants)
                splittingTx = null
            },
        )
    }

    editing?.let { transaction ->
        CategoryPickerDialog(
            transaction = transaction,
            customCategories = customCategories,
            onDismiss = { editing = null },
            onConfirm = { category ->
                viewModel.correctCategory(transaction, category)
                editing = null
            },
            onConfirmCustom = { name ->
                viewModel.setCustomCategory(transaction, name)
                editing = null
            },
        )
    }

    editingKind?.let { transaction ->
        KindPickerDialog(
            transaction = transaction,
            contacts = contacts,
            loans = loans,
            onDismiss = { editingKind = null },
            onConfirm = { kind, contactId, loanId, reminderAt ->
                val isReminderKind = kind == TransactionKind.LENT || kind == TransactionKind.BORROWED
                val reminderMillis = if (isReminderKind) {
                    reminderAt?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
                } else {
                    null
                }

                viewModel.setKindWithReminder(
                    transaction = transaction,
                    kind = kind,
                    contactId = contactId,
                    loanId = loanId,
                    reminderAtMillis = reminderMillis,
                    context = context,
                )

                if (reminderAt != null && contactId != null && isReminderKind) {
                    val friendName = contacts.firstOrNull { it.id == contactId }?.name ?: "Friend"
                    val amountText = transaction.amount?.let { inr.format(it) } ?: ""
                    FriendReminderScheduler.schedule(
                        context = context,
                        transactionId = transaction.id,
                        kind = kind,
                        contactName = friendName,
                        amountText = amountText,
                        reminderAt = reminderAt,
                    )
                }
                editingKind = null
            },
            onAddContact = { viewModel.addContact(it) },
        )
    }

    editingNote?.let { transaction ->
        NoteEditorDialog(
            transaction = transaction,
            onDismiss = { editingNote = null },
            onConfirm = { note ->
                viewModel.setNote(transaction, note)
                editingNote = null
            },
        )
    }
}

@Composable
private fun PagedTransactionList(
    items: LazyPagingItems<TransactionEntity>,
    onSelectCategory: (TransactionEntity) -> Unit,
    onSelectKind: (TransactionEntity) -> Unit,
    onSelectNote: (TransactionEntity) -> Unit,
    onSplit: (TransactionEntity) -> Unit,
    onIgnore: (TransactionEntity) -> Unit,
    onCancelReminder: (TransactionEntity) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items.itemCount) { index ->
            val transaction = items[index]
            if (transaction != null) {
                TransactionRow(
                    transaction = transaction,
                    onClickCategory = { onSelectCategory(transaction) },
                    onClickKind = { onSelectKind(transaction) },
                    onClickNote = { onSelectNote(transaction) },
                    onSplit = { onSplit(transaction) },
                    onIgnore = { onIgnore(transaction) },
                    onCancelReminder = { onCancelReminder(transaction) },
                )
            }
        }
        if (items.loadState.append is LoadState.Loading) {
            item { Box(Modifier.fillMaxWidth().padding(16.dp)) { CircularProgressIndicator() } }
        }
        if (items.itemCount == 0 && items.loadState.refresh !is LoadState.Loading) {
            item { Text("No active transactions yet.", style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PagedReviewList(
    items: LazyPagingItems<TransactionEntity>,
    reviewCount: Int,
    onSelfTransfer: (TransactionEntity) -> Unit,
    onIncome: (TransactionEntity) -> Unit,
    onIgnore: (TransactionEntity) -> Unit,
    onTagCategory: (TransactionEntity) -> Unit,
    onSplit: (TransactionEntity) -> Unit,
) {
    val inr = remember { NumberFormat.getCurrencyInstance(Locale("en", "IN")) }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("dd MMM, hh:mm a") }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(
                if (reviewCount > 0) "$reviewCount transactions to review" else "All caught up!",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        items(items.itemCount) { index ->
            val transaction = items[index]
            if (transaction != null) {
                ReceiptCard(modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                text = transaction.amount?.let { inr.format(it) } ?: "Amount unknown",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (transaction.type == TransactionType.CREDIT) Credit else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(transaction.transactionDateTime.format(dateFormatter), style = MaterialTheme.typography.bodySmall)
                        }
                        Text(transaction.merchant ?: "Unknown payee", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AssistChip(onClick = { onTagCategory(transaction) }, label = { Text("Tag category") })
                            if (transaction.amount != null && transaction.amount > BigDecimal.ZERO) {
                                AssistChip(onClick = { onSplit(transaction) }, label = { Text("Split") })
                            }
                            AssistChip(onClick = { onSelfTransfer(transaction) }, label = { Text("Self Transfer") })
                            AssistChip(onClick = { onIncome(transaction) }, label = { Text("Income") })
                            AssistChip(onClick = { onIgnore(transaction) }, label = { Text("Ignore") })
                        }
                }
            }
        }
    }
}

@Composable
private fun PagedIgnoredList(
    items: LazyPagingItems<TransactionEntity>,
    onRestore: (TransactionEntity) -> Unit,
) {
    val inr = remember { NumberFormat.getCurrencyInstance(Locale("en", "IN")) }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("dd MMM, hh:mm a") }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items.itemCount) { index ->
            val tx = items[index]
            if (tx != null) {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(tx.merchant ?: "Unknown", fontWeight = FontWeight.SemiBold)
                            Text(
                                "${tx.amount?.let { inr.format(it) } ?: "—"} • ${tx.transactionDateTime.format(dateFormatter)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        TextButton(onClick = { onRestore(tx) }) { Text("Restore") }
                    }
                }
            }
        }
        if (items.itemCount == 0 && items.loadState.refresh !is LoadState.Loading) {
            item { Text("No ignored transactions.", style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransactionRow(
    transaction: TransactionEntity,
    onClickCategory: () -> Unit,
    onClickKind: () -> Unit,
    onClickNote: () -> Unit,
    onSplit: () -> Unit,
    onIgnore: () -> Unit,
    onCancelReminder: () -> Unit,
) {
    val inr = remember { NumberFormat.getCurrencyInstance(Locale("en", "IN")) }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("dd MMM, hh:mm a") }
    // Laid out the way a till receipt is: who it was with at the top, a tear line, then the
    // amount as the figure the eye lands on, then the small print.
    ReceiptCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            transaction.merchant ?: "Unknown payee",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            transaction.transactionDateTime.format(dateFormatter),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        ReceiptPerforation()

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                transaction.sectorLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = (if (transaction.type == TransactionType.CREDIT) "+ " else "- ") +
                    (transaction.amount?.let { inr.format(it) } ?: "Amount unknown"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (transaction.type == TransactionType.CREDIT) Credit else MaterialTheme.colorScheme.onSurface,
            )
        }

        if (!transaction.notes.isNullOrBlank()) {
            Text(
                transaction.notes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AssistChip(onClick = onClickCategory, label = { Text(transaction.sectorLabel) })
                AssistChip(onClick = onClickKind, label = { Text(transaction.kind.displayName) })
                val reminderMillis = transaction.reminderAtMillis
                if (reminderMillis != null) {
                    val reminderLabel = remember(reminderMillis) {
                        val dt = Instant.ofEpochMilli(reminderMillis)
                            .atZone(ZoneId.systemDefault())
                            .toLocalDateTime()
                        "Due ${dt.format(DateTimeFormatter.ofPattern("dd MMM, hh:mm a"))}"
                    }
                    InputChip(
                        selected = true,
                        onClick = onCancelReminder,
                        label = { Text(reminderLabel) },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Cancel reminder",
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                }
                if (transaction.amount != null && transaction.amount > BigDecimal.ZERO) {
                    AssistChip(onClick = onSplit, label = { Text("Split") })
                }
                AssistChip(
                    onClick = onClickNote,
                    label = { Text(if (transaction.notes.isNullOrBlank()) "Note" else "Edit note") },
                )
                AssistChip(onClick = onIgnore, label = { Text("Ignore") })
            }
        }
    }
}

/**
 * Group Split Dialog supporting both SENT (DEBIT) and RECEIVED (CREDIT) transactions,
 * Equal division across N people OR Manual per-person entry, with smart friend autocomplete.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupSplitDialog(
    transaction: TransactionEntity,
    existingContacts: List<ContactEntity>,
    onDismiss: () -> Unit,
    onConfirm: (myShare: BigDecimal, participants: List<GroupSplitParticipant>) -> Unit,
) {
    val totalAmount = transaction.amount ?: BigDecimal.ZERO
    val inr = remember { NumberFormat.getCurrencyInstance(Locale("en", "IN")) }

    var equalSplit by remember { mutableStateOf(true) }
    var totalPeople by remember { mutableIntStateOf(2) }
    var totalPeopleText by remember { mutableStateOf("2") }
    val friendNames = remember { mutableStateListOf("") }
    val friendManualAmounts = remember { mutableStateListOf("") }
    var myManualAmountText by remember { mutableStateOf("") }

    fun resizeFriends(newTotalPeople: Int, syncText: Boolean = true) {
        val targetFriends = (newTotalPeople - 1).coerceAtLeast(1)
        totalPeople = targetFriends + 1
        if (syncText) totalPeopleText = totalPeople.toString()
        while (friendNames.size < targetFriends) {
            friendNames.add("")
            friendManualAmounts.add("")
        }
        while (friendNames.size > targetFriends) {
            friendNames.removeAt(friendNames.lastIndex)
            friendManualAmounts.removeAt(friendManualAmounts.lastIndex)
        }
    }

    val equalEach = if (totalPeople > 0) {
        totalAmount.divide(BigDecimal.valueOf(totalPeople.toLong()), 2, RoundingMode.HALF_UP)
    } else {
        BigDecimal.ZERO
    }

    val computedMyShare: BigDecimal
    val computedFriendShares: List<BigDecimal>
    if (equalSplit) {
        computedFriendShares = List(friendNames.size) { equalEach }
        val friendsSum = computedFriendShares.fold(BigDecimal.ZERO, BigDecimal::add)
        computedMyShare = (totalAmount - friendsSum).coerceAtLeast(BigDecimal.ZERO)
    } else {
        computedFriendShares = friendManualAmounts.map {
            it.trim().toBigDecimalOrNull()?.setScale(2, RoundingMode.HALF_UP) ?: BigDecimal.ZERO
        }
        computedMyShare = myManualAmountText.trim().toBigDecimalOrNull()?.setScale(2, RoundingMode.HALF_UP) ?: BigDecimal.ZERO
    }

    val allocatedTotal = computedMyShare + computedFriendShares.fold(BigDecimal.ZERO, BigDecimal::add)
    val difference = (totalAmount - allocatedTotal).setScale(2, RoundingMode.HALF_UP)
    val isBalanced = difference.abs() <= BigDecimal("0.01")
    val allNamed = friendNames.all { it.isNotBlank() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Split ${if (transaction.type == TransactionType.CREDIT) "Received" else "Sent"} Transaction")
                Text(
                    "Total: ${inr.format(totalAmount)} • ${transaction.merchant ?: "Transaction"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = equalSplit,
                        onClick = { equalSplit = true },
                        label = { Text("Equal Split") },
                    )
                    FilterChip(
                        selected = !equalSplit,
                        onClick = {
                            equalSplit = false
                            myManualAmountText = equalEach.toPlainString()
                            friendNames.indices.forEach { idx ->
                                if (friendManualAmounts[idx].isBlank()) {
                                    friendManualAmounts[idx] = equalEach.toPlainString()
                                }
                            }
                        },
                        label = { Text("Manual Entry") },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Total People (You + Friends)", style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = totalPeopleText,
                            onValueChange = { raw ->
                                val digitsOnly = raw.filter { it.isDigit() }
                                totalPeopleText = digitsOnly
                                val parsed = digitsOnly.toIntOrNull()
                                if (parsed != null && parsed in 2..20) {
                                    resizeFriends(parsed, syncText = false)
                                }
                            },
                            modifier = Modifier
                                .width(64.dp)
                                .onFocusChanged { focusState ->
                                    if (!focusState.isFocused) {
                                        val parsed = totalPeopleText.toIntOrNull()
                                        if (parsed == null) {
                                            totalPeopleText = totalPeople.toString()
                                        } else {
                                            resizeFriends(parsed.coerceIn(2, 20), syncText = true)
                                        }
                                    }
                                },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                        Spacer(Modifier.width(4.dp))
                        TextButton(onClick = { if (totalPeople > 2) resizeFriends(totalPeople - 1) }) { Text("-") }
                        TextButton(onClick = { if (totalPeople < 20) resizeFriends(totalPeople + 1) }) { Text("+") }
                    }
                }

                HorizontalDivider()

                if (equalSplit) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Your share", fontWeight = FontWeight.SemiBold)
                        Text(inr.format(computedMyShare), fontWeight = FontWeight.Bold)
                    }
                } else {
                    OutlinedTextField(
                        value = myManualAmountText,
                        onValueChange = { myManualAmountText = it },
                        label = { Text("Your share (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                friendNames.forEachIndexed { idx, nameValue ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = nameValue,
                                onValueChange = { friendNames[idx] = it },
                                label = { Text("Friend ${idx + 1} name") },
                                singleLine = true,
                                modifier = Modifier.weight(1.4f),
                            )
                            if (equalSplit) {
                                Text(
                                    inr.format(computedFriendShares[idx]),
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(0.8f),
                                )
                            } else {
                                OutlinedTextField(
                                    value = friendManualAmounts[idx],
                                    onValueChange = { friendManualAmounts[idx] = it },
                                    label = { Text("₹ Share") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    modifier = Modifier.weight(0.9f),
                                )
                            }
                        }

                        val query = nameValue.trim()
                        val matches = if (query.isEmpty()) {
                            existingContacts.take(4)
                        } else {
                            existingContacts.filter {
                                it.name.contains(query, ignoreCase = true) && !it.name.equals(query, ignoreCase = true)
                            }.take(4)
                        }
                        if (matches.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                matches.forEach { contact ->
                                    AssistChip(
                                        onClick = { friendNames[idx] = contact.name },
                                        label = { Text(contact.name) },
                                    )
                                }
                            }
                        }
                    }
                }

                if (!equalSplit) {
                    Text(
                        text = if (isBalanced) {
                            "Exact match: ${inr.format(allocatedTotal)} / ${inr.format(totalAmount)}"
                        } else {
                            "Unallocated difference: ${inr.format(difference)}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isBalanced) Credit else MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val committedPeople = (totalPeopleText.toIntOrNull() ?: totalPeople).coerceIn(2, 20)
                    resizeFriends(committedPeople, syncText = true)
                    val participants = friendNames.mapIndexed { idx, name ->
                        GroupSplitParticipant(name = name.trim(), shareAmount = computedFriendShares[idx])
                    }
                    onConfirm(computedMyShare, participants)
                },
                enabled = isBalanced && allNamed,
            ) { Text("Apply Split") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun NoteEditorDialog(transaction: TransactionEntity, onDismiss: () -> Unit, onConfirm: (String?) -> Unit) {
    var text by remember(transaction.id) { mutableStateOf(transaction.notes.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Note: ${transaction.merchant ?: "this transaction"}") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Note") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private data class KindOption(
    val label: String,
    val kind: TransactionKind,
    val fixedLoanId: String? = null,
)

private val kindOptions = listOf(
    KindOption("Expense", TransactionKind.EXPENSE),
    KindOption("Income", TransactionKind.INCOME),
    KindOption("Self Transaction", TransactionKind.SELF_TRANSFER),
    KindOption("Borrowed from Friend", TransactionKind.BORROWED),
    KindOption("Repaid Friend", TransactionKind.I_REPAID_FRIEND),
    KindOption("Lent to Friend", TransactionKind.LENT),
    KindOption("Friend Repaid Me", TransactionKind.FRIEND_REPAID_ME),
    KindOption("Loan Taken from Slice", TransactionKind.LOAN_DISBURSED, fixedLoanId = SLICE_LEDGER_ACCOUNT_ID),
    KindOption("Loan Taken (other)", TransactionKind.LOAN_DISBURSED),
    KindOption("Loan Repaid", TransactionKind.LOAN_REPAYMENT),
    KindOption("Investment Buy", TransactionKind.INVESTMENT_BUY),
    KindOption("Investment Sell", TransactionKind.INVESTMENT_SELL),
    KindOption("Cash Withdrawal", TransactionKind.CASH_WITHDRAWAL),
    KindOption("Cash Deposit", TransactionKind.CASH_DEPOSIT),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KindPickerDialog(
    transaction: TransactionEntity,
    contacts: List<ContactEntity>,
    loans: List<LedgerAccountEntity>,
    onDismiss: () -> Unit,
    onConfirm: (TransactionKind, contactId: String?, loanId: String?, reminderAt: LocalDateTime?) -> Unit,
    onAddContact: (String) -> Unit,
) {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<KindOption?>(null) }
    var selectedContact by remember { mutableStateOf<ContactEntity?>(null) }
    var newFriend by remember { mutableStateOf("") }

    var reminderEnabled by remember { mutableStateOf(true) }
    var reminderDate by remember { mutableStateOf(LocalDate.now().plusDays(7)) }
    var reminderTime by remember { mutableStateOf(LocalTime.of(10, 0)) }
    var showDatePicker by remember { mutableStateOf(false) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    val needsReminderStep =
        pending?.kind == TransactionKind.LENT || pending?.kind == TransactionKind.BORROWED

    if (showDatePicker) {
        val initialMillis = reminderDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val state = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        reminderDate = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    showDatePicker = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("Cancel") } },
        ) { DatePicker(state = state) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            val option = pending
            Text(
                when {
                    option != null && needsReminderStep && selectedContact != null ->
                        "Set reminder for ${selectedContact!!.name}?"
                    option != null && option.kind.requiresContact -> "Which friend?"
                    option != null && option.kind.requiresLoan -> "Which loan?"
                    else -> "Transaction type: ${transaction.merchant ?: "this transaction"}"
                },
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val option = pending
                when {
                    option == null -> {
                        kindOptions.forEach { candidate ->
                            TextButton(
                                onClick = {
                                    val needsPick = candidate.kind.requiresContact ||
                                        (candidate.kind.requiresLoan && candidate.fixedLoanId == null)
                                    if (needsPick) {
                                        pending = candidate
                                    } else {
                                        onConfirm(candidate.kind, null, candidate.fixedLoanId, null)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(candidate.label, modifier = Modifier.fillMaxWidth()) }
                        }
                    }

                    option.kind.requiresContact && (!needsReminderStep || selectedContact == null) -> {
                        contacts.forEach { contact ->
                            TextButton(
                                onClick = {
                                    if (needsReminderStep) {
                                        selectedContact = contact
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    } else {
                                        onConfirm(option.kind, contact.id, null, null)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(contact.name, modifier = Modifier.fillMaxWidth()) }
                        }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        OutlinedTextField(
                            value = newFriend,
                            onValueChange = { newFriend = it },
                            label = { Text("New friend's name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(
                            onClick = {
                                if (newFriend.isNotBlank()) {
                                    onAddContact(newFriend.trim())
                                    newFriend = ""
                                }
                            },
                            enabled = newFriend.isNotBlank(),
                        ) { Text("Add friend") }
                    }

                    needsReminderStep && selectedContact != null -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Due date & time alert")
                            Switch(checked = reminderEnabled, onCheckedChange = { reminderEnabled = it })
                        }
                        if (reminderEnabled) {
                            TextButton(onClick = { showDatePicker = true }) {
                                Text("Date: ${reminderDate.format(DateTimeFormatter.ofPattern("dd MMM yyyy"))}")
                            }
                            TextButton(onClick = {
                                TimePickerDialog(
                                    context,
                                    { _, hour, minute -> reminderTime = LocalTime.of(hour, minute) },
                                    reminderTime.hour,
                                    reminderTime.minute,
                                    false,
                                ).show()
                            }) {
                                Text("Time: ${reminderTime.format(DateTimeFormatter.ofPattern("hh:mm a"))}")
                            }
                        }
                    }

                    else -> {
                        if (loans.isEmpty()) {
                            Text("No loans set up yet — add one in Setup first.", style = MaterialTheme.typography.bodySmall)
                        }
                        loans.forEach { loan ->
                            TextButton(
                                onClick = { onConfirm(option.kind, null, loan.id, null) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(loan.name, modifier = Modifier.fillMaxWidth()) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val option = pending
            if (option != null && needsReminderStep && selectedContact != null) {
                Button(onClick = {
                    val trigger = if (reminderEnabled) LocalDateTime.of(reminderDate, reminderTime) else null
                    onConfirm(option.kind, selectedContact!!.id, null, trigger)
                }) { Text("Save") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CategoryPickerDialog(
    transaction: TransactionEntity,
    customCategories: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (Category) -> Unit,
    onConfirmCustom: (String) -> Unit,
) {
    var typed by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Categorize: ${transaction.merchant ?: "this transaction"}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Category.entries.filter { it != Category.UNCATEGORIZED }.forEach { category ->
                    TextButton(onClick = { onConfirm(category) }, modifier = Modifier.fillMaxWidth()) {
                        Text(category.displayName, modifier = Modifier.fillMaxWidth())
                    }
                }

                if (customCategories.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Text(
                        "Your categories",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    customCategories.forEach { name ->
                        TextButton(onClick = { onConfirmCustom(name) }, modifier = Modifier.fillMaxWidth()) {
                            Text(name, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }

                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    label = { Text("Other — type your own") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    onClick = { if (typed.isNotBlank()) onConfirmCustom(typed.trim()) },
                    enabled = typed.isNotBlank(),
                ) { Text("Use this category") }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}