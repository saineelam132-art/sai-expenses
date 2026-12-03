package com.expensetracker.core.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class CaptureReconcilerTest {

    private val base = 1_765_000_000_000L

    private fun capture(
        amount: String,
        payee: String? = "Bangalore Iyengar Bakery",
        atMillis: Long = base,
        app: UpiApp = UpiApp.PHONEPE,
    ) = PaymentScreenCapture(app, BigDecimal(amount), payee, atMillis)

    @Test
    fun `screen capture and bank SMS seconds apart are one payment`() {
        assertTrue(CaptureReconciler.isSamePayment(capture("250"), BigDecimal("250"), base + 20_000))
    }

    @Test
    fun `differing decimal formatting still matches`() {
        assertTrue(CaptureReconciler.isSamePayment(capture("250"), BigDecimal("250.00"), base + 1000))
    }

    @Test
    fun `a bank SMS that arrives late but inside the window still matches`() {
        val almost = base + CaptureReconciler.MATCH_WINDOW_MILLIS - 1
        assertTrue(CaptureReconciler.isSamePayment(capture("250"), BigDecimal("250"), almost))
    }

    @Test
    fun `an SMS past the window is a separate payment`() {
        val tooLate = base + CaptureReconciler.MATCH_WINDOW_MILLIS + 1
        assertFalse(CaptureReconciler.isSamePayment(capture("250"), BigDecimal("250"), tooLate))
    }

    @Test
    fun `an SMS that arrived before the screen appeared still matches`() {
        // Ordering is not guaranteed — a fast bank beats the animation on the confirmation screen.
        assertTrue(CaptureReconciler.isSamePayment(capture("250"), BigDecimal("250"), base - 30_000))
    }

    @Test
    fun `a different amount is never the same payment`() {
        assertFalse(CaptureReconciler.isSamePayment(capture("250"), BigDecimal("251"), base))
    }

    @Test
    fun `a message with no amount parsed never matches`() {
        assertFalse(CaptureReconciler.isSamePayment(capture("250"), null, base))
    }

    @Test
    fun `payees are allowed to disagree - that is what the merge is for`() {
        // The SMS says the VPA, the screen says the shop. Same payment.
        assertTrue(CaptureReconciler.isSamePayment(capture("250", payee = "Bangalore Iyengar Bakery"), BigDecimal("250"), base))
    }

    @Test
    fun `two same-amount payments in the window pair with the nearer SMS each`() {
        val first = capture("20", payee = "Chai Point", atMillis = base)
        val second = capture("20", payee = "Juice Stall", atMillis = base + 90_000)
        val pending = listOf(first, second)

        assertEquals(first, CaptureReconciler.bestMatch(pending, BigDecimal("20"), base + 10_000))
        assertEquals(second, CaptureReconciler.bestMatch(pending, BigDecimal("20"), base + 100_000))
    }

    @Test
    fun `bestMatch returns nothing when no pending capture fits`() {
        assertNull(CaptureReconciler.bestMatch(listOf(capture("250")), BigDecimal("400"), base))
        assertNull(CaptureReconciler.bestMatch(emptyList(), BigDecimal("250"), base))
    }

    @Test
    fun `a capture becomes overdue only after the window has fully elapsed`() {
        val c = capture("250")
        assertFalse(CaptureReconciler.isOverdue(c, base))
        assertFalse(CaptureReconciler.isOverdue(c, base + CaptureReconciler.MATCH_WINDOW_MILLIS))
        assertTrue(CaptureReconciler.isOverdue(c, base + CaptureReconciler.MATCH_WINDOW_MILLIS + 1))
    }

    @Test
    fun `the same screen read twice while it is still up is a duplicate`() {
        val first = capture("250", atMillis = base)
        val again = capture("250", atMillis = base + 400)
        assertTrue(CaptureReconciler.isDuplicateOf(again, first))
    }

    @Test
    fun `payee comparison for duplicates ignores case and padding`() {
        val first = capture("250", payee = "Bangalore Iyengar Bakery", atMillis = base)
        val again = capture("250", payee = "  bangalore iyengar bakery ", atMillis = base + 200)
        assertTrue(CaptureReconciler.isDuplicateOf(again, first))
    }

    @Test
    fun `two payees without names at the same amount are treated as one screen`() {
        val first = capture("250", payee = null, atMillis = base)
        val again = capture("250", payee = null, atMillis = base + 300)
        assertTrue(CaptureReconciler.isDuplicateOf(again, first))
    }

    @Test
    fun `a different payee at the same amount is not a duplicate`() {
        val first = capture("20", payee = "Chai Point", atMillis = base)
        val other = capture("20", payee = "Juice Stall", atMillis = base + 1000)
        assertFalse(CaptureReconciler.isDuplicateOf(other, first))
    }

    @Test
    fun `a different app at the same amount is not a duplicate`() {
        val first = capture("250", app = UpiApp.PHONEPE, atMillis = base)
        val other = capture("250", app = UpiApp.PAYTM, atMillis = base + 1000)
        assertFalse(CaptureReconciler.isDuplicateOf(other, first))
    }

    @Test
    fun `the same payment made again much later is not a duplicate`() {
        val first = capture("250", atMillis = base)
        val later = capture("250", atMillis = base + CaptureReconciler.MATCH_WINDOW_MILLIS + 1)
        assertFalse(CaptureReconciler.isDuplicateOf(later, first))
    }
}
