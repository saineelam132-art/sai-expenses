package com.expensetracker.core.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

/**
 * The screens here are written from the published layouts of PhonePe, Google Pay and Paytm, not
 * dumped off the user's own phone — so they pin the *rules* (a success marker plus an amount, a
 * labelled payee beats a guess, anything ambiguous returns null), not the exact wording of any
 * one app version. The service logs every line it read under the tag "PaymentScreen", which is
 * what makes a real screen that doesn't parse diagnosable and fixable here.
 */
class PaymentScreenReaderTest {

    private val now = 1_765_000_000_000L

    private fun phonePeSuccess() = listOf(
        "Payment Successful",
        "₹250",
        "Paid to Bangalore Iyengar Bakery",
        "Debited from SBI XXXX2436",
        "Transaction ID T2511291423456789",
        "Share",
        "Done",
    )

    @Test
    fun `reads amount and payee off a PhonePe success screen`() {
        val capture = PaymentScreenReader.read(UpiApp.PHONEPE.packageName, phonePeSuccess(), now)!!
        assertEquals(BigDecimal("250"), capture.amount)
        assertEquals("Bangalore Iyengar Bakery", capture.payee)
        assertEquals(UpiApp.PHONEPE, capture.app)
        assertEquals(now, capture.capturedAtMillis)
    }

    @Test
    fun `reads a Google Pay screen whose only status is a bare Completed chip`() {
        val capture = PaymentScreenReader.read(
            UpiApp.GOOGLE_PAY.packageName,
            listOf("₹1,250.50", "To Anand Sweets", "Completed", "12:04 pm", "View details"),
            now,
        )!!
        assertEquals(BigDecimal("1250.50"), capture.amount)
        assertEquals("Anand Sweets", capture.payee)
    }

    @Test
    fun `reads a Paytm screen that puts the payee on the line after the heading`() {
        val capture = PaymentScreenReader.read(
            UpiApp.PAYTM.packageName,
            listOf("Payment Successful!", "Rs.80", "Paid to", "Chai Point", "Home"),
            now,
        )!!
        assertEquals(BigDecimal("80"), capture.amount)
        assertEquals("Chai Point", capture.payee)
    }

    @Test
    fun `ignores a balance shown alongside the paid amount`() {
        val capture = PaymentScreenReader.read(
            UpiApp.PHONEPE.packageName,
            listOf("Payment Successful", "Available balance ₹4,310.00", "₹250", "Paid to Metro Cash"),
            now,
        )!!
        assertEquals(BigDecimal("250"), capture.amount)
    }

    @Test
    fun `ignores cashback and fee lines when picking the amount`() {
        val capture = PaymentScreenReader.read(
            UpiApp.PAYTM.packageName,
            listOf("Payment Successful", "₹120", "Paid to Reliance Fresh", "Cashback ₹5", "Convenience fee ₹2"),
            now,
        )!!
        assertEquals(BigDecimal("120"), capture.amount)
    }

    @Test
    fun `a failed payment is never captured`() {
        assertNull(
            PaymentScreenReader.read(
                UpiApp.PHONEPE.packageName,
                listOf("Payment Failed", "₹250", "Paid to Bangalore Iyengar Bakery", "Try again"),
                now,
            ),
        )
    }

    @Test
    fun `a pending payment is never captured`() {
        assertNull(
            PaymentScreenReader.read(
                UpiApp.GOOGLE_PAY.packageName,
                listOf("Payment pending", "₹250", "To Anand Sweets"),
                now,
            ),
        )
    }

    @Test
    fun `an autopay mandate confirmation is not a payment`() {
        assertNull(
            PaymentScreenReader.read(
                UpiApp.PHONEPE.packageName,
                listOf("Autopay set up successfully", "₹199", "Netflix"),
                now,
            ),
        )
    }

    @Test
    fun `a refund confirmation is not a spend`() {
        assertNull(
            PaymentScreenReader.read(
                UpiApp.PAYTM.packageName,
                listOf("Refund Successful", "₹250", "From Bangalore Iyengar Bakery"),
                now,
            ),
        )
    }

    @Test
    fun `browsing payment history does not re-capture past payments`() {
        // The thing that makes this dangerous is that a history row looks exactly like a fresh
        // confirmation: a payee, an amount, and a success status. The detail-screen heading is
        // what distinguishes them.
        assertNull(
            PaymentScreenReader.read(
                UpiApp.PHONEPE.packageName,
                listOf("Transaction details", "Paid to Bangalore Iyengar Bakery", "₹250", "Completed", "29 Nov 2025"),
                now,
            ),
        )
    }

    @Test
    fun `money arriving is never captured from a screen - credits come from SMS only`() {
        // A screen capture is always stored as a debit, so a received-money screen slipping
        // through would log incoming money as a spend. Credits are the SMS channel's job.
        assertNull(
            PaymentScreenReader.read(
                UpiApp.PHONEPE.packageName,
                listOf("Payment Successful", "₹500", "Received from Ravi"),
                now,
            ),
        )
        assertNull(
            PaymentScreenReader.read(
                UpiApp.PAYTM.packageName,
                listOf("Money added successfully", "₹500", "Added to wallet"),
                now,
            ),
        )
    }

