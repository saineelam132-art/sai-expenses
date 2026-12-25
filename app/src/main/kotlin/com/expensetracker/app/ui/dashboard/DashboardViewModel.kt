package com.expensetracker.app.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.data.db.AccountEntity
import com.expensetracker.app.data.db.ContactEntity
import com.expensetracker.app.data.db.TransactionEntity
import com.expensetracker.app.data.db.sectorLabel
import com.expensetracker.app.diagnostics.CrashLog
import com.expensetracker.core.model.Category
import com.expensetracker.core.model.TransactionKind
import com.expensetracker.core.model.TransactionType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth

data class SectorBreakdown(
    val sector: String,
    val total: BigDecimal,
    val share: Float,
)

data class AccountBalance(
    val account: AccountEntity,
    val balance: BigDecimal,
)

data class DailyActivity(
    val date: LocalDate,
    val spent: BigDecimal,
    val income: BigDecimal,
    val invested: BigDecimal,
    val transactions: List<TransactionEntity>,
)

data class MonthlyOverview(
    val yearMonth: YearMonth,
    val totalSpent: BigDecimal,
    val totalIncome: BigDecimal,
    val totalInvested: BigDecimal,
    val netSurplus: BigDecimal,
)

data class DashboardUiState(
    val selectedMonth: YearMonth = YearMonth.now(),
    val selectedDay: LocalDate? = null,
    val totalSpent: BigDecimal = BigDecimal.ZERO,
    val totalIncome: BigDecimal = BigDecimal.ZERO,
    val totalInvested: BigDecimal = BigDecimal.ZERO,
    val netSurplus: BigDecimal = BigDecimal.ZERO,
    val dailyMap: Map<LocalDate, DailyActivity> = emptyMap(),
    val yearlyMonthlySnapshots: List<MonthlyOverview> = emptyList(),
    val needsReviewCount: Int = 0,
    val sectorBreakdown: List<SectorBreakdown> = emptyList(),
    val accountBalances: List<AccountBalance> = emptyList(),
    val contacts: List<ContactEntity> = emptyList(),
    val recentTransactions: List<TransactionEntity> = emptyList(),
    val dayTransactions: List<TransactionEntity> = emptyList(),
    val setupDone: Boolean = true,
)

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModel(private val app: ExpenseTrackerApp) : ViewModel() {

    private val _selectedMonth = MutableStateFlow(YearMonth.now())
    val selectedMonth: StateFlow<YearMonth> = _selectedMonth.asStateFlow()

    private val _selectedDay = MutableStateFlow<LocalDate?>(null)
    val selectedDay: StateFlow<LocalDate?> = _selectedDay.asStateFlow()

    private val dao = app.database.transactionDao()
    private val accountDao = app.database.accountDao()
    private val contactDao = app.database.contactDao()

    private val monthTransactionsFlow = _selectedMonth.flatMapLatest { ym ->
        val start = ym.atDay(1).atStartOfDay()
        val end = ym.atEndOfMonth().atTime(LocalTime.MAX)
        dao.observeBetween(start, end)
    }

    private val yearTransactionsFlow = _selectedMonth.flatMapLatest { ym ->
        val start = LocalDate.of(ym.year, 1, 1).atStartOfDay()
        val end = LocalDate.of(ym.year, 12, 31).atTime(LocalTime.MAX)
        dao.observeBetween(start, end)
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        _selectedMonth,
        _selectedDay,
        monthTransactionsFlow,
        yearTransactionsFlow,
        dao.observeNeedsReviewCount(),
        accountDao.observeAll(),
        accountDao.observeBalanceDeltas(),
        contactDao.observeAll(),
    ) { values ->
        val ym = values[0] as YearMonth
        val pickedDay = values[1] as LocalDate?
        @Suppress("UNCHECKED_CAST")
        val transactions = values[2] as List<TransactionEntity>
        @Suppress("UNCHECKED_CAST")
        val yearTxns = values[3] as List<TransactionEntity>
        val reviewCount = values[4] as Int
        @Suppress("UNCHECKED_CAST")
        val accounts = values[5] as List<AccountEntity>
        @Suppress("UNCHECKED_CAST")
        val deltas = values[6] as List<com.expensetracker.app.data.db.AccountDelta>
        @Suppress("UNCHECKED_CAST")
        val contacts = values[7] as List<ContactEntity>

        val spent = transactions
            .filter { it.kind == TransactionKind.EXPENSE }
            .mapNotNull { it.amount }
            .fold(BigDecimal.ZERO, BigDecimal::add)
        val income = transactions
            .filter { it.kind == TransactionKind.INCOME }
            .mapNotNull { it.amount }
            .fold(BigDecimal.ZERO, BigDecimal::add)
        val invested = transactions
            .filter { it.kind == TransactionKind.INVESTMENT_BUY }
            .mapNotNull { it.amount }
            .fold(BigDecimal.ZERO, BigDecimal::add)
        val net = income - spent - invested

        val bySector = transactions
            .filter { it.kind == TransactionKind.EXPENSE && it.amount != null }
            .groupBy { it.sectorLabel }
            .mapValues { (_, list) -> list.mapNotNull { it.amount }.fold(BigDecimal.ZERO, BigDecimal::add) }
            .entries
            .sortedByDescending { it.value }
            .map { (sector, total) ->
                SectorBreakdown(
                    sector = sector,
                    total = total,
                    share = if (spent > BigDecimal.ZERO) (total.toFloat() / spent.toFloat()).coerceIn(0f, 1f) else 0f,
                )
            }

        val dailyMap = transactions
            .groupBy { it.transactionDateTime.toLocalDate() }
            .mapValues { (date, list) ->
                val daySpent = list.filter { it.kind == TransactionKind.EXPENSE }.mapNotNull { it.amount }.fold(BigDecimal.ZERO, BigDecimal::add)
                val dayInc = list.filter { it.kind == TransactionKind.INCOME }.mapNotNull { it.amount }.fold(BigDecimal.ZERO, BigDecimal::add)
                val dayInv = list.filter { it.kind == TransactionKind.INVESTMENT_BUY }.mapNotNull { it.amount }.fold(BigDecimal.ZERO, BigDecimal::add)
                DailyActivity(date, daySpent, dayInc, dayInv, list)
            }

        val yearByMonth = yearTxns.groupBy { YearMonth.from(it.transactionDateTime) }
        val yearlySnapshots = (1..12).map { m ->
            val mYm = YearMonth.of(ym.year, m)
            val mList = yearByMonth[mYm].orEmpty()
            val mSpent = mList.filter { it.kind == TransactionKind.EXPENSE }.mapNotNull { it.amount }.fold(BigDecimal.ZERO, BigDecimal::add)
            val mInc = mList.filter { it.kind == TransactionKind.INCOME }.mapNotNull { it.amount }.fold(BigDecimal.ZERO, BigDecimal::add)
            val mInv = mList.filter { it.kind == TransactionKind.INVESTMENT_BUY }.mapNotNull { it.amount }.fold(BigDecimal.ZERO, BigDecimal::add)
            MonthlyOverview(
                yearMonth = mYm,
                totalSpent = mSpent,
                totalIncome = mInc,
                totalInvested = mInv,
                netSurplus = mInc - mSpent - mInv,
            )
        }

        val deltaByAccount = deltas.associate { it.accountId to BigDecimal.valueOf(it.delta) }
        val balances = accounts.map { account ->
            AccountBalance(account, (account.latestBalance ?: BigDecimal.ZERO) + (deltaByAccount[account.id] ?: BigDecimal.ZERO))
        }

        val activeDay = pickedDay?.takeIf { YearMonth.from(it) == ym }
        val dayTxns = if (activeDay != null) dailyMap[activeDay]?.transactions.orEmpty() else emptyList()

        DashboardUiState(
            selectedMonth = ym,
            selectedDay = activeDay,
            totalSpent = spent,
            totalIncome = income,
            totalInvested = invested,
            netSurplus = net,
            dailyMap = dailyMap,
            yearlyMonthlySnapshots = yearlySnapshots,
            needsReviewCount = reviewCount,
            sectorBreakdown = bySector,
            accountBalances = balances,
            contacts = contacts,
            recentTransactions = transactions.take(8),
            dayTransactions = dayTxns,
            setupDone = true,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DashboardUiState())

    fun previousMonth() {
        _selectedMonth.value = _selectedMonth.value.minusMonths(1)
        _selectedDay.value = null
    }

    fun nextMonth() {
        _selectedMonth.value = _selectedMonth.value.plusMonths(1)
        _selectedDay.value = null
    }

    fun selectMonth(yearMonth: YearMonth) {
        _selectedMonth.value = yearMonth
        _selectedDay.value = null
    }

    fun selectDay(date: LocalDate?) {
        _selectedDay.value = if (_selectedDay.value == date) null else date
    }

    fun addManualEntry(
        amount: BigDecimal,
        isCredit: Boolean,
        merchant: String,
        category: Category,
        accountId: String?,
        notes: String?,
        date: LocalDate,
    ) {
        viewModelScope.launch {
            runCatching {
                app.transactionRepository.addManualTransaction(
                    amount = amount,
                    type = if (isCredit) TransactionType.CREDIT else TransactionType.DEBIT,
                    kind = if (isCredit) TransactionKind.INCOME else TransactionKind.EXPENSE,
                    merchant = merchant,
                    category = category,
                    accountId = accountId,
                    notes = notes,
                    dateTime = LocalDateTime.of(date, LocalTime.now()),
                )
            }.onFailure { CrashLog.record(app, "addManualEntry", it) }
        }
    }
}