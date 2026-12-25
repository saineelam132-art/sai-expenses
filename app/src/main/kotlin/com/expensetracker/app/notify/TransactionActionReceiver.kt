package com.expensetracker.app.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.diagnostics.CrashLog
import com.expensetracker.core.model.Category
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Handles the quick-action buttons on a transaction notification, so tagging a payment costs one
 * tap from the lock screen instead of opening the app and finding the row.
 *
 * Runs on the main thread like any receiver, so the database work is handed to the application
 * scope — but [goAsync] is held until that work finishes. Without it, Android is free to kill the
 * process the moment `onReceive` returns, and the write would be lost about as often as it
 * landed. That is the whole subtlety of doing real work from a notification action.
 */
class TransactionActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val transactionId = intent.getLongExtra(EXTRA_TRANSACTION_ID, -1L)
        if (transactionId <= 0L) return

        val app = ExpenseTrackerApp.from(context.applicationContext)
        val pending = goAsync()

        app.applicationScope.launch(Dispatchers.IO) {
            try {
                when (intent.action) {
                    ACTION_CATEGORIZE -> applyCategory(app, context, transactionId, intent)
                    else -> Log.w(LOG_TAG, "ignoring unknown action ${intent.action}")
                }
            } catch (t: Throwable) {
                // A failed quick action must never take the process down — this runs from a
                // notification tap, with no UI to report to.
                CrashLog.record(context, "TransactionActionReceiver", t)
            } finally {
                // Always, on every path. A receiver that forgets this is killed by the system
                // after ten seconds with a dropped result.
                pending.finish()
            }
        }
    }

    private suspend fun applyCategory(
        app: ExpenseTrackerApp,
        context: Context,
        transactionId: Long,
        intent: Intent,
    ) {
        val categoryName = intent.getStringExtra(EXTRA_CATEGORY) ?: return
        val category = runCatching { Category.valueOf(categoryName) }.getOrNull() ?: run {
            Log.w(LOG_TAG, "unknown category '$categoryName' on a notification action")
            return
        }

        val transaction = app.database.transactionDao().getById(transactionId) ?: run {
            // The row can genuinely be gone: deleted, or merged away as a duplicate between the
            // notification being posted and the button being tapped.
            Log.w(LOG_TAG, "txn #$transactionId no longer exists; nothing to categorize")
            NotificationManagerCompat.from(context).cancel(transactionId.toInt())
            return
        }

        // The same call the Categorize dialog makes, so the merchant rule is learned and the
        // Investments special case still applies — a quick action must not be a second, subtly
        // different code path for the same decision.
        app.transactionRepository.correctCategory(context, transaction, category)
        Log.d(LOG_TAG, "txn #$transactionId categorized as ${category.displayName} from a notification")

        // The question has been answered, so the notification has done its job.
        NotificationManagerCompat.from(context).cancel(transactionId.toInt())
    }

    companion object {
        const val LOG_TAG = "TxnNotify"

        const val ACTION_CATEGORIZE = "com.expensetracker.app.action.CATEGORIZE"
        const val EXTRA_TRANSACTION_ID = "transaction_id"
        const val EXTRA_CATEGORY = "category"

        /**
         * The four categories offered on the notification. Chosen as the ones a payment most
         * often turns out to be, so the common case is one tap; anything else is still a tap away
         * in the app, via the notification body itself.
         */
        val QUICK_CATEGORIES = listOf(
            Category.FOOD_DINING,
            Category.TRAVEL_TRANSPORT,
            Category.BILLS_UTILITIES,
            Category.GROCERIES,
        )
    }
}
