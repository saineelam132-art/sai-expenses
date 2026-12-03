package com.expensetracker.app.data.repository

import android.content.Context
import com.expensetracker.app.accounting.LedgerPostingEngine
import com.expensetracker.app.accounting.TypeInferenceEngine
import com.expensetracker.app.backup.BackupWorker
import com.expensetracker.app.data.db.AccountDao
import com.expensetracker.app.data.db.AccountEntity
import com.expensetracker.app.data.db.CustomCategoryDao
import com.expensetracker.app.data.db.CustomCategoryEntity
import com.expensetracker.app.data.db.TransactionDao
import com.expensetracker.app.data.db.TransactionEntity
import com.expensetracker.core.capture.MerchantNameQuality
import com.expensetracker.core.capture.PaymentScreenCapture
import com.expensetracker.core.categorize.CategoryEngine
import com.expensetracker.core.model.Category
import com.expensetracker.core.model.ParseConfidence
import com.expensetracker.core.model.ParsedTransaction
import com.expensetracker.core.model.TransactionKind
import com.expensetracker.core.model.TransactionType
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class TransactionRepository(
    private val transactionDao: TransactionDao,
    private val accountDao: AccountDao,
    private val categoryEngine: CategoryEngine,
    private val typeInferenceEngine: TypeInferenceEngine,
    private val ledgerPostingEngine: LedgerPostingEngine,
    private val customCategoryDao: CustomCategoryDao,
) {
    /**
     * Queues a Drive backup after a write that changed the ledger.
     *
     * Called at the *end* of each mutating method rather than from a database trigger, so it
     * reflects "a change the user would be upset to lose" rather than every incidental write.
     * It only enqueues WorkManager work: no network, no disk beyond that, and nothing that can
     * fail the operation it follows.
     */
    private fun requestBackup(context: Context) = BackupWorker.scheduleAfterChange(context)
    /**
     * Runs a freshly parsed message through categorization + kind inference, persists it, posts
     * its accounting effect to the ledger, and updates the account's running balance if the
     * message carried one. Returns the saved row (with its generated id) so the caller can fire
     * the instant notification.
     */
    suspend fun recordTransaction(context: Context, parsed: ParsedTransaction, largeTransactionThreshold: BigDecimal): TransactionEntity {
        val categorization = categoryEngine.categorize(parsed.merchant)
        val accountId = accountIdFor(parsed)

        val amount = parsed.amount
        val isLarge = amount != null &&
            parsed.type == TransactionType.DEBIT &&
            amount >= largeTransactionThreshold

        val draft = TransactionEntity(
            amount = parsed.amount,
            type = parsed.type,
            merchant = parsed.merchant,
            category = categorization.category,
            categoryConfident = categorization.confident,
            transactionDateTime = parsed.dateTime ?: LocalDateTime.now(),
            availableBalance = parsed.availableBalance,
            accountId = accountId,
            referenceId = parsed.referenceId,
            sourceLabel = parsed.sourceLabel,
            rawMessage = parsed.rawMessage,
            parseConfidence = parsed.confidence,
            needsReview = parsed.needsReview || !categorization.confident,
            isLargeTransaction = isLarge,
        )

        val inferred = typeInferenceEngine.infer(draft)
        val entity = draft.copy(
            kind = inferred.kind,
            kindConfident = false,
            linkedContactId = inferred.contactId,
            linkedLoanId = inferred.loanId,
            needsReview = draft.needsReview || inferred.forceNeedsReview,
        )
        val id = transactionDao.insert(entity)
        val saved = entity.copy(id = id)

        if (parsed.availableBalance != null && accountId != null) {
            // Re-anchor: this balance is the bank's own figure *including* this transaction, so
            // the anchor timestamp is this transaction's own time — anything strictly later is
            // what gets added on top when the balance is displayed.
            accountDao.upsert(
                AccountEntity(
                    id = accountId,
                    bankLabel = parsed.sourceLabel,
                    lastFourDigits = parsed.accountHint,
                    latestBalance = parsed.availableBalance,
                    balanceAsOfMillis = saved.transactionDateTime.atZone(ZoneId.systemDefault())
                        .toInstant().toEpochMilli(),
                    lastUpdated = System.currentTimeMillis(),
                ),
            )
        }

        ledgerPostingEngine.post(context, saved)
        return saved
    }

    /**
     * A second signal arrived for a payment that is already stored — a bank SMS for a debit the
     * UPI app's notification already reported, or vice versa. Rather than inserting a duplicate,
     * the stored row is **enriched** with whatever the new signal knows and the old one didn't.
     *
     * Which side wins, field by field, follows from what each channel is actually good at:
     *  - **Account, reference number, available balance** — the bank's, always. A UPI app's
     *    notification names none of them, so these only ever fill a gap.
     *  - **Merchant name** — the more readable of the two ([MerchantNameQuality]). A UPI app
     *    usually shows the shop's registered name where the bank SMS has a VPA.
     *  - **Amount, type** — untouched. They had to match for this to be called at all.
     *  - **Category and kind** — untouched if the user has reviewed the row. Their decision
     *    outranks anything inferred from a later message.
     *  - **Message text** — both are kept, appended. The bank's wording and the app's wording are
     *    different evidence about the same payment, and the raw text is the record this app falls
     *    back to when a parse needs checking, so discarding either would lose something.
     *
     * No ledger posting happens here: the stored row's posting already stands, its amount and
     * kind are unchanged, and none of the fields written below affect what the posting engine
     * does.
     */
    suspend fun mergeSignalIntoExisting(
        context: Context,
        existing: TransactionEntity,
        parsed: ParsedTransaction,
    ): TransactionEntity {
        val incomingAccountId = accountIdFor(parsed)
        val merged = existing.copy(
            merchant = MerchantNameQuality.preferred(existing.merchant, parsed.merchant),
            accountId = existing.accountId ?: incomingAccountId,
            referenceId = existing.referenceId ?: parsed.referenceId,
            availableBalance = parsed.availableBalance ?: existing.availableBalance,
            // A bank SMS is a better-trusted parse than a notification, so an upgrade sticks and
            // a downgrade is ignored.
            parseConfidence = betterConfidence(existing.parseConfidence, parsed.confidence),
            // The bank's own label identifies the account this really moved; "UPI App" does not.
            sourceLabel = if (parsed.sourceLabel != MANUAL_SOURCE && existing.sourceLabel == UPI_APP_SOURCE) {
                parsed.sourceLabel
            } else {
                existing.sourceLabel
            },
            rawMessage = appendMessage(existing.rawMessage, parsed.rawMessage),
        )
        transactionDao.update(merged)

        // The bank's balance is ground truth, and this may be the first time it has been seen for
        // this payment — re-anchor exactly as a freshly recorded transaction would.
        if (parsed.availableBalance != null && merged.accountId != null) {
            accountDao.upsert(
                AccountEntity(
                    id = merged.accountId,
                    bankLabel = parsed.sourceLabel,
                    lastFourDigits = parsed.accountHint,
                    latestBalance = parsed.availableBalance,
                    balanceAsOfMillis = merged.transactionDateTime.atZone(ZoneId.systemDefault())
                        .toInstant().toEpochMilli(),
                    lastUpdated = System.currentTimeMillis(),
                ),
            )
        }

        requestBackup(context)
        return merged
    }

    private fun betterConfidence(existing: ParseConfidence, incoming: ParseConfidence): ParseConfidence =
        if ((CONFIDENCE_RANK[incoming] ?: 0) > (CONFIDENCE_RANK[existing] ?: 0)) {
            incoming
        } else {
            existing
        }

    /** Keeps both messages, separated, and never duplicates one that is already there. */
    private fun appendMessage(existing: String, incoming: String): String = when {
        incoming.isBlank() -> existing
        existing.isBlank() -> incoming
        existing.contains(incoming) -> existing
        else -> "$existing\n--- also reported as ---\n$incoming"
    }

    /**
     * User corrected a transaction's category from the review/transaction list screen.
     *
     * Tagging something as Investments also sets its accounting **kind**, because that's the only
     * field the ledger reads: without this, marking a stock purchase "Investments" changed its
     * colour on the pie chart and nothing else — the money never left the account and the
     * Investments asset never grew. A debit becomes a buy, a credit a sale.
     */
    suspend fun correctCategory(context: Context, transaction: TransactionEntity, category: Category) {
        transaction.merchant?.let { categoryEngine.correctCategory(it, category) }
        val recategorized = transaction.copy(
            category = category,
            customCategory = null,
            categoryConfident = true,
            needsReview = false,
            userReviewed = true,
        )

        val investmentKind = when {
            category != Category.INVESTMENTS -> null
            transaction.type == TransactionType.CREDIT -> TransactionKind.INVESTMENT_SELL
            else -> TransactionKind.INVESTMENT_BUY
        }
        if (investmentKind != null && transaction.kind != investmentKind) {
            correctKind(context, recategorized, investmentKind)
            return
        }
        transactionDao.update(recategorized)
        requestBackup(context)
    }

    /**
     * User typed a sector of their own (see [com.expensetracker.app.data.db.CustomCategoryEntity]).
     * Stored alongside the built-in enum rather than in it, and remembered so it's offered again.
     */
    suspend fun setCustomCategory(transaction: TransactionEntity, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val existing = customCategoryDao.findByName(trimmed)
        val canonical = existing?.name ?: trimmed
        if (existing == null) customCategoryDao.upsert(CustomCategoryEntity(name = canonical))
        transactionDao.update(
            transaction.copy(
                customCategory = canonical,
                category = Category.UNCATEGORIZED,
                categoryConfident = true,
                needsReview = false,
                userReviewed = true,
            ),
        )
    }

    /**
     * User corrected (or confirmed) a transaction's accounting kind — including via the review
     * screen's one-tap Self-Transfer/Income chips (section 12), which resolve a review-queue
     * entry instantly with no per-transaction screen. Reverses whatever the old kind had posted,
     * then posts the new one — see [LedgerPostingEngine] for why that's always safe regardless of
     * what the old/new kinds were. [contactId]/[loanId] are required for kinds that need them
     * (see [TransactionKind.requiresContact]/[TransactionKind.requiresLoan]); changing the kind
     * always clears any previously-computed loan-repayment principal/interest split, since it no
     * longer applies. Confirming a kind is itself a review action, so this also clears
     * [TransactionEntity.needsReview].
     */
    suspend fun correctKind(
        context: Context,
        transaction: TransactionEntity,
        kind: TransactionKind,
        contactId: String? = null,
        loanId: String? = null,
    ) {
        ledgerPostingEngine.reverse(context, transaction)
        val updated = transaction.copy(
            kind = kind,
            kindConfident = true,
            linkedContactId = if (kind.requiresContact) contactId else null,
            // requiresLoan kinds get the newly-picked loan. A plain Expense that was already
            // funded via a credit line (e.g. auto-inferred Slice spending) keeps that funding
            // when re-confirmed as Expense, rather than silently losing its liability posting —
            // any other kind clears it, since it no longer applies.
            linkedLoanId = when {
                kind.requiresLoan -> loanId
                kind == TransactionKind.EXPENSE -> transaction.linkedLoanId
                else -> null
            },
            principalPortion = null,
            interestPortion = null,
            needsReview = false,
            userReviewed = true,
        )
        transactionDao.update(updated)
        ledgerPostingEngine.post(context, updated)
        requestBackup(context)
    }

    /**
     * Records a transaction the user entered by hand — cash spending above all, which no SMS
     * ever reports, but equally anything the capture pipeline missed. It goes through the same
     * ledger posting as a captured one, so a cash expense reduces cash on hand and lands in
     * spending totals exactly like any other expense.
     */
    suspend fun recordManualTransaction(
        context: Context,
        amount: BigDecimal,
        kind: TransactionKind,
        category: Category,
        customCategory: String?,
        merchant: String?,
        note: String?,
        occurredAt: LocalDateTime = LocalDateTime.now(),
    ): TransactionEntity {
        val custom = customCategory?.trim()?.takeIf { it.isNotEmpty() }
        if (custom != null && customCategoryDao.findByName(custom) == null) {
            customCategoryDao.upsert(CustomCategoryEntity(name = custom))
        }

        val entity = TransactionEntity(
            amount = amount,
            // Cash leaving or arriving is still a debit/credit in the ledger's eyes; the kind is
            // what decides which buckets move.
            type = if (kind in CREDITING_KINDS) TransactionType.CREDIT else TransactionType.DEBIT,
            merchant = merchant?.trim()?.takeIf { it.isNotEmpty() },
            category = if (custom != null) Category.UNCATEGORIZED else category,
            customCategory = custom,
            categoryConfident = true,
            transactionDateTime = occurredAt,
            availableBalance = null,
            accountId = null,
            referenceId = null,
            sourceLabel = MANUAL_SOURCE,
            rawMessage = "Manual entry",
            parseConfidence = ParseConfidence.HIGH,
            needsReview = false,
            isLargeTransaction = false,
            userReviewed = true,
            kind = kind,
            kindConfident = true,
            notes = note?.trim()?.takeIf { it.isNotEmpty() },
        )

        val saved = entity.copy(id = transactionDao.insert(entity))
        // Cash-on-hand is a ledger bucket, so a manual cash spend has to post as a withdrawal
        // from it; a plain Expense would only ever move a bank balance, which this isn't.
        ledgerPostingEngine.post(context, saved)
        requestBackup(context)
        return saved
    }

    /**
     * Writes a payment that was read off a UPI app's confirmation screen and that no bank SMS or
     * app notification ever matched (see
     * [com.expensetracker.app.capture.screen.ScreenCaptureCoordinator]).
     *
     * **Provisional on purpose.** Nothing cross-checked this: the amount and payee come from one
     * source, there is no account number, no reference number and no balance. So it is written
     * with [TransactionEntity.needsReview] set and LOW confidence, which puts it in the review
     * queue for the user to confirm or delete — the alternative being to drop a payment that
     * really happened, which is worse.
     *
     * Idempotent via [TransactionEntity.referenceId]: the reference encodes the app and the exact
     * moment the screen was read, so re-running the overdue flush after a restart cannot write
     * the same capture twice.
     */
    suspend fun recordScreenCapture(context: Context, capture: PaymentScreenCapture): TransactionEntity {
        val reference = screenCaptureReference(capture)
        transactionDao.findByReferenceId(reference)?.let { return it }

        val categorization = categoryEngine.categorize(capture.payee)
        val occurredAt = Instant.ofEpochMilli(capture.capturedAtMillis)
            .atZone(ZoneId.systemDefault()).toLocalDateTime()

        val entity = TransactionEntity(
            amount = capture.amount,
            type = TransactionType.DEBIT,
            merchant = capture.payee,
            category = categorization.category,
            categoryConfident = categorization.confident,
            transactionDateTime = occurredAt,
            availableBalance = null,
            accountId = null,
            referenceId = reference,
            sourceLabel = capture.app.displayName,
            rawMessage = "Read from the ${capture.app.displayName} payment screen",
            parseConfidence = ParseConfidence.LOW,
            // Always true, even when the payee categorized confidently: the *existence* of this
            // transaction is what needs confirming, not just its sector.
            needsReview = true,
            isLargeTransaction = false,
            kind = TransactionKind.EXPENSE,
            kindConfident = false,
        )

        val saved = entity.copy(id = transactionDao.insert(entity))
        ledgerPostingEngine.post(context, saved)
        requestBackup(context)
        return saved
    }

    /**
     * A bank SMS turned up for a payment already written provisionally from a screen capture
     * (because the SMS came in later than the match window allowed for). The message-sourced row
     * is the better record in every respect except the payee's name, so the provisional one is
     * removed — with its ledger posting reversed first so nothing is left behind — and its name
     * handed to the survivor if it is the more readable of the two.
     */
    suspend fun supersedeProvisional(
        context: Context,
        provisional: TransactionEntity,
        keeper: TransactionEntity,
    ): TransactionEntity {
        ledgerPostingEngine.reverse(context, provisional)
        transactionDao.deleteById(provisional.id)
        return applyBetterMerchantName(context, keeper, provisional.merchant)
    }

    /**
     * Replaces a transaction's payee with a more readable one — the shop name a UPI app displayed
     * in place of the raw VPA a bank SMS carried — and re-categorizes on it.
     *
     * Re-categorizing is the whole point. "grofers1paytm@hdfcbank" matches no keyword rule and no
     * learned rule, so it lands Untagged; "Bangalore Iyengar Bakery" can match, and once the user
     * tags it, [CategoryEngine] learns *that* name, which the next payment to the same shop will
     * also arrive under. Learning against the VPA was useless, because the handle changes.
     *
     * A transaction the user has already reviewed is left alone apart from the name: their
     * category decision outranks anything inferred here.
     */
    suspend fun applyBetterMerchantName(
        context: Context,
        transaction: TransactionEntity,
        fromScreen: String?,
    ): TransactionEntity {
        val better = MerchantNameQuality.preferred(transaction.merchant, fromScreen)
        if (better == null || better == transaction.merchant) return transaction

        var updated = transaction.copy(merchant = better)
        if (!transaction.userReviewed && !transaction.categoryConfident) {
            val categorization = categoryEngine.categorize(better)
            if (categorization.confident) {
                updated = updated.copy(category = categorization.category, categoryConfident = true)
            }
        }
        // needsReview is deliberately left as it was. It can be set for reasons that have nothing
        // to do with the sector — an unparsed amount, an unresolved kind — and this function has
        // no way to tell which, so clearing it here could quietly drop a transaction out of the
        // review queue that still needs a decision. A better name and a filled-in sector make
        // that review quicker; they don't replace it.
        transactionDao.update(updated)
        return updated
    }

    /** Sets or clears the user's free-text note on a transaction — available on any transaction,
     * auto-captured or manual, editable anytime. Purely informational: no ledger effect. */
    suspend fun setNote(transaction: TransactionEntity, note: String?) {
        transactionDao.update(transaction.copy(notes = note?.takeIf { it.isNotBlank() }))
    }

    /** The review screen's "Ignore" quick action (section 12) — accepts the auto-tagged
     * category/kind as-is and drops the transaction out of the review queue without changing
     * either. */
    suspend fun markReviewed(transaction: TransactionEntity) {
        transactionDao.update(transaction.copy(needsReview = false, userReviewed = true))
    }

    private fun accountIdFor(parsed: ParsedTransaction): String? {
        val hint = parsed.accountHint ?: return null
        return "${parsed.sourceLabel}-$hint"
    }

    /**
     * Stable identity for a screen capture: the app it was read from plus the millisecond it was
     * read at. Used as the transaction's reference id so a provisional row can never be written
     * twice for the same capture, and so the reconciliation queries can find screen-sourced rows
     * with a `LIKE 'screen:%'` prefix match.
     */
    private fun screenCaptureReference(capture: PaymentScreenCapture): String =
        "screen:${capture.app.name}:${capture.capturedAtMillis}"

    private companion object {
        const val MANUAL_SOURCE = "Manual"

        /** Source label the UPI app notification parser writes. */
        const val UPI_APP_SOURCE = "UPI App"

        /** Lets two parse confidences be compared without giving ParseConfidence an ordering it
         * doesn't otherwise need. */
        val CONFIDENCE_RANK = mapOf(
            ParseConfidence.UNPARSED to 0,
            ParseConfidence.LOW to 1,
            ParseConfidence.HIGH to 2,
        )

        /** Manual kinds where money comes *in* rather than goes out. */
        val CREDITING_KINDS = setOf(
            TransactionKind.INCOME,
            TransactionKind.BORROWED,
            TransactionKind.FRIEND_REPAID_ME,
            TransactionKind.LOAN_DISBURSED,
            TransactionKind.INVESTMENT_SELL,
            TransactionKind.CASH_DEPOSIT,
        )
    }
}
