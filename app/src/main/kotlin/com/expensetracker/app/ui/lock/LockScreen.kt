package com.expensetracker.app.ui.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * What is on screen while the app is locked.
 *
 * **This is composed instead of the app, never on top of it.** The caller returns early so that
 * the dashboard, the balance sheet and the transaction list are not in the composition at all
 * while this is showing — which is the only way to guarantee a balance never appears for a frame.
 * Drawing the real UI and overlaying a lock is the usual mistake: the overlay arrives a frame or
 * two late and the data is visible, and briefly visible is visible.
 *
 * It deliberately shows nothing but the app's name. No balance, no "last transaction", no count
 * of anything — a lock screen that leaks a figure is not a lock screen.
 *
 * [message] carries the reason a previous attempt ended (a cancel, a lockout after too many
 * failed fingerprints) so the screen explains itself rather than looking stuck.
 */
@Composable
fun LockScreen(
    capability: LockCapability,
    message: String?,
    onUnlock: () -> Unit,
) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "Expense Tracker",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                when (capability) {
                    LockCapability.BIOMETRIC_AND_CREDENTIAL -> "Locked"
                    LockCapability.CREDENTIAL_ONLY -> "Locked — no fingerprint set up on this phone"
                    LockCapability.NOTHING_ENROLLED -> "This phone has no screen lock"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )

            if (capability == LockCapability.NOTHING_ENROLLED) {
                // Nothing to authenticate against. Trapping the user here would make the app
                // unusable through no fault of their own, so say what to do and let them in.
                Text(
                    "Set a fingerprint, PIN or pattern in your phone's settings and the app will " +
                        "ask for it. Until then it can't lock itself — you can also switch the " +
                        "lock off under Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 16.dp),
                )
                Button(onClick = onUnlock, modifier = Modifier.padding(top = 24.dp)) {
                    Text("Continue")
                }
                return@Column
            }

            if (message != null) {
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }

            Button(onClick = onUnlock, modifier = Modifier.padding(top = 24.dp)) {
                Text(
                    when (capability) {
                        LockCapability.BIOMETRIC_AND_CREDENTIAL -> "Unlock"
                        else -> "Enter PIN"
                    },
                )
            }
        }
    }
}
