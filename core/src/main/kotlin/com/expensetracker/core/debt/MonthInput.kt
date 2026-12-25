package com.expensetracker.core.debt

import java.time.YearMonth

/**
 * Reads a month out of what someone types into a text field.
 *
 * It lives here, in the pure module, so it can be tested: a date parser that silently picks the
 * wrong month is the kind of bug that only shows up months into a plan, and an input screen is
 * exactly where a user types "3/2027", "03-2027" or "2027-03" and expects all three to work.
 *
 * Anything it cannot read confidently returns null. Guessing a month on the user's behalf would
 * put a wrong number into a plan they then trust.
 */
object MonthInput {

    private const val EARLIEST_YEAR = 1970
    private const val LATEST_YEAR = 2200

    fun parse(text: String?): YearMonth? {
        val parts = text?.trim()
            ?.split('/', '-', '.', ' ')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: return null
        if (parts.size != 2) return null

        val first = parts[0].toIntOrNull() ?: return null
        val second = parts[1].toIntOrNull() ?: return null

        // A four-digit-looking number is the year, whichever side it is on. Two numbers that
        // could both be months (3/4) are ambiguous, so month-first wins — that is what the field
        // asks for.
        val yearFirst = first > 12
        val year = if (yearFirst) first else second
        val month = if (yearFirst) second else first

        if (month !in 1..12) return null
        if (year !in EARLIEST_YEAR..LATEST_YEAR) return null
        return YearMonth.of(year, month)
    }

    /** The form the parser round-trips: what gets put back into the field when editing. */
    fun format(month: YearMonth): String =
        buildString {
            if (month.monthValue < 10) append('0')
            append(month.monthValue)
            append('/')
            append(month.year)
        }
}
