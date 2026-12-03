package com.expensetracker.core.capture

/**
 * Decides which of two names for the same payee is the better one to show and to learn from.
 *
 * This is the whole reason reading the payment screen is worth doing. A bank SMS for a UPI
 * payment usually names the payee by VPA — `grofers1paytm@hdfcbank`, `q81273746@ybl` — which is
 * useless as a label and useless to the merchant -> category learning store, because the next
 * payment to the same shop can arrive under a different handle. The UPI app's own screen shows
 * the name the merchant registered: "Bangalore Iyengar Bakery". Same payment, far better name.
 *
 * The rule is "prefer the more readable one", not "always prefer the screen": the screen is not
 * automatically better. A bank SMS that already says "SWIGGY" should not be overwritten by a
 * screen that only managed to show a VPA.
 */
object MerchantNameQuality {

    /** Longest alphanumeric run with no separators before a name reads as a machine identifier. */
    private const val MAX_OPAQUE_TOKEN_LENGTH = 12

    private val DIGIT_RUN = Regex("""\d{5,}""")

    /** "10:29 PM", "22:29". */
    private val CLOCK_TIME = Regex("""\b\d{1,2}:\d{2}\b""")

    /** "03/12/2026", "3-12-26". */
    private val NUMERIC_DATE = Regex("""\b\d{1,2}[/-]\d{1,2}[/-]\d{2,4}\b""")

    private val MONTH_WORDS = setOf(
        "jan", "january", "feb", "february", "mar", "march", "apr", "april", "may",
        "jun", "june", "jul", "july", "aug", "august", "sep", "sept", "september",
        "oct", "october", "nov", "november", "dec", "december",
    )

    /**
     * Whether a string is a date, a time, or both — "03 December 2026 at 10:29 PM".
     *
     * This exists because of a real bug: a UPI app's confirmation screen shows the payment's
     * timestamp on its own line, and the payee-of-last-resort rule happily picked it, so
     * transactions were filed under a date instead of the person paid. The date passed every
     * other check — it has letters, it isn't an amount, it isn't a handle.
     *
     * Deliberately narrow, so real names survive. "Cafe 1947" contains a year and stays a name;
     * only a clock time, a slashed date, or a month name sitting next to a number counts.
     */
    fun isDateOrTime(name: String?): Boolean {
        val trimmed = name?.trim()?.lowercase() ?: return false
        if (trimmed.isEmpty()) return false
        if (CLOCK_TIME.containsMatchIn(trimmed)) return true
        if (NUMERIC_DATE.containsMatchIn(trimmed)) return true
        val words = trimmed.split(Regex("""[^a-z0-9]+""")).filter { it.isNotBlank() }
        val hasMonth = words.any { it in MONTH_WORDS }
        // A month name alone could be a shop ("May Flower"); a month beside a number is a date.
        return hasMonth && words.any { it.toIntOrNull() != null }
    }

    /**
     * A handle rather than a name: a VPA, a bare phone number, a reference code. These carry no
     * information a person or the categorizer can use.
     */
    fun isRawHandle(name: String?): Boolean {
        val trimmed = name?.trim() ?: return false
        if (trimmed.isEmpty()) return false
        if (trimmed.contains('@')) return true
        // A timestamp is not a payee, however much it looks like words.
        if (isDateOrTime(trimmed)) return true
        // A phone number, with or without country code and separators.
        if (trimmed.none { it.isLetter() }) return true
        // One long unbroken token: "q81273746ybl", "UPIAR52839471".
        if (!trimmed.contains(' ') && trimmed.length > MAX_OPAQUE_TOKEN_LENGTH && DIGIT_RUN.containsMatchIn(trimmed)) {
            return true
        }
        return false
    }

    /**
     * How readable a name is, higher being better. Only ever compared against another score for
     * the same payee — the absolute number means nothing on its own.
     */
    fun readability(name: String?): Int {
        val trimmed = name?.trim() ?: return 0
        if (trimmed.isEmpty()) return 0
        if (isRawHandle(trimmed)) return 1

        var score = 2
        val words = trimmed.split(' ').filter { it.isNotBlank() }
        // Real names have words. "Bangalore Iyengar Bakery" beats "BANGALOREIYENGARBAKERY".
        score += (words.size - 1).coerceAtMost(4)
        // Mixed case reads as a name rather than a machine-shouted code.
        if (trimmed.any { it.isUpperCase() } && trimmed.any { it.isLowerCase() }) score += 2
        // Digits in a merchant name are almost always part of a handle fragment.
        if (trimmed.none { it.isDigit() }) score += 1
        return score
    }

    /**
     * The name to actually use, given what the message parser extracted and what the payment
     * screen displayed. Returns null only when neither side produced anything.
     *
     * Ties go to [fromMessage]: when both names are equally readable the bank's is kept, because
     * it is the one the rest of the pipeline (self-transfer detection, the Slice "is this me"
     * check) has always seen, and churning it for no gain would be a change with no upside.
     */
    fun preferred(fromMessage: String?, fromScreen: String?): String? {
        val message = fromMessage?.trim()?.takeIf { it.isNotEmpty() }
        val screen = fromScreen?.trim()?.takeIf { it.isNotEmpty() }
        if (message == null) return screen
        if (screen == null) return message
        return if (readability(screen) > readability(message)) screen else message
    }
}
