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

    /**
     * A handle rather than a name: a VPA, a bare phone number, a reference code. These carry no
     * information a person or the categorizer can use.
     */
    fun isRawHandle(name: String?): Boolean {
        val trimmed = name?.trim() ?: return false
        if (trimmed.isEmpty()) return false
        if (trimmed.contains('@')) return true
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
