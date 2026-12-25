package com.expensetracker.app.ui.setup

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.backup.DriveAuth
import com.expensetracker.app.backup.DriveFile
import com.expensetracker.app.backup.RestoreCheck
import com.expensetracker.app.ui.MainActivity
import kotlinx.coroutines.launch
import kotlin.system.exitProcess

/**
 * Offered at the very top of Setup, above the opening-balance fields.
 *
 * The placement is the point. Setup's first question is "how much cash do you have?", and a user
 * on a replacement phone who answers it has started building a second, parallel ledger — at which
 * point restoring means reconciling two sets of books. Asking first costs one card on screen and
 * saves exactly the mess this feature exists to prevent.
 *
 * It shows only when there is something to restore: an account signed in, a backup present, and
 * an otherwise empty database. Once there are transactions on this device, restoring would
 * silently discard them, so the offer disappears and the user has to ask for it in Settings.
 */
@Composable
fun RestoreFromBackupSection(hasLocalData: Boolean) {
    val context = LocalContext.current
    val app = remember(context) { ExpenseTrackerApp.from(context) }
    val scope = rememberCoroutineScope()
    val backupStatus by app.backupRepository.status.collectAsState(initial = null)

    var backup by remember { mutableStateOf<DriveFile?>(null) }
    var checking by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    val signInLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val email = DriveAuth.accountFromResult(result.data)?.email
        scope.launch {
            app.backupRepository.setAccount(email)
            if (email != null) {
                checking = true
                backup = app.backupRepository.findRestorableBackup()
                checking = false
            }
        }
    }

    val signedInEmail = backupStatus?.accountEmail

    // Look for a backup as soon as an account is known, so the card can say whether one exists
    // rather than making the user press something to find out.
    LaunchedEffect(signedInEmail) {
        if (signedInEmail != null && !hasLocalData) {
            checking = true
            backup = app.backupRepository.findRestorableBackup()
            checking = false
        }
    }

    if (hasLocalData && backup == null) return

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Coming from another phone?",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            when {
                signedInEmail == null -> {
                    Text(
                        "If you had this app on another phone and backed it up to Drive, sign in " +
                            "with the same Google account and everything comes back — transactions, " +
                            "accounts, loans, friends and settings. Do this before filling in " +
                            "balances below, or you'll end up with two sets of books.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = { signInLauncher.launch(DriveAuth.signInIntent(context)) }) {
                        Text("Sign in with Google to check for a backup")
                    }
                }

                checking -> Text("Looking for a backup in $signedInEmail…", style = MaterialTheme.typography.bodyMedium)

                backup == null -> Text(
                    "No backup found in $signedInEmail. Carry on filling in the sections below — " +
                        "from now on your data is backed up automatically.",
                    style = MaterialTheme.typography.bodyMedium,
                )

                restoring -> Text(
                    "Restoring… the app will close itself when it's done. Open it again and " +
                        "everything will be there.",
                    style = MaterialTheme.typography.bodyMedium,
                )

                else -> {
                    val found = backup!!
                    Text(
                        "Found a backup in $signedInEmail, ${found.sizeBytes / 1024} KB. " +
                            "Restoring replaces whatever is on this phone with it.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (hasLocalData) {
                        Text(
                            "This phone already has transactions on it. Restoring will discard " +
                                "them in favour of the backup.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Button(onClick = {
                        restoring = true
                        problem = null
                        scope.launch {
                            when (val outcome = app.backupRepository.restoreFromBackup(found)) {
                                is RestoreCheck.Ok -> restartApp(context)
                                is RestoreCheck.WrongSchemaVersion -> {
                                    restoring = false
                                    problem = "That backup was made by a NEWER version of the app " +
                                        "(backup version ${outcome.backupVersion}, this app is " +
                                        "${outcome.appVersion}), so it can't be read here — there " +
                                        "is no way to convert it backwards. Your backup is " +
                                        "untouched: update the app and try again. (Backups from " +
                                        "older versions restore fine; they're upgraded " +
                                        "automatically.)"
                                }
                                is RestoreCheck.Corrupt -> {
                                    restoring = false
                                    problem = "That backup could not be read: ${outcome.detail}"
                                }
                                RestoreCheck.NotOurDatabase -> {
                                    restoring = false
                                    problem = "That file isn't a backup from this app."
                                }
                            }
                        }
                    }) { Text("Restore from backup") }
                }
            }

            problem?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/**
 * Ends the process after a restore, having queued a fresh launch.
 *
 * Not optional and not laziness: Room holds the database file open and caches its contents, so
 * the file that was just swapped in only becomes the live database when a new process opens it.
 * Carrying on in this process would show the old data and could write it back over the restored
 * file. [exitProcess] after [Activity.finish] is the standard way to force the reopen.
 */
private fun restartApp(context: Context) {
    val intent = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    context.startActivity(intent)
    (context as? Activity)?.finish()
    exitProcess(0)
}
