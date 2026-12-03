package com.expensetracker.core.capture

import java.math.BigDecimal
import kotlin.math.abs

/**
 * Decides whether a payment read off a UPI app's screen and a payment captured from an SMS or
 * notification are **the same payment**.
 *
 * They almost always are: paying a shop with PhonePe produces a success screen *and*, seconds to
 * minutes later, a bank SMS. Both are the same ₹250. Logging both would double every UPI
 * transaction the user makes, so exactly one row is kept — the one built from the SMS, which is
 * the authority on the amount, the account it left, and the reference number — with the screen
 * contributing only the thing it is better at: the payee's readable name.
 *
 * Matching is on amount and time, deliberately not on payee: the names are what disagree (that's
 * the point of merging them), so requiring them to agree would stop the merge in exactly the
 * cases it is for.
 */
object CaptureReconciler {

    /**
     * How far apart the two captures may be. Generous because the gap is the bank's to decide,
     * not the app's: the success screen appears the instant the UPI switch confirms, while the
     * bank's SMS goes through its own queue and an SMS gateway. Five minutes covers the delays
     * seen in practice without being long enough to collide with a genuinely separate payment.
     *
     * The collision risk this trades against is two distinct payments of the *same amount* within
     * five minutes — paying ₹20 twice at the same stall, say. That resolves safely: the first SMS
     * consumes the first pending capture, the second SMS consumes the second, and both rows keep
     * their improved name. The only loss would be if one of the pair never sent an SMS, which
     * leaves one provisional row flagged for review rather than a wrong figure.
     */
    const val MATCH_WINDOW_MILLIS: Long = 5 * 60 * 1000L

    /**
     * Amounts are compared numerically with a paisa tolerance rather than as text, so "250" from
     * a screen and "250.00" from an SMS match.
     */
    private const val AMOUNT_TOLERANCE = 0.01

    fun amountsMatch(a: BigDecimal?, b: BigDecimal?): Boolean {
        if (a == null || b == null) return false
        return abs(a.toDouble() - b.toDouble()) < AMOUNT_TOLERANCE
    }

    /** Whether [capture] and a message-sourced payment of [amount] at [atMillis] are one payment. */
    fun isSamePayment(capture: PaymentScreenCapture, amount: BigDecimal?, atMillis: Long): Boolean =
        amountsMatch(capture.amount, amount) &&
            abs(capture.capturedAtMillis - atMillis) <= MATCH_WINDOW_MILLIS

    /**
     * The best match among several pending captures: the closest in time, then the earliest
     * captured. Ordering matters when the user made two same-amount payments in the window — the
     * tie-break keeps the pairing stable instead of letting map iteration order decide it.
     */
    fun bestMatch(
        pending: List<PaymentScreenCapture>,
        amount: BigDecimal?,
        atMillis: Long,
    ): PaymentScreenCapture? = pending
        .filter { isSamePayment(it, amount, atMillis) }
        .minWithOrNull(
            compareBy({ abs(it.capturedAtMillis - atMillis) }, { it.capturedAtMillis }),
        )

    /**
     * Whether a pending capture has waited long enough with no matching message to be written as
     * a provisional transaction of its own. Past this point the SMS is assumed not to be coming —
     * some wallet-funded UPI payments genuinely never produce one — and the capture is recorded
     * rather than dropped, flagged for review so the user can confirm or delete it.
     */
    fun isOverdue(capture: PaymentScreenCapture, nowMillis: Long): Boolean =
        nowMillis - capture.capturedAtMillis > MATCH_WINDOW_MILLIS

    /**
     * Whether a freshly read screen is just the one already captured, still on display. A
     * window-content-changed event fires many times while a confirmation screen is up — on every
     * animation frame, every label that settles — so without this the same payment would be
     * captured dozens of times.
     *
     * Keyed on app, amount and payee rather than on time alone, so two genuinely different
     * payments in quick succession are still both seen.
     */
    fun isDuplicateOf(capture: PaymentScreenCapture, earlier: PaymentScreenCapture): Boolean =
        capture.app == earlier.app &&
            amountsMatch(capture.amount, earlier.amount) &&
            capture.payee?.trim()?.lowercase() == earlier.payee?.trim()?.lowercase() &&
            capture.capturedAtMillis - earlier.capturedAtMillis <= MATCH_WINDOW_MILLIS
}
