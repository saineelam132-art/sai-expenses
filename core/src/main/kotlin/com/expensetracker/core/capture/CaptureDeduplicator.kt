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

        val reference = incomingReferenceId?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith(SCREEN_REFERENCE_PREFIX) }
        if (reference != null) {
            plausible.firstOrNull { it.referenceId == reference }?.let { return it }
            val undisputed = plausible.filter {
                val ref = it.referenceId?.trim()
                ref.isNullOrEmpty() || ref.startsWith(SCREEN_REFERENCE_PREFIX)
            }
            return undisputed.minByOrNull { abs(it.capturedAtMillis - arrivedAtMillis) }
        }

        // Prefer matching against a provisional screen capture or UPI notification closest in time
        return plausible
            .sortedWith(
                compareBy<Candidate>(
                    { it.channel != CaptureChannel.PAYMENT_SCREEN },
                    { abs(it.capturedAtMillis - arrivedAtMillis) },
                ),
            )
            .firstOrNull()
    }

    private fun amountsMatch(a: BigDecimal?, b: BigDecimal?): Boolean {
        if (a == null || b == null) return false
        return abs(a.toDouble() - b.toDouble()) < AMOUNT_TOLERANCE
    }
}