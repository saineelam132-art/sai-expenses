package com.expensetracker.app.ui.transactions

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.data.GroupSplitParticipant
import com.expensetracker.app.data.db.ContactEntity
import com.expensetracker.app.data.db.LedgerAccountCategory
import com.expensetracker.app.data.db.LedgerAccountEntity
import com.expensetracker.app.data.db.TransactionEntity
import com.expensetracker.app.diagnostics.CrashLog
import com.expensetracker.app.notify.FriendReminderScheduler
import com.expensetracker.core.model.Category
import com.expensetracker.core.model.TransactionKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.util.UUID

private const val PAGE_SIZE = 20

class TransactionListViewModel(private val app: ExpenseTrackerApp) : ViewModel() {

    val allTransactions: Flow<PagingData<TransactionEntity>> =
        Pager(PagingConfig(pageSize = PAGE_SIZE, enablePlaceholders = false)) {
            app.database.transactionDao().observeAllPaged()
        }.flow.cachedIn(viewModelScope)

    val needsReview: Flow<PagingData<TransactionEntity>> =
        Pager(PagingConfig(pageSize = PAGE_SIZE, enablePlaceholders = false)) {
            app.database.transactionDao().observeNeedsReviewPaged()
        }.flow.cachedIn(viewModelScope)

    val ignoredTransactions: Flow<PagingData<TransactionEntity>> =
        Pager(PagingConfig(pageSize = PAGE_SIZE, enablePlaceholders = false)) {
            app.database.transactionDao().observeIgnoredPaged()
        }.flow.cachedIn(viewModelScope)

    val totalCount: StateFlow<Int> =
        app.database.transactionDao().observeTotalCount()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val needsReviewCount: StateFlow<Int> =
        app.database.transactionDao().observeNeedsReviewCount()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val ignoredCount: StateFlow<Int> =
        app.database.transactionDao().observeIgnoredCount()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val customCategories: StateFlow<List<String>> =
        app.database.customCategoryDao().observeAll()
            .map { list -> list.map { it.name } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val contacts: StateFlow<List<ContactEntity>> =
        app.database.contactDao().observeAll()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val loans: StateFlow<List<LedgerAccountEntity>> =
        app.database.ledgerAccountDao().observeAll()
            .map {
                it.filter { a ->
                    a.category == LedgerAccountCategory.LOAN || a.category == LedgerAccountCategory.CREDIT_LINE
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun correctCategory(transaction: TransactionEntity, category: Category) {
        viewModelScope.launch {
            runCatching { app.transactionRepository.correctCategory(app, transaction, category) }
                .onFailure { CrashLog.record(app, "correctCategory", it) }
        }
    }

    fun setCustomCategory(transaction: TransactionEntity, name: String) {
        viewModelScope.launch {
            runCatching { app.transactionRepository.setCustomCategory(transaction, name) }
                .onFailure { CrashLog.record(app, "setCustomCategory", it) }
        }
    }

    fun addContact(name: String) {
        viewModelScope.launch {
            runCatching {
                app.database.contactDao().upsert(
                    ContactEntity(id = UUID.randomUUID().toString(), name = name.trim(), knownIdentifiers = ""),
                )
            }.onFailure { CrashLog.record(app, "addContact", it) }
        }
    }

    fun correctKind(transaction: TransactionEntity, kind: TransactionKind, contactId: String?, loanId: String?) {
        viewModelScope.launch {
            runCatching { app.transactionRepository.correctKind(app, transaction, kind, contactId, loanId) }
                .onFailure { CrashLog.record(app, "correctKind", it) }
        }
    }

    fun setKindWithReminder(
        transaction: TransactionEntity,
        kind: TransactionKind,
        contactId: String?,
        loanId: String?,
        reminderAtMillis: Long?,
        context: Context,
    ) {
        val isFriendKind = kind == TransactionKind.LENT || kind == TransactionKind.BORROWED
        val effectiveReminderMillis = if (isFriendKind) reminderAtMillis else null
        if (effectiveReminderMillis == null) {
            FriendReminderScheduler.cancel(context, transaction.id)
        }
        viewModelScope.launch {
            runCatching {
                app.database.transactionDao().updateKindAndReminder(
                    id = transaction.id,
                    kind = kind,
                    contactId = contactId,
                    loanId = loanId,
                    reminderAtMillis = effectiveReminderMillis,
                )
            }.onFailure { CrashLog.record(app, "setKindWithReminder", it) }
        }
    }

    fun clearReminder(transaction: TransactionEntity, context: Context) {
        FriendReminderScheduler.cancel(context, transaction.id)
        viewModelScope.launch {
            runCatching {
                app.database.transactionDao().updateReminder(transaction.id, null)
            }.onFailure { CrashLog.record(app, "clearReminder", it) }
        }
    }

    fun setNote(transaction: TransactionEntity, note: String?) {
        viewModelScope.launch {
            runCatching { app.transactionRepository.setNote(transaction, note) }
                .onFailure { CrashLog.record(app, "setNote", it) }
        }
    }

    fun ignoreTransaction(transaction: TransactionEntity) {
        viewModelScope.launch {
            runCatching { app.transactionRepository.ignoreTransaction(app, transaction) }
                .onFailure { CrashLog.record(app, "ignoreTransaction", it) }
        }
    }

    fun ignoreTransaction(transaction: TransactionEntity, context: Context) {
        FriendReminderScheduler.cancel(context, transaction.id)
        viewModelScope.launch {
            runCatching {
                app.database.transactionDao().markIgnoredAndClearReminder(transaction.id)
            }.onFailure { CrashLog.record(app, "ignoreTransactionWithReminder", it) }
        }
    }

    fun restoreIgnoredTransaction(transaction: TransactionEntity) {
        viewModelScope.launch {
            runCatching { app.transactionRepository.restoreIgnoredTransaction(transaction) }
                .onFailure { CrashLog.record(app, "restoreIgnoredTransaction", it) }
        }
    }

    fun splitTransaction(
        transaction: TransactionEntity,
        myShare: BigDecimal,
        participants: List<GroupSplitParticipant>,
    ) {
        viewModelScope.launch {
            runCatching { app.transactionRepository.splitTransaction(app, transaction, myShare, participants) }
                .onFailure { CrashLog.record(app, "splitTransaction", it) }
        }
    }

    private val _deepLinkedTransaction = MutableStateFlow<TransactionEntity?>(null)
    val deepLinkedTransaction: StateFlow<TransactionEntity?> = _deepLinkedTransaction.asStateFlow()

    fun loadDeepLinkedTransaction(id: Long) {
        viewModelScope.launch {
            runCatching { app.database.transactionDao().getById(id) }
                .onSuccess { _deepLinkedTransaction.value = it }
                .onFailure { CrashLog.record(app, "loadDeepLinkedTransaction", it) }
        }
    }

    fun clearDeepLinkedTransaction() {
        _deepLinkedTransaction.value = null
    }
}