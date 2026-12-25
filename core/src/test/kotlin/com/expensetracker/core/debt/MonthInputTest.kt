package com.expensetracker.core.debt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.YearMonth

class MonthInputTest {

    @Test
    fun `reads month-first with a slash`() {
        assertEquals(YearMonth.of(2027, 3), MonthInput.parse("03/2027"))
        assertEquals(YearMonth.of(2027, 3), MonthInput.parse("3/2027"))
    }

    @Test
    fun `reads year-first, which is how a phone keyboard autofills a date`() {
        assertEquals(YearMonth.of(2027, 3), MonthInput.parse("2027-03"))
        assertEquals(YearMonth.of(2027, 11), MonthInput.parse("2027/11"))
    }

    @Test
    fun `tolerates the separators people actually type, and stray spaces`() {
        assertEquals(YearMonth.of(2031, 7), MonthInput.parse(" 07 . 2031 "))
        assertEquals(YearMonth.of(2031, 7), MonthInput.parse("07 2031"))
    }

    @Test
    fun `refuses a month that is not a month`() {
        assertNull(MonthInput.parse("13/2027"))
        assertNull(MonthInput.parse("0/2027"))
    }

    @Test
    fun `refuses a year outside anything plausible`() {
        assertNull(MonthInput.parse("03/1200"))
        assertNull(MonthInput.parse("03/9999"))
    }

    @Test
    fun `refuses what it cannot read rather than guessing`() {
        assertNull(MonthInput.parse(null))
        assertNull(MonthInput.parse(""))
        assertNull(MonthInput.parse("next March"))
        assertNull(MonthInput.parse("2027"))
        assertNull(MonthInput.parse("03/04/2027"))
    }

    @Test
    fun `round-trips its own formatting`() {
        listOf(YearMonth.of(2027, 1), YearMonth.of(2030, 12), YearMonth.of(2027, 9)).forEach { month ->
            assertEquals(month, MonthInput.parse(MonthInput.format(month)))
        }
    }

    @Test
    fun `formats a single-digit month with its leading zero`() {
        assertEquals("03/2027", MonthInput.format(YearMonth.of(2027, 3)))
        assertEquals("11/2027", MonthInput.format(YearMonth.of(2027, 11)))
    }
}
