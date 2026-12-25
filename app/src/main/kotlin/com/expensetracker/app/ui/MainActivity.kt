package com.expensetracker.app.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.ui.balancesheet.BalanceSheetScreen
import com.expensetracker.app.ui.dashboard.DashboardScreen
import com.expensetracker.app.ui.family.FamilyScreen
import com.expensetracker.app.ui.friends.FriendsScreen
import com.expensetracker.app.ui.settings.SettingsScreen
import com.expensetracker.app.ui.setup.SetupScreen
import com.expensetracker.app.ui.transactions.TransactionListScreen

data class DeepLinkRequest(val transactionId: Long, val nonce: Long)

class MainActivity : ComponentActivity() {

    private val openTransactionRequest = mutableStateOf<DeepLinkRequest?>(null)
    private var requestCounter = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readTransactionId(intent)
        val factory = AppViewModelFactory(application as ExpenseTrackerApp)
        setContent {
            MaterialTheme {
                AppNavigation(
                    factory = factory,
                    openTransactionRequest = openTransactionRequest.value,
                    onConsumeOpenTransaction = { openTransactionRequest.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readTransactionId(intent)
    }

    private fun readTransactionId(intent: Intent?) {
        val id = intent?.getLongExtra(EXTRA_OPEN_TRANSACTION_ID, -1L) ?: -1L
        if (id > 0L) {
            intent?.removeExtra(EXTRA_OPEN_TRANSACTION_ID)
            openTransactionRequest.value = DeepLinkRequest(
                transactionId = id,
                nonce = ++requestCounter,
            )
        }
    }

    companion object {
        const val EXTRA_OPEN_TRANSACTION_ID = "extra_open_transaction_id"
    }
}

private object Routes {
    const val DASHBOARD = "dashboard"
    const val TRANSACTIONS = "transactions"
    const val TRANSACTIONS_WITH_ID = "transactions/{transactionId}"
    const val ACCOUNTS = "accounts"
    const val FRIENDS = "friends"
    const val FAMILY = "family"
    const val SETTINGS = "settings"
    const val SETUP = "setup"

    fun transactionDetail(id: Long) = "transactions/$id"
}

@Composable
fun AppNavigation(
    factory: AppViewModelFactory,
    openTransactionRequest: DeepLinkRequest? = null,
    onConsumeOpenTransaction: () -> Unit = {},
) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val current = backStack?.destination?.route

    LaunchedEffect(openTransactionRequest) {
        val request = openTransactionRequest ?: return@LaunchedEffect
        navController.navigate(Routes.transactionDetail(request.transactionId)) {
            launchSingleTop = true
        }
        onConsumeOpenTransaction()
    }

    val topLevel = listOf(
        Routes.DASHBOARD,
        Routes.TRANSACTIONS,
        Routes.ACCOUNTS,
        Routes.FAMILY,
        Routes.SETTINGS,
    )

    Scaffold(
        bottomBar = {
            if (current in topLevel) {
                NavigationBar {
                    NavigationBarItem(
                        selected = current == Routes.DASHBOARD,
                        onClick = { navController.navigate(Routes.DASHBOARD) { launchSingleTop = true } },
                        icon = { Icon(Icons.Default.Home, contentDescription = null) },
                        label = { Text("Home") },
                    )
                    NavigationBarItem(
                        selected = current == Routes.TRANSACTIONS,
                        onClick = { navController.navigate(Routes.TRANSACTIONS) { launchSingleTop = true } },
                        icon = { Icon(Icons.Default.List, contentDescription = null) },
                        label = { Text("Txns") },
                    )
                    NavigationBarItem(
                        selected = current == Routes.ACCOUNTS,
                        onClick = { navController.navigate(Routes.ACCOUNTS) { launchSingleTop = true } },
                        icon = { Icon(Icons.Default.AccountBalance, contentDescription = null) },
                        label = { Text("Money") },
                    )
                    NavigationBarItem(
                        selected = current == Routes.FAMILY,
                        onClick = { navController.navigate(Routes.FAMILY) { launchSingleTop = true } },
                        icon = { Icon(Icons.Default.FamilyRestroom, contentDescription = null) },
                        label = { Text("Family") },
                    )
                    NavigationBarItem(
                        selected = current == Routes.SETTINGS,
                        onClick = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        label = { Text("Settings") },
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.DASHBOARD,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(Routes.DASHBOARD) {
                DashboardScreen(
                    factory = factory,
                    onOpenNeedsReview = { navController.navigate(Routes.TRANSACTIONS) },
                    onOpenSetup = { navController.navigate(Routes.SETUP) },
                    onOpenTransactions = { navController.navigate(Routes.TRANSACTIONS) },
                    onOpenPeople = { navController.navigate(Routes.FRIENDS) },
                    onOpenAccounts = { navController.navigate(Routes.ACCOUNTS) },
                )
            }
            composable(Routes.TRANSACTIONS) { TransactionListScreen(factory) }
            composable(
                route = Routes.TRANSACTIONS_WITH_ID,
                arguments = listOf(navArgument("transactionId") { type = NavType.LongType }),
            ) { entry ->
                TransactionListScreen(
                    factory = factory,
                    initialTransactionId = entry.arguments?.getLong("transactionId"),
                )
            }
            composable(Routes.ACCOUNTS) {
                BalanceSheetScreen(
                    factory = factory,
                    onOpenFriends = { navController.navigate(Routes.FRIENDS) },
                    onOpenBills = { navController.navigate(Routes.TRANSACTIONS) },
                )
            }
            composable(Routes.FRIENDS) { FriendsScreen(factory) }
            composable(Routes.FAMILY) { FamilyScreen(factory) }
            composable(Routes.SETTINGS) {
                val context = LocalContext.current
                SettingsScreen(
                    factory = factory,
                    onOpenSetup = { navController.navigate(Routes.SETUP) },
                    onOpenScreenReader = {
                        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        runCatching {
                            context.startActivity(intent)
                        }.onFailure {
                            context.startActivity(Intent(Settings.ACTION_SETTINGS))
                        }
                    },
                )
            }
            composable(Routes.SETUP) { SetupScreen(factory) }
        }
    }
}