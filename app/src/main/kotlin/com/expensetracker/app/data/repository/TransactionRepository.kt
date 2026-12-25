package com.expensetracker.app.data.repository

import android.content.Context
import com.expensetracker.app.accounting.LedgerPostingEngine
import com.expensetracker.app.accounting.TypeInferenceEngine
import com.expensetracker.app.backup.BackupWorker
import com.expensetracker.app.data.GroupSplitParticipant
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
    suspend fun recordTransaction(
        context: Context,
        parsed: ParsedTransaction,
        largeTransactionThreshold: BigDecimal,
    ): TransactionEntity {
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
     * the stored row is enriched with whatever the new signal knows and the old one didn't.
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
            parseConfidence = betterConfidence(existing.parseConfidence, parsed.confidence),
            sourceLabel = if (parsed.sourceLabel != MANUAL_SOURCE && existing.sourceLabel == UPI_APP_SOURCE) {
                parsed.sourceLabel
            } else {
                existing.sourceLabel
            },
            rawMessage = appendMessage(existing.rawMessage, parsed.rawMessage),
        )
        transactionDao.update(merged)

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
     * User corrected (or confirmed) a transaction's accounting kind.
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
     * Records a manual transaction (called from DashboardViewModel).
     */
    suspend fun addManualTransaction(
        amount: BigDecimal,
        type: TransactionType,
        kind: TransactionKind,
        merchant: String?,
        category: Category,
        accountId: String?,
        notes: String?,
        dateTime: LocalDateTime,
    ): TransactionEntity {
        val entity = TransactionEntity(
            amount = amount,
            type = type,
            merchant = merchant?.trim()?.takeIf { it.isNotEmpty() },
            category = category,
            customCategory = null,
            categoryConfident = true,
            transactionDateTime = dateTime,
            availableBalance = null,
            accountId = accountId,
            referenceId = null,
            sourceLabel = MANUAL_SOURCE,
            rawMessage = "Manual entry",
            parseConfidence = ParseConfidence.HIGH,
            needsReview = false,
            isLargeTransaction = false,
            userReviewed = true,
            kind = kind,
            kindConfident = true,
            notes = notes?.trim()?.takeIf { it.isNotEmpty() },
        )
        return entity.copy(id = transactionDao.insert(entity))
    }

    /**
     * Records a transaction the user entered by hand — cash spending above all.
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
        ledgerPostingEngine.post(context, saved)
        requestBackup(context)
        return saved
    }

    /**
     * Writes a payment that was read off a UPI app's confirmation screen.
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

    suspend fun supersedeProvisional(
        context: Context,
        provisional: TransactionEntity,
        keeper: TransactionEntity,
    ): TransactionEntity {
        ledgerPostingEngine.reverse(context, provisional)
        transactionDao.deleteById(provisional.id)
        return applyBetterMerchantName(context, keeper, provisional.merchant)
    }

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
        transactionDao.update(updated)
        return updated
    }

    suspend fun setNote(transaction: TransactionEntity, note: String?) {
        transactionDao.update(transaction.copy(notes = note?.takeIf { it.isNotBlank() }))
    }

    suspend fun markReviewed(transaction: TransactionEntity) {
        transactionDao.update(transaction.copy(needsReview = false, userReviewed = true))
    }

    suspend fun ignoreTransaction(context: Context, transaction: TransactionEntity) {
        transactionDao.update(transaction.copy(isIgnored = true))
        requestBackup(context)
    }

    suspend fun restoreIgnoredTransaction(transaction: TransactionEntity) {
        transactionDao.update(transaction.copy(isIgnored = false))
    }

    suspend fun splitTransaction(
        transaction: TransactionEntity,
        myShare: BigDecimal,
        participants: List<GroupSplitParticipant>,
    ) {
        val summary = participants.joinToString(", ") { "${it.name}: ₹${it.shareAmount}" }
        val updatedNotes = listOfNotNull(
            transaction.notes,
            "My share: ₹$myShare | Split ($summary)",
        ).joinToString(" | ")
        transactionDao.update(transaction.copy(notes = updatedNotes))
    }

    private fun accountIdFor(parsed: ParsedTransaction): String? {
        val hint = parsed.accountHint ?: return null
        return "${parsed.sourceLabel}-$hint"
    }

    private fun screenCaptureReference(capture: PaymentScreenCapture): String =
        "screen:${capture.app.name}:${capture.capturedAtMillis}"

    private companion object {
        const val MANUAL_SOURCE = "Manual"
        const val UPI_APP_SOURCE = "UPI App"

        val CONFIDENCE_RANK = mapOf(
            ParseConfidence.UNPARSED to 0,
            ParseConfidence.LOW to 1,
            ParseConfidence.HIGH to 2,
        )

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