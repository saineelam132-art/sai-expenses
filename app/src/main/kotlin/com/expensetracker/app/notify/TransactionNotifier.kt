package com.expensetracker.app.notify

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.expensetracker.app.data.db.TransactionEntity
import com.expensetracker.app.data.db.sectorLabel
import com.expensetracker.app.ui.MainActivity
import com.expensetracker.core.model.TransactionType
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

/**
 * Fires the "instant notification after every transaction" requirement.
 *
 * ### Why this actively prunes what it has posted
 *
 * Android caps how many notifications one package may have **active** at once — 50 in AOSP
 * (`NotificationManagerService.MAX_PACKAGE_NOTIFICATIONS`), and lower on several OEM builds. Past
 * the cap, `notify()` does not throw and does not return a failure: the post is **silently
 * dropped**, with nothing but a line in logcat the app never sees.
 *
 * This notifier used to give every transaction its own notification id and never cancel any of
 * them. `setAutoCancel(true)` only clears a notification the user *taps*, so for anyone who
 * leaves them sitting in the shade they accumulate, one per captured transaction, until the cap
 * is reached — at which point transaction alerts stop dead and stay stopped, while capture itself
 * carries on working normally. That is the "it worked for about sixteen transactions and then
 * silently stopped" failure exactly.
 *
 * So each post is now followed by [pruneOldest], which keeps at most [MAX_OUTSTANDING] of this
 * app's transaction notifications alive and cancels the oldest beyond that. The app can never
 * reach the system cap under its own steam. They are also grouped, so the shade shows one bundle
 * rather than a wall.
 *
 * Everything that can silently swallow a notification now logs under [LOG_TAG] — the previous
 * version had three such paths and none of them said anything.
 */
object TransactionNotifier {

    const val LOG_TAG = "TxnNotify"

    /**
     * How many transaction notifications this app keeps in the shade. Well under any OEM's cap,
     * and more than enough to glance back over the last few captures — the transaction list is
     * where history belongs, not the notification shade.
     */
    private const val MAX_OUTSTANDING = 8

    /** Groups transaction alerts so the shade collapses them into one bundle. */
    private const val GROUP_KEY = "com.expensetracker.app.TRANSACTIONS"

    private val inr: NumberFormat = NumberFormat.getCurrencyInstance(Locale("en", "IN"))

    fun notify(context: Context, transaction: TransactionEntity) {
        val amountText = transaction.amount?.let { formatAmount(it) } ?: "an amount we couldn't read"
        val merchantText = transaction.merchant ?: "an unknown payee"
        val balanceText = transaction.availableBalance?.let { " Balance: ${formatAmount(it)}." } ?: ""

        val title: String
        val body: String
        val channel: String

        if (transaction.needsReview) {
            title = "Transaction needs review"
            body = "$amountText ${verb(transaction.type)} — couldn't confidently parse or categorize this one. Tap to review."
            channel = NotificationChannels.TRANSACTIONS
        } else if (transaction.isLargeTransaction) {
            title = "Large transaction: $amountText"
            body = "$amountText ${verb(transaction.type)} at $merchantText — categorized under " +
                "${transaction.sectorLabel}.$balanceText Tap to confirm the category."
            channel = NotificationChannels.LARGE_TRANSACTIONS
        } else {
            title = "$amountText ${verb(transaction.type)}"
            body = "At $merchantText — categorized under ${transaction.sectorLabel}.$balanceText"
            channel = NotificationChannels.TRANSACTIONS
        }

        val contentIntent = PendingIntent.getActivity(
            context,
            transaction.id.toInt(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_TRANSACTION_ID, transaction.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.stat_notify_chat) // replace with a branded icon asset
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(
                if (transaction.isLargeTransaction) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT,
            )
            .setAutoCancel(true)
            .setGroup(GROUP_KEY)
            .setContentIntent(contentIntent)
            .build()

        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) {
            // Silent before. This is a real, user-visible state — notifications turned off for the
            // app, or the channel blocked — and without a line here it is indistinguishable from
            // a bug in the capture pipeline.
            Log.w(LOG_TAG, "notifications are disabled for this app; skipping alert for txn #${transaction.id}")
            return
        }

        // Prune *before* posting, so the new one is never the post that trips the cap.
        pruneOldest(context, keep = MAX_OUTSTANDING - 1)

        try {
            manager.notify(transaction.id.toInt(), notification)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted on API 33+. The transaction is still saved.
            Log.w(LOG_TAG, "POST_NOTIFICATIONS not granted; alert for txn #${transaction.id} not shown", e)
            return
        }

        verifyPosted(context, transaction.id.toInt())
    }

    /**
     * Cancels this app's oldest transaction notifications so at most [keep] remain, leaving room
     * for the one about to be posted.
     *
     * `getActiveNotifications` returns only this app's own notifications, and only those still in
     * the shade — so this cannot touch anything else, and a notification the user already swiped
     * away simply isn't in the list.
     */
    private fun pruneOldest(context: Context, keep: Int) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val mine = runCatching {
            manager.activeNotifications
                .filter { it.notification?.group == GROUP_KEY }
                .sortedBy { it.postTime }
        }.getOrElse {
            // Some OEM builds restrict this. Losing the prune is survivable; crashing a capture
            // over a notification is not.
            Log.w(LOG_TAG, "could not read active notifications to prune", it)
            return
        }

        val excess = mine.size - keep
        if (excess <= 0) return
        Log.d(LOG_TAG, "pruning $excess of ${mine.size} outstanding transaction notifications")
        mine.take(excess).forEach { runCatching { manager.cancel(it.id) } }
    }

    /**
     * Confirms the post actually landed.
     *
     * The whole point: `notify()` succeeding tells us nothing, because a dropped post looks
     * identical to a delivered one from the caller's side. Reading the shade back is the only way
     * the app can know, and this is the line that would have made the original failure obvious
     * within minutes instead of days.
     */
    private fun verifyPosted(context: Context, id: Int) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val landed = runCatching {
            manager.activeNotifications.any { it.id == id }
        }.getOrElse { return }

        if (landed) {
            Log.d(LOG_TAG, "posted alert for txn #$id")
        } else {
            Log.e(
                LOG_TAG,
                "alert for txn #$id was accepted but is NOT in the shade — the system dropped it. " +
                    "Usually means this app is at its active-notification cap.",
            )
        }
    }

    private fun verb(type: TransactionType): String = when (type) {
        TransactionType.DEBIT -> "spent"
        TransactionType.CREDIT -> "received"
        TransactionType.UNKNOWN -> "recorded"
    }

    private fun formatAmount(amount: BigDecimal): String = inr.format(amount)
}
