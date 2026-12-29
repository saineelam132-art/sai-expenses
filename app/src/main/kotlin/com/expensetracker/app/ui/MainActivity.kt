package com.expensetracker.app.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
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
import com.expensetracker.app.ui.income.IncomePlanScreen
import com.expensetracker.app.ui.friends.FriendsScreen
import com.expensetracker.app.ui.lock.AppLock
import com.expensetracker.app.ui.lock.LockCapability
import com.expensetracker.app.ui.lock.LockScreen
import com.expensetracker.app.ui.onboarding.AccessibilityConsentScreen
import com.expensetracker.app.ui.onboarding.CaptureHealthCard
import com.expensetracker.app.ui.onboarding.PermissionsBanner
import com.expensetracker.app.ui.onboarding.runsUnrestricted
import com.expensetracker.app.diagnostics.CaptureHeartbeat
import com.expensetracker.core.capture.CaptureChannel
import com.expensetracker.core.capture.CaptureHealth
import com.expensetracker.core.capture.CaptureHealthRules
import com.expensetracker.core.capture.MONITORED_CHANNELS
import com.expensetracker.app.ui.onboarding.hasNotificationPostPermission
import com.expensetracker.app.ui.onboarding.hasSmsPermission
import com.expensetracker.app.ui.onboarding.isNotificationListenerEnabled
import com.expensetracker.app.ui.onboarding.isPaymentScreenReaderEnabled
import com.expensetracker.app.ui.settings.SettingsScreen
import com.expensetracker.app.ui.setup.SetupScreen
import com.expensetracker.app.ui.theme.ExpenseTrackerTheme
import com.expensetracker.app.ui.transactions.TransactionListScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class DeepLinkRequest(val transactionId: Long, val nonce: Long, val openSplit: Boolean = false)

/**
 * A [FragmentActivity] rather than a plain ComponentActivity because `BiometricPrompt` needs
 * one — it attaches to the activity's fragment manager so the system dialog survives rotation and
 * process-level interruptions. FragmentActivity *is* a ComponentActivity, so `setContent`,
 * `registerForActivityResult` and the navigation below all work exactly as before.
 */
class MainActivity : FragmentActivity() {

    private val openTransactionRequest = mutableStateOf<DeepLinkRequest?>(null)
    private var requestCounter = 0L

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { /* state re-read on resume */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readTransactionId(intent)

        // Keeps balances out of the task-switcher thumbnail, the one place real data can still be
        // seen while the app is locked. Narrower than FLAG_SECURE on purpose: FLAG_SECURE would
        // also block the user taking their own screenshots.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(false)
        }