    @Test
    fun `a screen with no success marker is not captured`() {
        assertNull(
            PaymentScreenReader.read(
                UpiApp.PHONEPE.packageName,
                listOf("Enter amount", "₹250", "To Bangalore Iyengar Bakery", "Pay"),
                now,
            ),
        )
    }

    @Test
    fun `a success marker with no amount is not captured`() {
        assertNull(
            PaymentScreenReader.read(
                UpiApp.PHONEPE.packageName,
                listOf("Payment Successful", "Paid to Bangalore Iyengar Bakery", "Done"),
                now,
            ),
        )
    }

    @Test
    fun `the payment timestamp is never mistaken for the payee`() {
        // The real bug, from a real screenshot: a 1 rupee payment to Ganeshwar Reddy was filed
        // under "03 December 2026 at 10:29 PM", because the timestamp line passed every check --
        // it has letters, it is not an amount, it is not a handle -- and the fallback took the
        // first line that did.
        val capture = PaymentScreenReader.read(
            UpiApp.PHONEPE.packageName,
            listOf(
                "Payment Successful",
                "\u20b91",
                "Ganeshwar Reddy",
                "03 December 2026 at 10:29 PM",
                "Transaction ID T2512032229456789",
                "Done",
            ),
            now,
        )!!
        assertEquals("Ganeshwar Reddy", capture.payee)
    }

    @Test
    fun `a timestamp is rejected even when it is the only line left`() {
        val capture = PaymentScreenReader.read(
            UpiApp.PHONEPE.packageName,
            listOf("Payment Successful", "\u20b91", "03 December 2026 at 10:29 PM", "Done"),
            now,
        )!!
        // Better no name at all than a date: the bank SMS can still supply the real one, and a
        // wrong name would outrank it.
        assertNull(capture.payee)
    }

    @Test
    fun `other date and time shapes are rejected too`() {
        listOf(
            "03/12/2026",
            "3-12-26",
            "22:29",
            "10:29 PM",
            "03 Dec 2026, 10:29 pm",
            "December 3, 2026",
        ).forEach { line ->
            val capture = PaymentScreenReader.read(
                UpiApp.PHONEPE.packageName,
                listOf("Payment Successful", "\u20b91", line, "Done"),
                now,
            )!!
            assertNull("expected '$line' to be rejected as a payee", capture.payee)
        }
    }

    @Test
    fun `a shop name that happens to contain a number survives`() {
        // The date rule must not take real names with it.
        val capture = PaymentScreenReader.read(
            UpiApp.PHONEPE.packageName,
            listOf("Payment Successful", "\u20b9250", "Cafe 1947", "Done"),
            now,
        )!!
        assertEquals("Cafe 1947", capture.payee)
    }

    @Test
    fun `the payee is found even when it is not the first plausible line`() {
        val capture = PaymentScreenReader.read(
            UpiApp.GOOGLE_PAY.packageName,
            listOf("Completed", "\u20b9250", "Banking name", "Ganeshwar Reddy", "Done"),
            now,
        )!!
        assertEquals("Ganeshwar Reddy", capture.payee)
    }

    @Test
    fun `a package outside the three UPI apps is refused`() {
        assertNull(PaymentScreenReader.read("com.whatsapp", phonePeSuccess(), now))
        assertNull(PaymentScreenReader.read(null, phonePeSuccess(), now))
    }

    @Test
    fun `a zero amount is not a payment`() {
        assertNull(
            PaymentScreenReader.read(
                UpiApp.PHONEPE.packageName,
                listOf("Payment Successful", "₹0", "Paid to Bangalore Iyengar Bakery"),
                now,
            ),
        )
    }

    @Test
    fun `chrome is never mistaken for a payee when no label is present`() {
        // "Money sent" confirms the payment but names nobody; everything else on this screen is a
        // button or an id. Capturing with no payee is correct — the SMS may still supply one.
        val capture = PaymentScreenReader.read(
            UpiApp.GOOGLE_PAY.packageName,
            listOf("Money sent", "₹500", "Done", "Share", "Transaction ID", "UPIAR52839471635"),
            now,
        )!!
        assertEquals(BigDecimal("500"), capture.amount)
        assertNull(capture.payee)
    }

    @Test
    fun `a VPA on screen is still returned as the payee`() {
        // Not a good name, but a real one. Whether to prefer it over the SMS's own name is
        // MerchantNameQuality's call, not the reader's.
        val capture = PaymentScreenReader.read(
            UpiApp.PHONEPE.packageName,
            listOf("Payment Successful", "₹250", "Paid to q81273746@ybl", "Done"),
            now,
        )!!
        assertEquals("q81273746@ybl", capture.payee)
    }

    @Test
    fun `extra whitespace and blank nodes are tolerated`() {
        val capture = PaymentScreenReader.read(
            UpiApp.PHONEPE.packageName,
            listOf("", "  Payment   Successful ", "   ", "₹ 250 ", "Paid to   Bangalore Iyengar Bakery  "),
            now,
        )!!
        assertEquals(BigDecimal("250"), capture.amount)
        assertEquals("Bangalore Iyengar Bakery", capture.payee)
    }

    @Test
    fun `an empty screen is not captured`() {
        assertNull(PaymentScreenReader.read(UpiApp.PHONEPE.packageName, emptyList(), now))
        assertNull(PaymentScreenReader.read(UpiApp.PHONEPE.packageName, listOf("", "   "), now))
    }
}
