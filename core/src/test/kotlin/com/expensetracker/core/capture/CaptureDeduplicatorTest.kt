package com.expensetracker.core.capture

import com.expensetracker.core.capture.CaptureDeduplicator.Candidate
import com.expensetracker.core.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class CaptureDeduplicatorTest {

    private val base = 1_765_000_000_000L

    private fun candidate(
        id: Long = 1,
        amount: String = "250",
        type: TransactionType = TransactionType.DEBIT,
        channel: CaptureChannel = CaptureChannel.UPI_APP_NOTIFICATION,
        referenceId: String? = null,
        atMillis: Long = base,
    ) = Candidate(id, BigDecimal(amount), type, channel, referenceId, atMillis)

    private fun find(
        candidates: List<Candidate>,
        amount: String? = "250",
        type: TransactionType = TransactionType.DEBIT,
        channel: CaptureChannel = CaptureChannel.BANK_MESSAGE,
        referenceId: String? = null,
        arrivedAt: Long = base + 20_000,
    ) = CaptureDeduplicator.findSamePayment(
        candidates = candidates,
        incomingAmount = amount?.let { BigDecimal(it) },
        incomingType = type,
        incomingChannel = channel,
        incomingReferenceId = referenceId,
        arrivedAtMillis = arrivedAt,
    )

    // ---- the case this exists for -------------------------------------------------------------

    @Test
    fun `a bank SMS merges into the UPI notification already stored for the same debit`() {
        val notification = candidate(id = 7)
        assertEquals(notification, find(listOf(notification)))
    }

    @Test
    fun `and the other way round - a notification merges into a stored bank SMS`() {
        val sms = candidate(id = 7, channel = CaptureChannel.BANK_MESSAGE)
        assertEquals(sms, find(listOf(sms), channel = CaptureChannel.UPI_APP_NOTIFICATION))
    }

    @Test
    fun `a bank SMS merges into a provisional row written from a payment screen`() {
        val screen = candidate(id = 7, channel = CaptureChannel.PAYMENT_SCREEN, referenceId = "screen:PHONEPE:$base")
        assertEquals(screen, find(listOf(screen)))
    }

    @Test
    fun `a bank SMS with its own reference still merges into a provisional screen row`() {
        // A "screen:" reference is this app's own marker, not a bank's reference number. Treating
        // it as one made the SMS read the provisional row as a different payment and refuse to
        // merge -- leaving two rows for one payment, which is the pairing screen capture is for.
        val screen = candidate(
            id = 7,
            channel = CaptureChannel.PAYMENT_SCREEN,
            referenceId = "screen:PHONEPE:$base",
        )
        assertEquals(screen, find(listOf(screen), referenceId = "412233445566"))
    }

    @Test
    fun `a screen reference on the incoming signal is not treated as a real reference`() {
        val notification = candidate(id = 7)
        assertEquals(
            notification,
            find(
                listOf(notification),
                channel = CaptureChannel.PAYMENT_SCREEN,
                referenceId = "screen:PHONEPE:$base",
            ),
        )
    }

    // ---- the thing that must never happen: losing a real transaction --------------------------

    @Test
    fun `two separate payments of the same amount are never merged into one`() {
        // Paying 20 rupees twice at the same stall. Two notifications already stored; the first
        // bank SMS arrives. Ambiguous, so nothing merges and the SMS is stored on its own --
        // a visible duplicate beats a silently missing transaction.
        val first = candidate(id = 1, amount = "20", atMillis = base)
        val second = candidate(id = 2, amount = "20", atMillis = base + 90_000)
        assertNull(find(listOf(first, second), amount = "20"))
    }

    @Test
    fun `differing reference numbers prove two payments, not one`() {
        val stored = candidate(id = 1, referenceId = "412233445566")
        assertNull(find(listOf(stored), referenceId = "998877665544"))
    }

    @Test
    fun `two bank SMS of the same amount are two debits, not one reported twice`() {
        val stored = candidate(id = 1, channel = CaptureChannel.BANK_MESSAGE)
        assertNull(find(listOf(stored), channel = CaptureChannel.BANK_MESSAGE))
    }

    @Test
    fun `a hand-entered transaction is never merged away`() {
        val typedByHand = candidate(id = 1, channel = CaptureChannel.MANUAL)
        assertNull(find(listOf(typedByHand)))
    }

    @Test
    fun `a manual entry never merges into something else either`() {
        val stored = candidate(id = 1)
        assertNull(find(listOf(stored), channel = CaptureChannel.MANUAL))
    }

    // ---- reference numbers settle ambiguity ---------------------------------------------------

    @Test
    fun `a matching reference number merges even when several candidates are in the window`() {
        val wrong = candidate(id = 1, amount = "20", atMillis = base)
        val right = candidate(id = 2, amount = "20", atMillis = base + 60_000, referenceId = "412233445566")
        assertEquals(right, find(listOf(wrong, right), amount = "20", referenceId = "412233445566"))
    }

    @Test
    fun `a reference on the incoming signal rules out candidates carrying a different one`() {
        val other = candidate(id = 1, referenceId = "999999999999")
        val unlabelled = candidate(id = 2, atMillis = base + 1000)
        assertEquals(unlabelled, find(listOf(other, unlabelled), referenceId = "412233445566"))
    }

    @Test
    fun `a blank reference is treated as no reference`() {
        val stored = candidate(id = 1, referenceId = "")
        assertEquals(stored, find(listOf(stored), referenceId = "   "))
    }

    // ---- credits -----------------------------------------------------------------------------

    @Test
    fun `a credit notification and a credit SMS for one incoming payment merge`() {
        val notification = candidate(id = 7, type = TransactionType.CREDIT)
        assertEquals(
            notification,
            find(listOf(notification), type = TransactionType.CREDIT),
        )
    }

    @Test
    fun `a credit never merges into a debit of the same amount`() {
        // Sending someone 250 and being sent 250 back within the window are two transactions.
        val debit = candidate(id = 1, type = TransactionType.DEBIT)
        assertNull(find(listOf(debit), type = TransactionType.CREDIT))
    }

    // ---- windows and amounts ------------------------------------------------------------------

    @Test
    fun `a signal outside the window is a separate payment`() {
        val stored = candidate(atMillis = base)
        assertNull(find(listOf(stored), arrivedAt = base + CaptureDeduplicator.WINDOW_MILLIS + 1))
    }

    @Test
    fun `a signal at the edge of the window still merges`() {
        val stored = candidate(id = 7, atMillis = base)
        assertEquals(stored, find(listOf(stored), arrivedAt = base + CaptureDeduplicator.WINDOW_MILLIS))
    }

    @Test
    fun `a signal that arrived before the stored row still merges`() {
        // A fast bank can beat the UPI app's own notification.
        val stored = candidate(id = 7, atMillis = base)
        assertEquals(stored, find(listOf(stored), arrivedAt = base - 30_000))
    }

    @Test
    fun `differing decimal formatting still matches`() {
        val stored = candidate(id = 7, amount = "250.00")
        assertEquals(stored, find(listOf(stored), amount = "250"))
    }

    @Test
    fun `a different amount is never the same payment`() {
        assertNull(find(listOf(candidate(amount = "250")), amount = "251"))
    }

    @Test
    fun `a signal with no parsed amount never merges`() {
        assertNull(find(listOf(candidate()), amount = null))
    }

    @Test
    fun `nothing stored means nothing to merge into`() {
        assertNull(find(emptyList()))
    }

    // ---- channel derivation -------------------------------------------------------------------

    @Test
    fun `channels are derived from the fields a row already carries`() {
        assertEquals(CaptureChannel.BANK_MESSAGE, CaptureDeduplicator.channelOf("SBI", "412233445566"))
        assertEquals(CaptureChannel.BANK_MESSAGE, CaptureDeduplicator.channelOf("APGB", null))
        assertEquals(CaptureChannel.BANK_MESSAGE, CaptureDeduplicator.channelOf("IPPB", null))
        assertEquals(CaptureChannel.UPI_APP_NOTIFICATION, CaptureDeduplicator.channelOf("UPI App", null))
        assertEquals(CaptureChannel.MANUAL, CaptureDeduplicator.channelOf("Manual", null))
        assertEquals(
            CaptureChannel.PAYMENT_SCREEN,
            CaptureDeduplicator.channelOf("PhonePe", "screen:PHONEPE:1765000000000"),
        )
    }

    @Test
    fun `the screen reference prefix wins over the source label`() {
        // Provisional screen rows are labelled with the UPI app's display name, which must not
        // make them look like notification captures.
        assertEquals(
            CaptureChannel.PAYMENT_SCREEN,
            CaptureDeduplicator.channelOf("Paytm", "screen:PAYTM:1765000000000"),
        )
    }
}