        val factory = AppViewModelFactory(application as ExpenseTrackerApp)
        setContent {
            ExpenseTrackerTheme {
                // -------------------------------------------------------------------------
                // The app lock gate. Everything below it is the real UI, so it has to come
                // first and it has to start LOCKED: a gate that waited for the stored setting
                // before deciding would render the dashboard on the first frame and the lock on
                // the second, which is the data leak this exists to prevent. Starting locked and
                // relaxing once the setting is read can only err towards showing the lock.
                // -------------------------------------------------------------------------
                var locked by remember { mutableStateOf(true) }
                var lockEnabled by remember { mutableStateOf(true) }
                var lockMessage by remember { mutableStateOf<String?>(null) }
                // True from the moment the system dialog is asked for until it resolves. The
                // device-PIN fallback is a separate activity, so it takes this one through
                // onStop — without this flag, returning from a *successful* PIN entry would
                // immediately re-lock and prompt again, forever.
                var authInProgress by remember { mutableStateOf(false) }
                val capability = remember { AppLock.capability(this) }
                val appSettings = ExpenseTrackerApp.from(this).settingsRepository

                var smsGranted by remember { mutableStateOf(hasSmsPermission(this)) }
                var notifPostGranted by remember { mutableStateOf(hasNotificationPostPermission(this)) }
                var notifListenerEnabled by remember { mutableStateOf(isNotificationListenerEnabled(this)) }
                var screenReaderEnabled by remember { mutableStateOf(isPaymentScreenReaderEnabled(this)) }
                var unrestricted by remember { mutableStateOf(runsUnrestricted(this)) }
                // remember, or every recomposition subscribes to a brand-new flow.
                val heartbeatFlow = remember { CaptureHeartbeat.observe(this) }
                val heartbeats by heartbeatFlow.collectAsState(initial = emptyMap())

                fun requestUnlock() {
                    if (authInProgress) return
                    if (capability == LockCapability.NOTHING_ENROLLED) return
                    authInProgress = true
                    lockMessage = null
                    AppLock.authenticate(
                        activity = this,
                        capability = capability,
                        onSucceeded = {
                            authInProgress = false
                            locked = false
                        },
                        onFailed = { reason ->
                            authInProgress = false
                            lockMessage = reason.toString()
                        },
                    )
                }

                LaunchedEffect(Unit) {
                    lockEnabled = appSettings.appLockEnabled.first()
                    if (!lockEnabled) locked = false else requestUnlock()
                }

                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            smsGranted = hasSmsPermission(this@MainActivity)
                            notifPostGranted = hasNotificationPostPermission(this@MainActivity)
                            notifListenerEnabled = isNotificationListenerEnabled(this@MainActivity)
                            screenReaderEnabled = isPaymentScreenReaderEnabled(this@MainActivity)
                            unrestricted = runsUnrestricted(this@MainActivity)
                        }
                        // ON_STOP, not ON_PAUSE. Both fire when the app goes to the background or
                        // the screen turns off, which is what should re-lock; but ON_PAUSE also
                        // fires for things that leave the app in the foreground, and re-locking
                        // on those makes the app unusable.
                        if (event == Lifecycle.Event.ON_STOP && lockEnabled && !authInProgress) {
                            locked = true
                        }
                        // Coming back to the foreground while locked asks again immediately, so
                        // returning from another app or unlocking the phone re-authenticates
                        // rather than waiting for a tap.
                        if (event == Lifecycle.Event.ON_START && lockEnabled && locked) {
                            requestUnlock()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                if (lockEnabled && locked) {
                    LockScreen(
                        capability = capability,
                        message = lockMessage,
                        onUnlock = {
                            if (capability == LockCapability.NOTHING_ENROLLED) locked = false else requestUnlock()
                        },
                    )
                    return@ExpenseTrackerTheme
                }

                // The accessibility permission gets its own full screen, shown once, before the
                // user is ever sent to Android's toggle — it is a far more sensitive permission
                // than the others and Android's own warning for it is alarming and generic.
                // Sequenced after SMS so first run doesn't open with it; "Not now" is a real
                // answer and is remembered (see SettingsRepository.screenReaderPromptSeen).
                val promptSeen by appSettings.screenReaderPromptSeen.collectAsState(initial = true)
                val scope = rememberCoroutineScope()

                if (smsGranted && !promptSeen && !screenReaderEnabled) {
                    AccessibilityConsentScreen(
                        onDone = { scope.launch { appSettings.setScreenReaderPromptSeen(true) } },
                    )
                    return@ExpenseTrackerTheme
                }

                Column {
                    // Automatic capture is the whole point of this app, and it is silently dead
                    // without these permissions — which the user can revoke at any time — so the
                    // banner lives above the navigation rather than in a one-off onboarding flow.
                    PermissionsBanner(
                        smsGranted = smsGranted,
                        notificationPostGranted = notifPostGranted,
                        notificationListenerEnabled = notifListenerEnabled,
                        onRequestSms = {
                            permissionLauncher.launch(
                                arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS),
                            )
                        },
                        onRequestNotificationPost = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                            }
                        },
                    )
                    // The banner above asks for what is missing; this says whether what was
                    // granted is actually still working. They are different questions: a
                    // permission can read as granted in system settings while the service behind
                    // it has been stopped, and that is the case that used to fail in silence.
                    CaptureHealthCard(
                        health = captureHealth(
                            smsGranted = smsGranted,
                            notificationListenerEnabled = notifListenerEnabled,
                            screenReaderEnabled = screenReaderEnabled,
                            unrestricted = unrestricted,
                            heartbeats = heartbeats,
                        ),
                        onRequestSms = {
                            permissionLauncher.launch(
                                arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS),
                            )
                        },
                    )
                    AppNavigation(
                        factory = factory,
                        openTransactionRequest = openTransactionRequest.value,
                        onConsumeOpenTransaction = { openTransactionRequest.value = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readTransactionId(intent)
    }

    private fun readTransactionId(intent: Intent?) {
        // Early return rather than a chain of safe calls: it smart-casts `intent` to non-null for
        // the rest of the function, so every read below is a plain call.
        if (intent == null) return
        val id = intent.getLongExtra(EXTRA_OPEN_TRANSACTION_ID, -1L)
        if (id <= 0L) return

        // Both extras are read before either is removed. Removing the id first and then reading
        // the split flag happens to work, but it leaves the order load-bearing for no reason.
        val openSplit = intent.getBooleanExtra(EXTRA_OPEN_SPLIT, false)
        intent.removeExtra(EXTRA_OPEN_TRANSACTION_ID)
        intent.removeExtra(EXTRA_OPEN_SPLIT)

        openTransactionRequest.value = DeepLinkRequest(
            transactionId = id,
            nonce = ++requestCounter,
            openSplit = openSplit,
        )
    }

    companion object {
        const val EXTRA_OPEN_TRANSACTION_ID = "extra_open_transaction_id"

        /** Set by the notification's Split action, so the tap lands on the split dialog rather
         * than on the transaction's edit sheet. */
        const val EXTRA_OPEN_SPLIT = "extra_open_split"
    }
}

