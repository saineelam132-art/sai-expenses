package com.expensetracker.core.capture

import com.expensetracker.core.model.TransactionType
import java.math.BigDecimal
import kotlin.math.abs

/** Where a stored transaction came from. Derived from fields the row already carries, so this
 * needs no new column and no schema change. */
enum class CaptureChannel {
    /** A bank's own SMS — the authority on amount, account, reference number and balance. */
    BANK_MESSAGE,

    /** A UPI app's notification. Arrives in milliseconds but names no account and rarely a
     * reference. */
    UPI_APP_NOTIFICATION,

    /** Read off a UPI app's confirmation screen (see [PaymentScreenReader]). */
    PAYMENT_SCREEN,

    /** Typed in by the user. Never merged into or away: they meant it. */
    MANUAL,
}

/**
 * Stops one payment becoming several rows when more than one capture channel sees it.
 *
 * [CaptureReconciler] handles the payment-screen channel, which is special because its capture is
 * held in a queue before anything is stored. This handles the other pairing, which is the one
 * that happens on nearly every UPI payment and has nothing to do with the screen reader at all:
 * **a UPI app posts a notification and the bank sends an SMS, seconds apart, for the same debit.**
 * Both parse. Both would be stored. The screen-capture queue can only ever be claimed by whichever
 * of the two arrives first, so the other one still lands as a second row.
 *
 * ### Why the rule is deliberately conservative
 *
 * Amount and a time window alone are not enough here, and the asymmetry matters. Paying ₹20 twice
 * in five minutes at the same stall is an ordinary thing to do. Merging those two into one would
 * **lose a real transaction**, silently — whereas failing to merge leaves a duplicate, which is
 * visible on the transaction list and can be deleted. A duplicate is an annoyance; a missing
 * transaction is a wrong balance that nobody notices. So every tie is broken towards inserting:
 *
 *  - Both sides carrying a reference number that **differs** is proof of two payments, not one.
 *  - Both carrying the **same** reference number is proof of one payment — strongest evidence
 *    there is, and enough on its own.
 *  - More than one candidate still matching after that is **ambiguous**, so nothing is merged.
 *  - Two signals from the **same** channel are never merged: two bank SMS of the same amount are
 *    two debits, not one debit reported twice.
 *
 * The same logic covers credits, which only ever arrive by message — a credit notification and a
 * credit SMS for one incoming payment are the same duplicate problem.
 */
object CaptureDeduplicator {

    /** Source label used by the UPI app notification parser. */
    private const val UPI_APP_SOURCE = "UPI App"

    /** Source label used for hand-entered rows. */
    private const val MANUAL_SOURCE = "Manual"

    /** Reference prefix written on rows created from a payment screen. */
    private const val SCREEN_REFERENCE_PREFIX = "screen:"

    /**
     * How far apart two signals for the same payment may be. The same window
     * [CaptureReconciler.MATCH_WINDOW_MILLIS] uses, and for the same reason: the gap is the
     * bank's SMS gateway to decide, not the app's.
     */
    const val WINDOW_MILLIS: Long = CaptureReconciler.MATCH_WINDOW_MILLIS

    private const val AMOUNT_TOLERANCE = 0.01

    /** A stored row reduced to the fields this decision needs. */
    data class Candidate(
        val id: Long,
        val amount: BigDecimal?,
        val type: TransactionType,
        val channel: CaptureChannel,
        val referenceId: String?,
        val capturedAtMillis: Long,
    )

    fun channelOf(sourceLabel: String, referenceId: String?): CaptureChannel = when {
        referenceId?.startsWith(SCREEN_REFERENCE_PREFIX) == true -> CaptureChannel.PAYMENT_SCREEN
        sourceLabel == MANUAL_SOURCE -> CaptureChannel.MANUAL
        sourceLabel == UPI_APP_SOURCE -> CaptureChannel.UPI_APP_NOTIFICATION
        else -> CaptureChannel.BANK_MESSAGE
    }

    /**
     * The already-stored row that the incoming signal is a second report of, or null if it is a
     * payment of its own.
     *
     * @param arrivedAtMillis when the incoming signal reached the device — not the date it
     *   claims. Several banks date their SMS to the day only, which would put every message at
     *   midnight and match nothing.
     */
    fun findSamePayment(
        candidates: List<Candidate>,
        incomingAmount: BigDecimal?,
        incomingType: TransactionType,
        incomingChannel: CaptureChannel,
        incomingReferenceId: String?,
        arrivedAtMillis: Long,
    ): Candidate? {
        if (incomingAmount == null) return null // nothing concrete to match on
        if (incomingChannel == CaptureChannel.MANUAL) return null

        val plausible = candidates.filter { candidate ->
            candidate.channel != CaptureChannel.MANUAL &&
                // Two reports of one payment always come from different channels. Two signals
                // from the same channel are two payments.
                candidate.channel != incomingChannel &&
                candidate.type == incomingType &&
                amountsMatch(candidate.amount, incomingAmount) &&
                abs(candidate.capturedAtMillis - arrivedAtMillis) <= WINDOW_MILLIS
        }
        if (plausible.isEmpty()) return null

        val reference = incomingReferenceId?.takeIf { it.isNotBlank() }
        if (reference != null) {
            // A matching reference number settles it outright, however many candidates there are.
            plausible.firstOrNull { it.referenceId == reference }?.let { return it }
            // Anything carrying a *different* reference is a different payment, so drop those and
            // judge what is left on amount and time alone.
            val undisputed = plausible.filter { it.referenceId.isNullOrBlank() }
            return undisputed.singleOrNull()
        }

        // No reference on the incoming signal: merge only when there is exactly one candidate it
        // could possibly be.
        return plausible.singleOrNull()
    }

    private fun amountsMatch(a: BigDecimal?, b: BigDecimal?): Boolean {
        if (a == null || b == null) return false
        return abs(a.toDouble() - b.toDouble()) < AMOUNT_TOLERANCE
    }
}
