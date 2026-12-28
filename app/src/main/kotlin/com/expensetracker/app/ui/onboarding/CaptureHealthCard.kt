package com.expensetracker.app.ui.onboarding

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.expensetracker.app.ui.theme.Caution
import com.expensetracker.app.ui.theme.Credit
import com.expensetracker.core.capture.CaptureChannel
import com.expensetracker.core.capture.CaptureHealth
import com.expensetracker.core.capture.ChannelHealth
import com.expensetracker.core.capture.ChannelState
import com.expensetracker.core.capture.label

/** Whether Android is allowed to stop this app's services to save battery. */
fun runsUnrestricted(context: Context): Boolean = runCatching {
    val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return@runCatching true
    power.isIgnoringBatteryOptimizations(context.packageName)
}.getOrDefault(true)

/**
 * Whether each capture channel is actually working, on the dashboard.
 *
 * This exists because the app used to fail silently. A payment made in an app the screen reader
 * is not scoped to, or after Android revoked accessibility on a reinstall, simply never appeared
 * — and nothing said so. You found out by noticing a missing row days later, which is the worst
 * possible way to learn it.
 *
 * It stays collapsed to one line while everything is fine, so it is not another permanent banner
 * to scroll past.
 */
@Composable
fun CaptureHealthCard(
    health: CaptureHealth,
    onRequestSms: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val troubled = health.troubled

    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = when {
                health.allChannelsOff -> MaterialTheme.colorScheme.errorContainer
                health.allWell -> MaterialTheme.colorScheme.surface
                else -> MaterialTheme.colorScheme.secondaryContainer
            },
        ),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    when {
                        health.allChannelsOff -> "Nothing is being captured"
                        health.allWell -> "Capture is working"
                        troubled.isEmpty() -> "Capture is working, with one note"
                        troubled.size == 1 -> "${troubled.first().channel.label} needs attention"
                        else -> "${troubled.size} capture channels need attention"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Hide" else "Check")
                }
            }

            if (health.allChannelsOff) {
                Text(
                    "Every way of catching a payment is switched off, so nothing will be logged " +
                        "until one is turned back on.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            if (expanded || !health.allWell) {
                health.channels.forEach { channel ->
                    ChannelRow(
                        health = channel,
                        onFix = { fixChannel(context, channel.channel, onRequestSms) },
                        showAction = expanded || channel.needsAttention,
                    )
                }

                if (!health.runsUnrestricted) {
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            StatusLine("Battery", "Restricted", Caution)
                            Text(
                                "Android may stop these services in the background, which is what " +
                                    "makes capture work some days and not others.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { openBatterySettings(context) }) { Text("Fix") }
                    }
                }
            }

            if (expanded) {
                HorizontalDivider()
                Text(
                    "Payment-screen reading only works inside PhonePe, Google Pay and Paytm. A " +
                        "payment made anywhere else is caught by SMS or by its app's notification, " +
                        "or not at all.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ChannelRow(
    health: ChannelHealth,
    onFix: () -> Unit,
    showAction: Boolean,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            StatusLine(health.channel.label, stateWord(health), stateColor(health))
            stateDetail(health)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (showAction && health.needsAttention) {
            TextButton(onClick = onFix) { Text("Fix") }
        }
    }
}

/** A dot, the channel's name and its state. The dot is never the only signal — the word is. */
@Composable
private fun StatusLine(label: String, state: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            state,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold,
            color = color,
        )
    }
}

private fun stateWord(health: ChannelHealth): String = when (health.state) {
    ChannelState.OFF -> "Switched off"
    ChannelState.NEVER_HEARD -> "On, nothing yet"
    ChannelState.QUIET -> "Silent"
    ChannelState.LIVE -> "Working"
}

@Composable
private fun stateColor(health: ChannelHealth): Color = when (health.state) {
    ChannelState.OFF -> MaterialTheme.colorScheme.error
    ChannelState.QUIET -> Caution
    ChannelState.NEVER_HEARD -> MaterialTheme.colorScheme.onSurfaceVariant
    ChannelState.LIVE -> Credit
}

private fun stateDetail(health: ChannelHealth): String? = when (health.state) {
    ChannelState.OFF -> when (health.channel) {
        CaptureChannel.BANK_MESSAGE -> "SMS permission is not granted."
        CaptureChannel.UPI_APP_NOTIFICATION -> "Notification access is not granted."
        CaptureChannel.PAYMENT_SCREEN ->
            "Not switched on in Accessibility. Reinstalling the app turns this off."
        CaptureChannel.MANUAL -> null
    }
    ChannelState.QUIET -> {
        val days = health.quietForDays ?: 0L
        "Nothing for $days days, though the permission looks fine. It may have been stopped."
    }
    ChannelState.NEVER_HEARD -> "Switched on, but it has not delivered anything yet."
    ChannelState.LIVE -> null
}

private fun fixChannel(context: Context, channel: CaptureChannel, onRequestSms: () -> Unit) {
    when (channel) {
        CaptureChannel.BANK_MESSAGE -> onRequestSms()
        CaptureChannel.UPI_APP_NOTIFICATION ->
            openSettings(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        CaptureChannel.PAYMENT_SCREEN ->
            openSettings(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        CaptureChannel.MANUAL -> Unit
    }
}

/**
 * The battery screen, falling back to this app's settings page.
 *
 * REQUEST_IGNORE_BATTERY_OPTIMIZATIONS would show a one-tap dialog, but it is a restricted
 * permission that gets apps pulled from Play, and this app does not need it: sending the user to
 * the page and letting them choose is both allowed and more honest.
 */
private fun openBatterySettings(context: Context) {
    val opened = openSettings(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    if (!opened) {
        openSettings(
            context,
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ),
        )
    }
}

/** Some OEM builds ship without one of these screens, and an unhandled intent crashes the app. */
private fun openSettings(context: Context, intent: Intent): Boolean = runCatching {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
}.getOrDefault(false)
