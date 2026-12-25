package com.expensetracker.core.capture

import com.expensetracker.core.model.TransactionType
import java.math.BigDecimal
import kotlin.math.abs

enum class CaptureChannel {
    BANK_MESSAGE,
    UPI_APP_NOTIFICATION,
    PAYMENT_SCREEN,
    MANUAL,
}

object CaptureDeduplicator {

    private const val UPI_APP_SOURCE = "UPI App"
    private const val MANUAL_SOURCE = "Manual"
    private const val SCREEN_REFERENCE_PREFIX = "screen:"

    const val WINDOW_MILLIS: Long = CaptureReconciler.MATCH_WINDOW_MILLIS
    private const val AMOUNT_TOLERANCE = 0.01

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
     * Finds an existing row representing the same payment across different capture channels
     * (e.g., UPI notification + Bank SMS, or provisional Payment Screen + delayed Bank SMS).
     */
    fun findSamePayment(
        candidates: List<Candidate>,
        incomingAmount: BigDecimal?,
        incomingType: TransactionType,
        incomingChannel: CaptureChannel,
        incomingReferenceId: String?,
        arrivedAtMillis: Long,
    ): Candidate? {
        if (incomingAmount == null) return null
        if (incomingChannel == CaptureChannel.MANUAL) return null

        val plausible = candidates.filter { candidate ->
            candidate.channel != CaptureChannel.MANUAL &&
                candidate.channel != incomingChannel &&
                candidate.type == incomingType &&
                amountsMatch(candidate.amount, incomingAmount) &&
                abs(candidate.capturedAtMillis - arrivedAtMillis) <= WINDOW_MILLIS
        }
        if (plausible.isEmpty()) return null

        // A "screen:" reference is this app's own provisional marker, not a bank's reference
        // number, so it must not be treated as one at either end of the comparison. Without this,
        // a bank SMS carrying a real reference would read a provisional screen row as "a
        // different payment" and never merge with it — which is exactly the pairing the screen
        // capture exists to support.
        val reference = incomingReferenceId?.trim()
            ?.takeIf { it.isNotEmpty() && !it.startsWith(SCREEN_REFERENCE_PREFIX) }

        if (reference != null) {
            // A matching reference number settles it outright, however many candidates there are.
            plausible.firstOrNull { it.referenceId == reference }?.let { return it }
            // Anything carrying a *different* real reference is a different payment, so drop
            // those and judge what is left on amount and time alone.
            val undisputed = plausible.filter {
                val ref = it.referenceId?.trim()
                ref.isNullOrEmpty() || ref.startsWith(SCREEN_REFERENCE_PREFIX)
            }
            return undisputed.singleOrNull()
        }

        // No reference to go on: merge only when there is exactly one candidate this could be.
        //
        // Picking the closest match instead of refusing looks reasonable and is not: two 20-rupee
        // payments at the same stall within the window are two candidates, and choosing one of
        // them merges a real transaction out of existence. A duplicate row is visible on the
        // transaction list and can be deleted; a transaction that silently vanished is a wrong
        // balance nobody notices. Every tie breaks towards inserting.
        //
        // The cost is a narrow case: one payment seen on all three channels leaves two candidates
        // and so is not merged, producing one extra row to delete. That is the trade accepted
        // here, and it is the safe direction.
        return plausible.singleOrNull()
    }

    private fun amountsMatch(a: BigDecimal?, b: BigDecimal?): Boolean {
        if (a == null || b == null) return false
        return abs(a.toDouble() - b.toDouble()) < AMOUNT_TOLERANCE
    }
}
