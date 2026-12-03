package com.expensetracker.app.ui.onboarding

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.TextUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.expensetracker.app.capture.screen.PaymentScreenAccessibilityService
import com.expensetracker.core.capture.UpiApp

/**
 * Whether the payment-screen reader is currently switched on in system settings.
 *
 * Read from [Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES] rather than from
 * `AccessibilityManager.getEnabledAccessibilityServiceList`, because the latter reflects services
 * matching a feedback type and can disagree with what the user actually toggled. The stored value
 * is a colon-separated list of `package/class` entries.
 */
fun isPaymentScreenReaderEnabled(context: Context): Boolean {
    val expected = "${context.packageName}/${PaymentScreenAccessibilityService::class.java.name}"
    val enabled = runCatching {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
    }.getOrNull() ?: return false

    val splitter = TextUtils.SimpleStringSplitter(':')
    splitter.setString(enabled)
    for (entry in splitter) {
        if (entry.equals(expected, ignoreCase = true)) return true
    }
    return false
}

/**
 * The one-time explanation shown **before** the user is sent to Android's Accessibility settings.
 *
 * This is a deliberately heavier screen than the SMS/notification prompts get, because the
 * permission is heavier. Android's own accessibility toggle shows a generic and frankly alarming
 * warning about full device control, and the honest response to that is not to talk the user past
 * it but to say exactly what this service does and does not do, before they ever see it — so the
 * system's warning reads as the boilerplate it is rather than as a surprise.
 *
 * Nothing here is marketing: every claim on this screen is enforced somewhere in code or in the
 * manifest, and the file that enforces it is named in a comment next to the claim.
 */
@Composable
fun AccessibilityConsentScreen(onDone: () -> Unit) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Read payment screens", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        Text(
            "Bank messages name a shop by its UPI handle — things like " +
                "\"grofers1paytm@hdfcbank\". That is unreadable, and it changes between payments, " +
                "so tagging it once teaches the app nothing.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "Your UPI app already shows the real name on its \"Payment Successful\" screen. " +
                "With this turned on, the app reads that name and uses it instead — so " +
                "\"Bangalore Iyengar Bakery\" shows up as the shop it is, and once you tag it " +
                "Food & Dining, every later payment there is tagged for you.",
            style = MaterialTheme.typography.bodyMedium,
        )

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("What it can see", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                // Enforced by android:packageNames in res/xml/accessibility_service_config.xml,
                // which the system applies before any event reaches the app.
                Bullet(
                    "Only these three apps: " +
                        UpiApp.entries.joinToString(", ") { it.displayName } + ". Android does not " +
                        "pass it anything from any other app — not your messages, not your bank " +
                        "app, not your browser.",
                )
                // Enforced by PaymentScreenReader, which returns nothing unless the screen carries
                // both a success marker and an amount.
                Bullet(
                    "Inside those apps, only the payment confirmation screen. Anything else is " +
                        "checked, found not to be a payment, and discarded.",
                )
                // Enforced by the absence of canTakeScreenshot in the service config, and by there
                // being no image-handling code in the capture path at all.
                Bullet(
                    "Text only — never a screenshot. It reads the words Android already keeps " +
                        "for each label on screen. No picture of your payment screen is ever taken.",
                )
                Bullet("It never taps, types or swipes anything for you.")
                // The only network path in the app is backup/, which uploads the processed
                // database (with the raw-message column blanked) and nothing else.
                Bullet(
                    "Nothing it reads is sent anywhere. The only thing this app ever uploads is " +
                        "your Drive backup, which is the finished transaction list — not screen " +
                        "text, and not the original messages.",
                )
            }
        }

        Text(
            "On the next screen, find \"Expense Tracker\" in the list and switch it on. Android " +
                "will show its standard warning about accessibility services — that text is the " +
                "same for every app that uses this permission, including screen readers.",
            style = MaterialTheme.typography.bodyMedium,
        )

        Spacer(Modifier.height(4.dp))
        Button(
            onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                onDone()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Open Accessibility settings") }

        TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text("Not now")
        }

        Text(
            "Skipping this changes nothing else: bank SMS and UPI notifications are still " +
                "captured. You only lose the readable shop names.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Bullet(text: String) {
    Row(Modifier.fillMaxWidth()) {
        Text("•  ", style = MaterialTheme.typography.bodyMedium)
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth())
    }
}
