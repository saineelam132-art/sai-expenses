package com.expensetracker.app.ui.friends

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.data.db.ContactEntity
import com.expensetracker.app.data.db.LedgerAccountCategory
import com.expensetracker.app.diagnostics.CrashLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.math.BigDecimal

/** [netBalance] is receivable minus payable: positive means [contact] owes the user, negative
 * means the user owes [contact]. */
data class FriendBalance(val contact: ContactEntity, val netBalance: BigDecimal)

data class FriendsUiState(val balances: List<FriendBalance> = emptyList())

class FriendsViewModel(private val app: ExpenseTrackerApp) : ViewModel() {

    // Supervised retry rather than combine(...).catch{}.stateIn(...) — see DashboardViewModel's
    // docs for why: .catch{} does not guard against an exception thrown while combine() itself
    // is (re)starting collection, which can otherwise escape as a fatal, uncaught exception on
    // the main thread via collectAsState().
    private val _uiState = MutableStateFlow(FriendsUiState())
    val uiState: StateFlow<FriendsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch { collectState() }
    }

    private suspend fun collectState() {
        while (true) {
            try {
                buildState().collect { _uiState.value = it }
                return
            } catch (c: CancellationException) {
                throw c
            } catch (e: Throwable) {
                CrashLog.record(app, "FriendsViewModel.buildState", e)
                _uiState.value = FriendsUiState()
                delay(1000)
            }
        }
    }

    private fun buildState() = combine(
        app.database.contactDao().observeAll(),
        app.database.ledgerAccountDao().observeAll(),
    ) { contacts, ledgerAccounts ->
        val balances = contacts.map { contact ->
            val receivable = ledgerAccounts
                .firstOrNull { it.category == LedgerAccountCategory.RECEIVABLE && it.contactId == contact.id }
                ?.balance ?: BigDecimal.ZERO
            val payable = ledgerAccounts
                .firstOrNull { it.category == LedgerAccountCategory.PAYABLE && it.contactId == contact.id }
                ?.balance ?: BigDecimal.ZERO
            FriendBalance(contact, receivable - payable)
        }
        FriendsUiState(balances = balances)
    }

    /**
     * Sets what a friend owes, or is owed, to an agreed figure.
     *
     * Balances here are built up from captured transactions, and those are a record of payments,
     * not of agreements. Two people settle at a round number, or write part of it off, or square
     * it against something that never went through a bank — and none of that is a transaction the
     * app can see. Without this the figure simply stayed wrong forever.
     *
     * [newNetBalance] is positive when they owe you and negative when you owe them, matching
     * [FriendBalance.netBalance].
     */
    fun setNetBalance(contact: ContactEntity, newNetBalance: BigDecimal) {
        viewModelScope.launch {
            runCatching {
                val dao = app.database.ledgerAccountDao()

                // One side carries the whole figure and the other goes to zero, so a balance that
                // crosses from owing to being owed does not leave a stale amount on the old side.
                val receivable = newNetBalance.max(BigDecimal.ZERO)
                val payable = newNetBalance.negate().max(BigDecimal.ZERO)

                setBucket(dao, contact, LedgerAccountCategory.RECEIVABLE, receivable)
                setBucket(dao, contact, LedgerAccountCategory.PAYABLE, payable)
            }.onFailure { CrashLog.record(app, "setNetBalance", it) }
        }
    }

    private suspend fun setBucket(
        dao: com.expensetracker.app.data.db.LedgerAccountDao,
        contact: ContactEntity,
        category: LedgerAccountCategory,
        amount: BigDecimal,
    ) {
        val existing = dao.getByCategoryAndContact(category, contact.id)
        if (existing != null) {
            dao.upsert(existing.copy(balance = amount))
            return
        }
        if (amount <= BigDecimal.ZERO) return
        dao.upsert(
            com.expensetracker.app.data.db.LedgerAccountEntity(
                id = java.util.UUID.randomUUID().toString(),
                name = contact.name,
                side = if (category == LedgerAccountCategory.RECEIVABLE) {
                    com.expensetracker.app.data.db.LedgerSide.ASSET
                } else {
                    com.expensetracker.app.data.db.LedgerSide.LIABILITY
                },
                category = category,
                balance = amount,
                contactId = contact.id,
            ),
        )
    }
}
