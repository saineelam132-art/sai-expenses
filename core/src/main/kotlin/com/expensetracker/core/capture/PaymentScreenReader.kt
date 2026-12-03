package com.expensetracker.core.capture

import java.math.BigDecimal

/**
 * What was read off a UPI app's payment-confirmation screen.
 *
 * [payee] is the name as the *app* displayed it — a human-readable merchant name far more often
 * than the raw VPA a bank SMS carries, which is the main reason this capture channel is worth
 * having at all (see [MerchantNameQuality]).
 */
data class PaymentScreenCapture(
    val app: UpiApp,
    val amount: BigDecimal,
    val payee: String?,
    val capturedAtMillis: Long,
)

/**
 * Reads a "payment successful" screen out of the **text** of a UPI app's accessibility node tree.
 *
 * No screenshot and no OCR anywhere in this path: Android already exposes every on-screen label
 * as a string, so the input here is just the list of those strings in tree order. That is faster
 * than image processing, needs no bitmap to be captured, and means there is never an image of the
 * user's payment screen in memory, on disk, or anywhere else.
 *
 * The recognition is unavoidably heuristic — these are three third-party apps whose layouts are
 * theirs to change — so it is built to **fail closed**. A screen must carry an explicit success
 * marker *and* a currency amount, and must carry none of the failure/pending/not-a-payment
 * markers, before anything is returned. A screen it doesn't recognise produces null, which costs
 * nothing (the bank SMS still gets captured on its own); a screen it recognises wrongly would put
 * a fabricated transaction in the ledger, which is the error worth being paranoid about.
 */
object PaymentScreenReader {

    /**
     * Phrases that mean "this payment went through". Matched against each line on its own rather
     * than the whole screen joined together, so a success word in one widget can't combine with an
     * amount in an unrelated one to invent a confirmation.
     *
     * Note what is deliberately *not* here: "paid to". It reads like a confirmation, but it is
     * also the heading on every row of a payment-history detail screen — accepting it would mean
     * scrolling through past payments silently re-captured them. It is treated purely as a payee
     * label (see [PAYEE_PREFIX_REGEX]).
     */
    private val SUCCESS_MARKERS = listOf(
        "payment successful",
        "payment success",
        "paid successfully",
        "successfully paid",
        "transaction successful",
        "transfer successful",
        "sent successfully",
        "money sent",
        "payment complete",
        "payment completed",
    )

    /**
     * Status chips that only mean "successful" when they are the entire line. Google Pay's
     * confirmation screen states the outcome as a bare "Completed" rather than a sentence, but
     * "completed" as a substring turns up in plenty of text that is not a payment confirmation.
     */
    private val SUCCESS_STATUS_LINES = setOf("completed", "success", "successful", "paid")

    /**
     * Any of these anywhere on the screen aborts the read, even if a success marker is also
     * present. "Payment failed" contains "payment", "autopay set up successfully" contains
     * "successfully" — the rejections have to win, and they are checked across the whole screen
     * rather than per line because the disqualifying word is often in a different widget from the
     * one that looks like a confirmation.
     */
    private val REJECT_MARKERS = listOf(
        "failed", "failure", "unsuccessful", "declined", "rejected", "cancelled", "canceled",
        "pending", "processing", "in progress", "awaiting", "will be credited", "try again",
        // A money *request* is not a payment, and neither is setting up a recurring mandate.
        "request sent", "requested money", "payment request", "autopay", "mandate", "e-mandate",
        "scheduled", "reminder",
        // A refund/cashback is money coming back in; capturing it here would log it as a spend.
        "refund", "refunded", "cashback received",
        // Money *arriving*. There is no payment screen on the receiving end of a UPI transfer
        // worth reading — an incoming payment is reported by the bank's SMS, which is the only
        // source for credits — and a received-money screen reaching this reader would be stored
        // as a debit, since that is the only type a screen capture is ever written as. Rejecting
        // it costs nothing and removes the possibility.
        "received", "money added", "added to wallet", "credited",
        // History and detail screens. These show a past payment with a success status on it, so
        // without this, opening the app's own transaction list would re-capture old payments.
        "transaction details", "payment details", "transaction history", "all transactions",
        "view all", "past transactions", "recent transactions",
    )

    /** Amount regex over a single line. Covers "₹1,250", "₹1,250.50", "Rs.1250", "INR 1,250". */
    private val AMOUNT_REGEX = Regex("""(?:₹|Rs\.?|INR)\s?([0-9][0-9,]*(?:\.[0-9]{1,2})?)""", RegexOption.IGNORE_CASE)

    /** A line that is *nothing but* an amount — how all three apps render the hero figure. */
    private val AMOUNT_ONLY_REGEX = Regex("""^\s*(?:₹|Rs\.?|INR)\s?([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*$""", RegexOption.IGNORE_CASE)

    /**
     * Lines whose amount is some *other* number on the screen — a balance, a reward, a fee. The
     * hero amount is never labelled with any of these, so a line that is, is skipped outright.
     */
    private val NON_PAYMENT_AMOUNT_LABELS = listOf(
        "balance", "bal.", "avl", "available", "cashback", "reward", "scratch", "saved", "savings",
        "fee", "charge", "convenience", "limit", "due", "outstanding", "wallet", "offer", "earn",
    )

