package com.expensetracker.app.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.expensetracker.app.backup.BackupStatus
import com.expensetracker.app.backup.DriveAuth
import com.expensetracker.app.ui.AppViewModelFactory
import com.expensetracker.app.ui.lock.AppLock
import com.expensetracker.app.ui.lock.LockCapability
import com.expensetracker.app.ui.onboarding.isPaymentScreenReaderEnabled
import com.expensetracker.core.model.Category
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.YearMonth

@Composable
fun SettingsScreen(
    factory: AppViewModelFactory,
    onOpenSetup: () -> Unit = {},
    onOpenScreenReader: () -> Unit = {},
    onOpenIncomePlan: () -> Unit = {},
) {
    val viewModel: SettingsViewModel = viewModel(factory = factory)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val threshold by viewModel.largeTransactionThreshold.collectAsState()
    val weeklySummaryEnabled by viewModel.weeklySummaryEnabled.collectAsState()
    val encryptedBackupEnabled by viewModel.encryptedBackupEnabled.collectAsState()
    val budgets by viewModel.budgets.collectAsState()

    LazyColumn(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Which build is actually installed. Without this there was no way to tell a fresh
        // install from the one already on the phone, so a build that silently failed looked
        // exactly like a build that changed nothing.
        item {
            val version = remember {
                runCatching {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName
                }.getOrNull() ?: "unknown"
            }
            Text(
                "App version $version",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item { SectionTitle("Debt payoff plan") }
        item {
            Text(
                "The Family tab's payoff plan is built from the income and living cost you enter " +
                    "here, not from your past transactions. Edit it whenever your income changes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onOpenIncomePlan) { Text("Income and living cost") }
        }
        item {
            val amber by viewModel.ratioAmber.collectAsState()
            val red by viewModel.ratioRed.collectAsState()
            Text(
                "Interest warnings",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "A debt is flagged when its interest passes these shares of what was borrowed. " +
                    "The right line depends on the loan, not on arithmetic: a tenth gone on " +
                    "interest is alarming over six months and unremarkable over five years.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("Amber at ${(amber * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = amber.toFloat(),
                onValueChange = { viewModel.setRatioThresholds(it.toDouble(), red) },
                valueRange = 0.02f..0.60f,
                steps = 28,
            )
            Text("Red at ${(red * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = red.toFloat(),
                onValueChange = { viewModel.setRatioThresholds(amber, it.toDouble()) },
                // Red never sits below amber; the repository clamps it, and so does the slider,
                // because a red line under the amber one would stop amber ever showing.
                valueRange = 0.02f..1.00f,
                steps = 48,
            )
        }

        item { HorizontalDivider() }
        item { SectionTitle("Automatic capture") }
        item {
            val screenReaderOn = isPaymentScreenReaderEnabled(context)
            Text(
                if (screenReaderOn) {
                    "Payment-screen reading is on. UPI payments are logged with the shop's real " +
                        "name instead of its UPI handle."
                } else {
                    "Payment-screen reading is off. UPI payments are still captured from bank " +
                        "SMS, but under handles like \"grofers1paytm@hdfcbank\" rather than shop names."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onOpenScreenReader) {
                Text(if (screenReaderOn) "About payment-screen reading" else "Set up payment-screen reading")
            }
        }

        item { HorizontalDivider() }
        item { SectionTitle("Backup to Google Drive") }
        item {
            val status by viewModel.backupStatus.collectAsState()
            val signInLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult(),
            ) { result ->
                viewModel.onGoogleAccountPicked(DriveAuth.accountFromResult(result.data)?.email)
            }
            BackupSection(
                status = status,
                onSignIn = { signInLauncher.launch(DriveAuth.signInIntent(context)) },
                onSignOut = viewModel::signOutOfBackup,
                onBackUpNow = viewModel::backUpNow,
                onToggle = viewModel::setDriveBackupEnabled,
            )
        }

        item { HorizontalDivider() }
        item { SectionTitle("App lock") }
        item {
            val lockEnabled by viewModel.appLockEnabled.collectAsState()
            val capability = remember { AppLock.capability(context) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Ask for fingerprint or PIN each time")
                Switch(checked = lockEnabled, onCheckedChange = viewModel::setAppLockEnabled)
            }
            Text(
                when (capability) {
                    LockCapability.BIOMETRIC_AND_CREDENTIAL ->
                        "Uses your fingerprint, with your phone's PIN or pattern as a fallback."
                    LockCapability.CREDENTIAL_ONLY ->
                        "No fingerprint is enrolled on this phone, so the app asks for your PIN, " +
                            "pattern or password instead."
                    LockCapability.NOTHING_ENROLLED ->
                        "This phone has no screen lock set up, so there is nothing for the app to " +
                            "ask for. Set a fingerprint or PIN in your phone's settings and this " +
                            "starts working — until then the lock lets you straight through."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Capturing transactions in the background keeps working while the app is locked.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item { HorizontalDivider() }
        item { SectionTitle("Alert thresholds") }
        item {
            var thresholdText by remember(threshold) { mutableStateOf(threshold.toPlainString()) }
            OutlinedTextField(
                value = thresholdText,
                onValueChange = { thresholdText = it },
                label = { Text("Large transaction threshold (₹)") },
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(onClick = {
                thresholdText.toBigDecimalOrNull()?.let { viewModel.setLargeTransactionThreshold(it) }
            }) { Text("Save threshold") }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Weekly summary notification")
                Switch(checked = weeklySummaryEnabled, onCheckedChange = viewModel::setWeeklySummaryEnabled)
            }
        }

        item {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Encrypted backup (optional)")
                    Switch(checked = encryptedBackupEnabled, onCheckedChange = viewModel::setEncryptedBackupEnabled)
                }
                Text(
                    "Off by default — all data stays local. When enabled, use \"Export CSV\" below; " +
                        "a fully automatic encrypted device backup is on the roadmap (see README).",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        item { HorizontalDivider() }
        item { SectionTitle("Budgets (per month, per sector)") }
        items(Category.entries.filter { it != Category.UNCATEGORIZED }) { category ->
            val existing = budgets.firstOrNull { it.category == category }
            var text by remember(existing?.monthlyLimit) { mutableStateOf(existing?.monthlyLimit?.toPlainString() ?: "") }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(category.displayName, modifier = Modifier.padding(top = 12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("₹/month") },
                    modifier = Modifier.padding(start = 8.dp),
                    trailingIcon = {
                        TextButton(onClick = { text.toBigDecimalOrNull()?.let { viewModel.setBudget(category, it) } }) {
                            Text("Save")
                        }
                    },
                )
            }
        }

        item { HorizontalDivider() }
        item { SectionTitle("Export") }
        item {
            var monthText by remember { mutableStateOf(YearMonth.now().toString()) }
            var exportError by remember { mutableStateOf<String?>(null) }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    OutlinedTextField(
                        value = monthText,
                        onValueChange = { monthText = it },
                        label = { Text("Month (YYYY-MM), blank = all time") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                exportError = null
                                val month = runCatching { YearMonth.parse(monthText) }.getOrNull()
                                val uri = viewModel.exportCsv(month, category = null)
                                if (uri != null) {
                                    context.startActivity(
                                        Intent.createChooser(
                                            com.expensetracker.app.export.CsvExporter.shareIntent(uri),
                                            "Export transactions",
                                        ),
                                    )
                                } else {
                                    exportError = "Export failed — check the diagnostic log in Settings for details."
                                }
                            }
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text("Export CSV") }
                    exportError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        item { HorizontalDivider() }
        item { SectionTitle("Diagnostics") }
        item {
            var noLogYet by remember { mutableStateOf(false) }
            Column {
                TextButton(onClick = {
                    val intent = com.expensetracker.app.diagnostics.CrashLog.shareIntent(context)
                    if (intent != null) {
                        context.startActivity(Intent.createChooser(intent, "Share diagnostic log"))
                    } else {
                        noLogYet = true
                    }
                }) { Text("Share diagnostic log") }
                if (noLogYet) {
                    Text(
                        "No errors logged yet — nothing to share.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

private fun String.toBigDecimalOrNull(): BigDecimal? = try {
    BigDecimal(this)
} catch (_: NumberFormatException) {
    null
}

@Composable
private fun BackupSection(
    status: BackupStatus,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onBackUpNow: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Back up to Drive")
            Switch(checked = status.enabled, onCheckedChange = onToggle)
        }

        if (status.accountEmail == null) {
            Text(
                "Sign in with Google to keep a private copy of your data in your own Drive, so a " +
                    "lost or wiped phone doesn't lose it. This is only for the backup — it has " +
                    "nothing to do with your bank or UPI accounts, and no financial login is " +
                    "involved.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onSignIn) { Text("Sign in with Google") }
            return@Column
        }

        Text(
            "Account: ${status.accountEmail}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Last backed up: ${formatBackupTime(status.lastSuccessMillis)}",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
        )

        val attempt = status.lastAttemptMillis
        if (attempt != null && (status.lastSuccessMillis == null || attempt > status.lastSuccessMillis)) {
            Text(
                "Last tried: ${formatBackupTime(attempt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (status.configuredButNeverSucceeded) {
            Text(
                "No backup has completed yet. If this stays empty, press Back up now and check " +
                    "the message below.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        status.lastError?.let { error ->
            Text(
                "Last problem: $error",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Row {
            TextButton(onClick = onBackUpNow) { Text("Back up now") }
            TextButton(onClick = onSignOut) { Text("Sign out") }
        }

        Text(
            "The backup lives in a hidden folder in your Drive that only this app can see — it " +
                "won't show up among your files. It contains everything, original bank " +
                "messages included, so a restore brings back the full record.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatBackupTime(millis: Long?): String {
    if (millis == null) return "never"
    val elapsed = System.currentTimeMillis() - millis
    val minutes = elapsed / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes ${if (minutes == 1L) "minute" else "minutes"} ago"
        minutes < 24 * 60 -> {
            val hours = minutes / 60
            "$hours ${if (hours == 1L) "hour" else "hours"} ago"
        }
        else -> {
            val days = minutes / (24 * 60)
            "$days ${if (days == 1L) "day" else "days"} ago"
        }
    }
}