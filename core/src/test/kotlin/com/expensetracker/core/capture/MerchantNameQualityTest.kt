package com.expensetracker.core.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MerchantNameQualityTest {

    @Test
    fun `the exact case from the spec - a shop name beats a VPA`() {
        assertEquals(
            "Bangalore Iyengar Bakery",
            MerchantNameQuality.preferred(
                fromMessage = "grofers1paytm@hdfcbank",
                fromScreen = "Bangalore Iyengar Bakery",
            ),
        )
    }

    @Test
    fun `a VPA on screen never overwrites a real name from the SMS`() {
        assertEquals(
            "SWIGGY",
            MerchantNameQuality.preferred(fromMessage = "SWIGGY", fromScreen = "q81273746@ybl"),
        )
    }

    @Test
    fun `whichever side has a name is used when the other has none`() {
        assertEquals("Chai Point", MerchantNameQuality.preferred(null, "Chai Point"))
        assertEquals("Chai Point", MerchantNameQuality.preferred("Chai Point", null))
        assertEquals("Chai Point", MerchantNameQuality.preferred("   ", "Chai Point"))
        assertEquals("Chai Point", MerchantNameQuality.preferred("Chai Point", "  "))
    }

    @Test
    fun `nothing on either side yields nothing`() {
        assertNull(MerchantNameQuality.preferred(null, null))
        assertNull(MerchantNameQuality.preferred("", "   "))
    }

    @Test
    fun `a tie keeps the name the rest of the pipeline already knows`() {
        assertEquals(
            "Reliance Fresh",
            MerchantNameQuality.preferred(fromMessage = "Reliance Fresh", fromScreen = "Reliance Fresh"),
        )
        // Equally readable but different wording: still no reason to churn it.
        assertEquals(
            "Anand Sweets",
            MerchantNameQuality.preferred(fromMessage = "Anand Sweets", fromScreen = "Sweets Anand"),
        )
    }

    @Test
    fun `a spaced mixed-case name beats a shouted single token`() {
        assertEquals(
            "Bangalore Iyengar Bakery",
            MerchantNameQuality.preferred(fromMessage = "BANGALOREIYENGARBAKERY", fromScreen = "Bangalore Iyengar Bakery"),
        )
    }

    @Test
    fun `VPAs phone numbers and reference codes are all raw handles`() {
        assertTrue(MerchantNameQuality.isRawHandle("grofers1paytm@hdfcbank"))
        assertTrue(MerchantNameQuality.isRawHandle("q81273746@ybl"))
        assertTrue(MerchantNameQuality.isRawHandle("9876543210"))
        assertTrue(MerchantNameQuality.isRawHandle("+91 98765 43210"))
        assertTrue(MerchantNameQuality.isRawHandle("UPIAR52839471635"))
    }

    @Test
    fun `real names are not raw handles`() {
        assertFalse(MerchantNameQuality.isRawHandle("Bangalore Iyengar Bakery"))
        assertFalse(MerchantNameQuality.isRawHandle("SWIGGY"))
        assertFalse(MerchantNameQuality.isRawHandle("Cafe 1947"))
        assertFalse(MerchantNameQuality.isRawHandle("Chai Point"))
        assertFalse(MerchantNameQuality.isRawHandle(null))
        assertFalse(MerchantNameQuality.isRawHandle(""))
    }

    @Test
    fun `a short name with digits is not mistaken for an identifier`() {
        // "Hotel 7 Hills" and "Cafe 1947" are names; the opaque-token rule needs no spaces, real
        // length and a long digit run before it fires.
        assertFalse(MerchantNameQuality.isRawHandle("Hotel 7 Hills"))
        assertFalse(MerchantNameQuality.isRawHandle("Store24"))
    }

    @Test
    fun `a timestamp never replaces a real name from the SMS`() {
        // Defence in depth for the screen-reader bug: even if a date reaches this function, it
        // must never win against a payee the bank actually named.
        assertEquals(
            "Ganeshwar Reddy",
            MerchantNameQuality.preferred(
                fromMessage = "Ganeshwar Reddy",
                fromScreen = "03 December 2026 at 10:29 PM",
            ),
        )
        // And it must not beat even a VPA, which is at least a real payee.
        assertEquals(
            "ganeshwarreddy@ybl",
            MerchantNameQuality.preferred(
                fromMessage = "ganeshwarreddy@ybl",
                fromScreen = "03 December 2026 at 10:29 PM",
            ),
        )
    }

    @Test
    fun `dates and times are recognised, names are not`() {
        assertTrue(MerchantNameQuality.isDateOrTime("03 December 2026 at 10:29 PM"))
        assertTrue(MerchantNameQuality.isDateOrTime("03/12/2026"))
        assertTrue(MerchantNameQuality.isDateOrTime("22:29"))
        assertTrue(MerchantNameQuality.isDateOrTime("3 Dec 2026"))

        assertFalse(MerchantNameQuality.isDateOrTime("Ganeshwar Reddy"))
        assertFalse(MerchantNameQuality.isDateOrTime("Cafe 1947"))
        assertFalse(MerchantNameQuality.isDateOrTime("Bangalore Iyengar Bakery"))
        // A month name on its own is a perfectly good shop name.
        assertFalse(MerchantNameQuality.isDateOrTime("May Flower Restaurant"))
        assertFalse(MerchantNameQuality.isDateOrTime(null))
        assertFalse(MerchantNameQuality.isDateOrTime(""))
    }

    @Test
    fun `any name scores above a raw handle`() {
        assertTrue(MerchantNameQuality.readability("Chai Point") > MerchantNameQuality.readability("q81273746@ybl"))
        assertTrue(MerchantNameQuality.readability("SWIGGY") > MerchantNameQuality.readability("9876543210"))
        assertEquals(0, MerchantNameQuality.readability(null))
        assertEquals(0, MerchantNameQuality.readability(""))
    }
}
