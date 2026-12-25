package com.expensetracker.app.capture.screen

import android.content.Context
import android.util.Log
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.data.db.TransactionEntity
import com.expensetracker.app.diagnostics.CrashLog
import com.expensetracker.app.notify.TransactionNotifier
import com.expensetracker.app.worker.BudgetAlertChecker
import com.expensetracker.core.capture.CaptureReconciler
import com.expensetracker.core.capture.MerchantNameQuality
import com.expensetracker.core.capture.PaymentScreenCapture
import com.expensetracker.core.model.ParsedTransaction
import com.expensetracker.core.model.TransactionKind
import com.expensetracker.core.model.TransactionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps the three capture channels — bank SMS, UPI app notification, and now the payment screen
 * itself — from producing three rows for one payment.
 *
 * The rule, in one line: **one payment, one transaction, built from the best of what arrived.**
 * The message-sourced record wins on everything factual (amount, account, reference number,
 * balance) because that comes from the bank. The screen contributes only the payee's readable
 * name, which is the one field it is reliably better at.
 *
 * Both arrival orders happen, so both are handled:
 *  - **Screen first** (the usual case — the success screen appears the instant the UPI switch
 *    confirms, the bank's SMS goes through a gateway): the capture waits in
 *    [PendingScreenCaptureStore], and [mergeIntoParsed] hands its name to the message before the
 *    message is even categorized, so the categorizer sees "Bangalore Iyengar Bakery" rather than
 *    a VPA.
 *  - **Message first** (a fast bank, or the UPI app's own notification, which arrives in
 *    milliseconds): [onScreenCapture] looks for the row that already exists and renames it in
 *    place.
 *
 * And if no message ever comes — some wallet-funded UPI payments genuinely never produce one —
 * [flushOverdue] writes the capture as a provisional transaction rather than dropping it.
 */
object ScreenCaptureCoordinator {

    const val LOG_TAG = "PaymentScreen"

    /**
     * How long after the match window to run the overdue flush. The small margin matters: flushing
     * at exactly the window boundary races a message arriving on the last millisecond of it.
     */
    private const val FLUSH_DELAY_MILLIS = CaptureReconciler.MATCH_WINDOW_MILLIS + 10_000L

    /**
     * How far back to look for a provisional row when a message turns up *after* its capture was
     * already written off. Wider than the match window on purpose — by this point a provisional
     * row exists, so finding it is strictly better than leaving a duplicate on the books, and the
     * amount still has to match to the paisa.
     */
    private const val SUPERSEDE_WINDOW_MILLIS = 30 * 60 * 1000L

    /**
     * A payment screen was read. Either it belongs to a transaction that is already recorded (so
     * rename that one), or it is waiting for one (so queue it).
     */
    suspend fun onScreenCapture(context: Context, capture: PaymentScreenCapture) {
        try {
            val app = ExpenseTrackerApp.from(context)
            val dao = app.database.transactionDao()

            // The whole candidate list, not just the newest: more than one debit of this amount
            // in the window means the app cannot tell which one this screen belongs to, and
            // guessing would put one shop's name on another shop's transaction.
            val candidates = dao.findRecentByAmountAndType(
                typeName = TransactionType.DEBIT.name,
                amountValue = capture.amount.toDouble(),
                windowStartMillis = capture.capturedAtMillis - CaptureReconciler.MATCH_WINDOW_MILLIS,
                windowEndMillis = capture.capturedAtMillis + CaptureReconciler.MATCH_WINDOW_MILLIS,
            )

            val ownProvisional = candidates.firstOrNull { isScreenSourced(it) }
            if (ownProvisional != null) {
                // This payment's capture already gave up waiting and was written as a provisional
                // row. Re-reading the same screen — which happens if the confirmation is left on
                // display longer than the match window — must not write a second one, and the
                // queue can no longer stop it because the capture was removed when it flushed.
                Log.d(
                    LOG_TAG,
                    "already recorded as provisional txn #${ownProvisional.id}; " +
                        "ignoring re-read of ${capture.amount}",
                )
                return
            }

            val fromMessage = candidates.filterNot { isScreenSourced(it) }
            if (fromMessage.size > 1) {
                // Two same-amount debits already stored. One of them is almost certainly this
                // payment, so queuing would risk a duplicate, and renaming would risk relabelling
                // the wrong one. Doing nothing loses only the name improvement.
                Log.d(
                    LOG_TAG,
                    "${fromMessage.size} stored debits of ${capture.amount} in the window — " +
                        "too ambiguous to attribute this screen, skipping",
                )
                return
            }

            val existing = fromMessage.singleOrNull()
            if (existing != null) {
                // The message got here first. Nothing to queue — just improve the row it wrote.
                val updated = app.transactionRepository.applyBetterMerchantName(context, existing, capture.payee)
                Log.d(
                    LOG_TAG,
                    "merged into existing txn #${existing.id}: ${capture.amount} " +
                        "payee '${existing.merchant}' -> '${updated.merchant}'",
                )
                return
            }

            val queued = PendingScreenCaptureStore(context).addIfNew(capture)
            if (!queued) {
                Log.d(LOG_TAG, "ignored repeat read of the same screen: ${capture.amount} to ${capture.payee}")
                return
            }
            Log.d(LOG_TAG, "queued ${capture.amount} to '${capture.payee}' from ${capture.app.displayName}")
            scheduleFlush(app)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            CrashLog.record(context, "ScreenCaptureCoordinator.onScreenCapture", t)
        }
    }

    /**
     * Called for every freshly parsed message, before it is categorized or stored. If a screen
     * capture is waiting for this payment, it is consumed here and its payee name folded into the
     * parsed result — which is why this runs *before* categorization rather than after: the
     * categorizer and the merchant-learning store both key on the merchant name, so handing them
     * the readable one is the whole benefit.
     *
     * [arrivedAtMillis] is when the message reached the device, not the date it claims: several
     * banks date their SMS to the day only, which would put every message at midnight and match
     * nothing.
     */
    suspend fun mergeIntoParsed(
        context: Context,
        parsed: ParsedTransaction,
        arrivedAtMillis: Long,
    ): ParsedTransaction {
        return try {
            val match = PendingScreenCaptureStore(context).takeMatching(parsed.amount, arrivedAtMillis)
                ?: return parsed
            val better = MerchantNameQuality.preferred(parsed.merchant, match.payee)
            if (better == parsed.merchant) {
                Log.d(LOG_TAG, "matched screen capture to message; kept the message's name '${parsed.merchant}'")
                parsed
            } else {
                Log.d(LOG_TAG, "matched screen capture to message; '${parsed.merchant}' -> '$better'")
                parsed.copy(merchant = better)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            CrashLog.record(context, "ScreenCaptureCoordinator.mergeIntoParsed", t)
            parsed
        }
    }

    /**
     * Called after a message-sourced transaction has been stored, to clear up the case where its
     * capture had already been written off as provisional (the message arrived well outside the
     * match window). Removes the provisional row and keeps its name if it was the better one.
     */
    suspend fun supersedeProvisionalFor(context: Context, saved: TransactionEntity) {
        try {
            if (isScreenSourced(saved)) return
            // Only a debit that the pipeline read as plain spending can be the same payment a
            // confirmation screen showed. Without this, a credit or a self-transfer that happens
            // to be the same amount inside the window would delete a provisional row recording a
            // payment that really happened — losing it, which is the one outcome worth avoiding.
            if (saved.type != TransactionType.DEBIT || saved.kind != TransactionKind.EXPENSE) return
            val amount = saved.amount ?: return
            val app = ExpenseTrackerApp.from(context)
            val provisional = app.database.transactionDao().findProvisionalScreenCapture(
                amountValue = amount.toDouble(),
                windowStartMillis = saved.capturedAt - SUPERSEDE_WINDOW_MILLIS,
                windowEndMillis = saved.capturedAt + SUPERSEDE_WINDOW_MILLIS,
            ) ?: return

            app.transactionRepository.supersedeProvisional(context, provisional, saved)
            Log.d(LOG_TAG, "removed provisional txn #${provisional.id}, superseded by #${saved.id}")
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            CrashLog.record(context, "ScreenCaptureCoordinator.supersedeProvisionalFor", t)
        }
    }

    /**
     * Writes every capture that waited out its window with nothing to match. Also called at
     * process start, which is what makes the DataStore queue worth having: a capture that was
     * pending when the process was killed still becomes a transaction on the next launch instead
     * of vanishing.
     */
    suspend fun flushOverdue(context: Context) {
        try {
            val app = ExpenseTrackerApp.from(context)
            val overdue = PendingScreenCaptureStore(context).takeOverdue(System.currentTimeMillis())
            overdue.forEach { capture ->
                val saved = app.transactionRepository.recordScreenCapture(context, capture)
                // This was the gap behind "sometimes it notifies, sometimes it doesn't": a payment
                // seen ONLY on the confirmation screen -- no bank SMS, no app notification inside
                // the window -- was written silently, because the only call to the notifier lives
                // in the message pipeline this path never touches. It is also the case that most
                // deserves an alert: nothing cross-checked it, so it lands flagged for review and
                // the user needs to know it is waiting.
                TransactionNotifier.notify(context, saved)
                BudgetAlertChecker.checkAfterTransaction(context, saved)
                Log.d(
                    LOG_TAG,
                    "no message matched ${capture.amount} to '${capture.payee}' — " +
                        "wrote provisional txn #${saved.id} for review, and alerted",
                )
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            CrashLog.record(context, "ScreenCaptureCoordinator.flushOverdue", t)
        }
    }

    /** Re-arms the flush on the application scope. Cheap enough to do per capture: a pending queue
     * of more than a couple of entries is already unusual. */
    private fun scheduleFlush(app: ExpenseTrackerApp) {
        app.applicationScope.launch {
            delay(FLUSH_DELAY_MILLIS)
            flushOverdue(app)
        }
    }

    /** Rows this coordinator wrote itself, which must never be treated as a message's record. */
    private fun isScreenSourced(transaction: TransactionEntity): Boolean =
        transaction.referenceId?.startsWith("screen:") == true

    /** Exposed for the settings/diagnostics screen: whether anything is mid-reconciliation. */
    suspend fun hasPending(context: Context): Boolean = !PendingScreenCaptureStore(context).isEmpty()
}