private object Routes {
    const val DASHBOARD = "dashboard"
    const val TRANSACTIONS = "transactions"
    const val TRANSACTIONS_WITH_ID = "transactions/{transactionId}?split={split}"
    const val ACCOUNTS = "accounts"
    const val FRIENDS = "friends"
    const val FAMILY = "family"
    const val SETTINGS = "settings"
    const val SETUP = "setup"
    const val SCREEN_READER = "screen_reader_consent"
    const val INCOME_PLAN = "income_plan"

    fun transactionDetail(id: Long, split: Boolean = false) = "transactions/$id?split=$split"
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
        navController.navigate(Routes.transactionDetail(request.transactionId, request.openSplit)) {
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
        // Swiping sideways moves between the five bottom-tab screens, the way it does between
        // Chats, Status and Calls. The gesture is attached here rather than rebuilding the
        // navigation graph as a pager, because every one of these screens scrolls vertically and
        // only the horizontal drag needs intercepting.
        val swipeIndex = topLevel.indexOf(current)
        NavHost(
            navController = navController,
            startDestination = Routes.DASHBOARD,
            modifier = Modifier
                .padding(innerPadding)
                .then(
                    if (swipeIndex >= 0) {
                        Modifier.pointerInput(swipeIndex) {
                            var dragged = 0f
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    // A deliberate swipe, not a stray finger on a list.
                                    val threshold = size.width * 0.18f
                                    val step = when {
                                        dragged <= -threshold -> 1
                                        dragged >= threshold -> -1
                                        else -> 0
                                    }
                                    dragged = 0f
                                    val next = swipeIndex + step
                                    if (step != 0 && next in topLevel.indices) {
                                        navController.navigate(topLevel[next]) { launchSingleTop = true }
                                    }
                                },
                                onDragCancel = { dragged = 0f },
                            ) { _, amount -> dragged += amount }
                        }
                    } else {
                        Modifier
                    },
                ),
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
                arguments = listOf(
                    navArgument("transactionId") { type = NavType.LongType },
                    navArgument("split") {
                        type = NavType.BoolType
                        defaultValue = false
                    },
                ),
            ) { entry ->
                TransactionListScreen(
                    factory = factory,
                    initialTransactionId = entry.arguments?.getLong("transactionId"),
                    openSplit = entry.arguments?.getBoolean("split") ?: false,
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
            composable(Routes.FAMILY) {
                FamilyScreen(
                    factory = factory,
                    onOpenIncomePlan = { navController.navigate(Routes.INCOME_PLAN) },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    factory = factory,
                    onOpenSetup = { navController.navigate(Routes.SETUP) },
                    // Goes to the explanation, not straight to Android's toggle. Jumping
                    // directly there drops the user onto a generic, alarming system warning
                    // with no statement of what this app actually reads — which is the one
                    // thing worth saying before they decide.
                    onOpenScreenReader = { navController.navigate(Routes.SCREEN_READER) },
                    onOpenIncomePlan = { navController.navigate(Routes.INCOME_PLAN) },
                )
            }
            composable(Routes.SCREEN_READER) {
                Column {
                    TextButton(onClick = { navController.popBackStack() }) { Text("← Back") }
                    AccessibilityConsentScreen(onDone = { navController.popBackStack() })
                }
            }
            composable(Routes.SETUP) {
                SetupScreen(
                    factory = factory,
                    onOpenIncomePlan = { navController.navigate(Routes.INCOME_PLAN) },
                )
            }
            composable(Routes.INCOME_PLAN) {
                IncomePlanScreen(
                    factory = factory,
                    onDone = { navController.popBackStack() },
                )
            }
        }
    }
}

/**
 * Each channel's permission state and heartbeat, turned into one verdict.
 *
 * Kept out of the composable so the mapping from "which permission belongs to which channel" is
 * readable in one place, rather than threaded through the UI.
 */
private fun captureHealth(
    smsGranted: Boolean,
    notificationListenerEnabled: Boolean,
    screenReaderEnabled: Boolean,
    unrestricted: Boolean,
    heartbeats: Map<CaptureChannel, Long>,
    nowMillis: Long = System.currentTimeMillis(),
): CaptureHealth = CaptureHealth(
    channels = MONITORED_CHANNELS.map { channel ->
        CaptureHealthRules.assess(
            channel = channel,
            permitted = when (channel) {
                CaptureChannel.BANK_MESSAGE -> smsGranted
                CaptureChannel.UPI_APP_NOTIFICATION -> notificationListenerEnabled
                CaptureChannel.PAYMENT_SCREEN -> screenReaderEnabled
                CaptureChannel.MANUAL -> true
            },
            lastHeardMillis = heartbeats[channel],
            nowMillis = nowMillis,
        )
    },
    runsUnrestricted = unrestricted,
)
