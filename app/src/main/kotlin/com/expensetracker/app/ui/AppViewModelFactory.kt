package com.expensetracker.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.ui.balancesheet.BalanceSheetViewModel
import com.expensetracker.app.ui.bills.BillsViewModel
import com.expensetracker.app.ui.dashboard.DashboardViewModel
import com.expensetracker.app.ui.family.FamilyViewModel
import com.expensetracker.app.ui.friends.FriendsViewModel
import com.expensetracker.app.ui.income.IncomePlanViewModel
import com.expensetracker.app.ui.settings.SettingsViewModel
import com.expensetracker.app.ui.setup.SetupViewModel
import com.expensetracker.app.ui.transactions.TransactionListViewModel

class AppViewModelFactory(private val app: ExpenseTrackerApp) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
        modelClass.isAssignableFrom(DashboardViewModel::class.java) -> DashboardViewModel(app) as T
        modelClass.isAssignableFrom(TransactionListViewModel::class.java) -> TransactionListViewModel(app) as T
        modelClass.isAssignableFrom(BalanceSheetViewModel::class.java) -> BalanceSheetViewModel(app) as T
        modelClass.isAssignableFrom(FriendsViewModel::class.java) -> FriendsViewModel(app) as T
        modelClass.isAssignableFrom(BillsViewModel::class.java) -> BillsViewModel(app) as T
        modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(app) as T
        modelClass.isAssignableFrom(SetupViewModel::class.java) -> SetupViewModel(app) as T
        modelClass.isAssignableFrom(FamilyViewModel::class.java) -> FamilyViewModel(app) as T
        modelClass.isAssignableFrom(IncomePlanViewModel::class.java) -> IncomePlanViewModel(app) as T
        else -> error("Unknown ViewModel: ${modelClass.name}")
    }
}