    /** "To X", "Paid to X", "Sent to X", "Payment to X" — the payee on a confirmation screen. */
    private val PAYEE_PREFIX_REGEX = Regex(
        """^\s*(?:paid\s+to|payment\s+to|sent\s+to|transferred\s+to|to)\s*[:\-]?\s*(.+?)\s*$""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Button labels, section headings and provenance lines that are chrome rather than a payee.
     * Only consulted by the *fallback* payee guess; an explicit "Paid to X" never needs it.
     */
    private val CHROME_LINES = setOf(
        "done", "ok", "okay", "close", "back", "home", "share", "share receipt", "download",
        "download receipt", "view details", "details", "view history", "history", "help", "support",
        "contact support", "report an issue", "rate", "rate us", "add a note", "add note", "note",
        "split expense", "split", "split the bill", "pay again", "send again", "repeat",
        "transaction id", "upi transaction id", "utr", "utr no", "reference id", "google pay",
        "phonepe", "paytm", "upi", "today", "yesterday", "now", "just now", "debited from",
        "paid using", "paid by", "paid with", "powered by", "bank", "banking name", "to",
    )

    /** Longest plausible display name. Beyond this it's a sentence, not a payee. */
    private const val MAX_PAYEE_LENGTH = 60

    /**
     * @param packageName the package the screen belongs to; a package outside [UpiApp] is refused
     *   even if its text looks like a payment, since this reader has no business interpreting it.
     * @param lines every text and content-description string on the screen, in tree order.
     * @param nowMillis the capture time, passed in rather than read from the clock so this stays
     *   pure and testable.
     */
    fun read(packageName: String?, lines: List<String>, nowMillis: Long): PaymentScreenCapture? {
        val app = UpiApp.forPackage(packageName) ?: return null

        val cleaned = lines
            .map { it.replace(Regex("""\s+"""), " ").trim() }
            .filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return null

        val lowered = cleaned.map { it.lowercase() }
        if (lowered.any { line -> REJECT_MARKERS.any { line.contains(it) } }) return null
        val confirmed = lowered.any { line ->
            SUCCESS_MARKERS.any { line.contains(it) } || line.trimEnd('!', '.') in SUCCESS_STATUS_LINES
        }
        if (!confirmed) return null

        val amount = findAmount(cleaned) ?: return null
        return PaymentScreenCapture(
            app = app,
            amount = amount,
            payee = findPayee(cleaned),
            capturedAtMillis = nowMillis,
        )
    }

    /**
     * The amount that was paid. An amount-only line is taken first because that is how all three
     * apps render the figure the user actually sees; only if there is no such line does this fall
     * back to the first currency amount on a line that isn't labelled as something else.
     */
    private fun findAmount(lines: List<String>): BigDecimal? {
        val candidates = lines.filterNot { line ->
            val lower = line.lowercase()
            NON_PAYMENT_AMOUNT_LABELS.any { lower.contains(it) }
        }
        val heroLine = candidates.firstNotNullOfOrNull { AMOUNT_ONLY_REGEX.find(it) }
        val match = heroLine ?: candidates.firstNotNullOfOrNull { AMOUNT_REGEX.find(it) }
        val digits = match?.groupValues?.get(1)?.replace(",", "") ?: return null
        return runCatching { BigDecimal(digits) }.getOrNull()?.takeIf { it > BigDecimal.ZERO }
    }

    /**
     * The payee, preferring an explicitly labelled one ("Paid to Bangalore Iyengar Bakery") over a
     * guess. The fallback only fires when no label was found, and then takes the first line that
     * could plausibly be a name — which is why [CHROME_LINES] exists: without it the first
     * candidate on a PhonePe screen is the word "Done".
     */
    private fun findPayee(lines: List<String>): String? {
        for (line in lines) {
            val labelled = PAYEE_PREFIX_REGEX.find(line)?.groupValues?.get(1)?.trim()
            if (labelled != null && isPlausiblePayee(labelled)) return labelled
        }
        // Some layouts put the name on the line *after* a bare "To"/"Paid to" heading.
        lines.forEachIndexed { index, line ->
            val heading = line.lowercase().trimEnd(':')
            if (heading == "to" || heading == "paid to" || heading == "sent to") {
                val next = lines.getOrNull(index + 1)
                if (next != null && isPlausiblePayee(next)) return next
            }
        }
        // Last resort, when the screen labels nothing: the most name-like line rather than simply
        // the first. "first plausible line" was too weak — on a screen whose payee is below some
        // other text, it picked whatever happened to be higher up. Scoring by readability puts a
        // person's or shop's name ahead of stray single words and codes.
        return lines.filter { isPlausiblePayee(it) }
            .maxByOrNull { MerchantNameQuality.readability(it) }
    }

    private fun isPlausiblePayee(candidate: String): Boolean {
        val trimmed = candidate.trim()
        if (trimmed.length < 2 || trimmed.length > MAX_PAYEE_LENGTH) return false
        val lower = trimmed.lowercase()
        if (lower in CHROME_LINES) return false
        if (CHROME_LINES.any { lower.startsWith("$it ") || lower.startsWith("$it:") }) return false
        if (SUCCESS_MARKERS.any { lower.contains(it) }) return false
        if (lower.trimEnd('!', '.') in SUCCESS_STATUS_LINES) return false
        if (AMOUNT_REGEX.containsMatchIn(trimmed)) return false
        // The payment's own timestamp sits on its own line on all three apps' confirmation
        // screens, and it is the single most likely thing to be mistaken for a payee: it has
        // letters, it is not an amount and it is not a handle, so every other check here passes
        // it. Transactions filed under "03 December 2026 at 10:29 PM" are what this prevents.
        if (MerchantNameQuality.isDateOrTime(trimmed)) return false
        // Must contain at least one letter: rules out bare amounts, ids and ref numbers.
        if (trimmed.none { it.isLetter() }) return false
        // A transaction id or a bare phone number is not a name. A VPA *is* let through — it's a
        // poor name, but it's a real payee, and whether to prefer it over the SMS's own name is
        // [MerchantNameQuality]'s decision, not this function's.
        if (MerchantNameQuality.isRawHandle(trimmed) && !trimmed.contains('@')) return false
        return true
    }
}
