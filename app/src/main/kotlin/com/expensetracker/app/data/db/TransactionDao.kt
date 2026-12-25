package com.expensetracker.app.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.expensetracker.core.model.Category
import com.expensetracker.core.model.TransactionKind
import kotlinx.coroutines.flow.Flow
import java.math.BigDecimal
import java.time.LocalDateTime

@Dao
interface TransactionDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(transaction: TransactionEntity): Long

    @Update
    suspend fun update(transaction: TransactionEntity)

    @Delete
    suspend fun delete(transaction: TransactionEntity)

    /** Every row written under a reference prefix — used to find the LENT rows a split created,
     * so re-splitting a transaction can undo the previous split precisely instead of stacking. */
    @Query("SELECT * FROM transactions WHERE referenceId LIKE :prefix || '%'")
    suspend fun findByReferencePrefix(prefix: String): List<TransactionEntity>

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE isIgnored = 0 ORDER BY transactionDateTime DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE isIgnored = 0 ORDER BY transactionDateTime DESC")
    fun observeAllPaged(): PagingSource<Int, TransactionEntity>

    @Query("SELECT * FROM transactions WHERE isIgnored = 1 ORDER BY transactionDateTime DESC")
    fun observeIgnoredPaged(): PagingSource<Int, TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions WHERE isIgnored = 0")
    fun observeTotalCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM transactions WHERE isIgnored = 1")
    fun observeIgnoredCount(): Flow<Int>

    @Query("SELECT * FROM transactions WHERE needsReview = 1 AND isIgnored = 0 ORDER BY transactionDateTime DESC")
    fun observeNeedsReview(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE needsReview = 1 AND isIgnored = 0 ORDER BY transactionDateTime DESC")
    fun observeNeedsReviewPaged(): PagingSource<Int, TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions WHERE needsReview = 1 AND isIgnored = 0")
    fun observeNeedsReviewCount(): Flow<Int>

    @Query(
        "SELECT * FROM transactions " +
            "WHERE isIgnored = 0 AND transactionDateTime >= :from AND transactionDateTime <= :to " +
            "ORDER BY transactionDateTime DESC",
    )
    fun observeBetween(from: LocalDateTime, to: LocalDateTime): Flow<List<TransactionEntity>>

    @Query(
        "SELECT * FROM transactions " +
            "WHERE isIgnored = 0 AND transactionDateTime >= :from AND transactionDateTime <= :to " +
            "ORDER BY transactionDateTime DESC",
    )
    suspend fun listBetween(from: LocalDateTime, to: LocalDateTime): List<TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions WHERE referenceId = :referenceId")
    suspend fun countByReferenceId(referenceId: String): Int

    @Query("SELECT * FROM transactions WHERE referenceId = :referenceId LIMIT 1")
    suspend fun findByReferenceId(referenceId: String): TransactionEntity?

    @Query(
        "SELECT * FROM transactions " +
            "WHERE amount = :amount AND transactionDateTime >= :from AND transactionDateTime <= :to " +
            "LIMIT 1",
    )
    suspend fun findDuplicate(amount: BigDecimal, from: LocalDateTime, to: LocalDateTime): TransactionEntity?

    @Query(
        "SELECT * FROM transactions " +
            "WHERE isIgnored = 0 AND capturedAt >= :fromMillis AND capturedAt <= :toMillis " +
            "ORDER BY capturedAt DESC",
    )
    suspend fun listCapturedBetween(fromMillis: Long, toMillis: Long): List<TransactionEntity>

    @Query(
        "SELECT * FROM transactions " +
            "WHERE isIgnored = 0 AND transactionDateTime >= :fromMillis AND transactionDateTime <= :toMillis " +
            "ORDER BY transactionDateTime DESC",
    )
    suspend fun getInRange(fromMillis: Long, toMillis: Long): List<TransactionEntity>

    @Query(
        "SELECT availableBalance FROM transactions " +
            "WHERE isIgnored = 0 AND accountId = :accountId " +
            "AND transactionDateTime >= :sinceMillis " +
            "AND availableBalance IS NOT NULL " +
            "ORDER BY transactionDateTime ASC LIMIT 1",
    )
    suspend fun getEarliestBalanceSince(accountId: String, sinceMillis: Long): BigDecimal?

    @Query(
        "SELECT COALESCE(SUM(CAST(amount AS REAL)), 0.0) FROM transactions " +
            "WHERE isIgnored = 0 " +
            "AND category = :category " +
            "AND kind = 'EXPENSE' " +
            "AND transactionDateTime >= :fromMillis AND transactionDateTime <= :toMillis",
    )
    suspend fun sumSpendForCategory(
        category: Category,
        fromMillis: Long,
        toMillis: Long,
    ): Double

    @Query(
        "SELECT transactionDateTime FROM transactions " +
            "WHERE isIgnored = 0 AND kind = 'EXPENSE' AND merchant = :merchant " +
            "ORDER BY transactionDateTime DESC LIMIT 1",
    )
    suspend fun getLastExpenseDate(merchant: String): LocalDateTime?

    @Query(
        "DELETE FROM transactions " +
            "WHERE linkedLoanId = :loanId AND sourceLabel = 'LOAN_SETUP_FEE'",
    )
    suspend fun deleteLoanSetupFees(loanId: String)

    @Query("SELECT MIN(transactionDateTime) FROM transactions WHERE isIgnored = 0")
    fun observeEarliestDate(): Flow<LocalDateTime?>

    @Query("UPDATE transactions SET linkedLoanId = :newLoanId WHERE linkedLoanId = :oldLoanId")
    suspend fun repointLinkedLoan(oldLoanId: String, newLoanId: String): Int

    @Query("UPDATE transactions SET customCategory = :newName WHERE customCategory = :oldName")
    suspend fun renameStoredCategory(oldName: String, newName: String): Int

    @Query(
        "SELECT * FROM transactions " +
            "WHERE isIgnored = 0 " +
            "AND (:excludeAccountId IS NULL OR accountId != :excludeAccountId) " +
            "AND CAST(amount AS REAL) = :amountValue " +
            "AND type = :oppositeTypeName " +
            "AND capturedAt >= :windowStartMillis AND capturedAt <= :windowEndMillis " +
            "LIMIT 1",
    )
    suspend fun findPotentialSelfTransferMatch(
        excludeAccountId: String?,
        amountValue: Double,
        oppositeTypeName: String,
        windowStartMillis: Long,
        windowEndMillis: Long,
    ): TransactionEntity?

    @Query(
        "SELECT * FROM transactions " +
            "WHERE isIgnored = 0 " +
            "AND type = :typeName " +
            "AND CAST(amount AS REAL) = :amountValue " +
            "AND capturedAt >= :windowStartMillis AND capturedAt <= :windowEndMillis " +
            "ORDER BY capturedAt DESC",
    )
    suspend fun findRecentByAmountAndType(
        typeName: String,
        amountValue: Double,
        windowStartMillis: Long,
        windowEndMillis: Long,
    ): List<TransactionEntity>

    @Query(
        "SELECT * FROM transactions " +
            "WHERE isIgnored = 0 " +
            "AND CAST(amount AS REAL) = :amountValue " +
            "AND sourceLabel = 'SCREEN' " +
            "AND capturedAt >= :windowStartMillis AND capturedAt <= :windowEndMillis " +
            "ORDER BY capturedAt DESC LIMIT 1",
    )
    suspend fun findProvisionalScreenCapture(
        amountValue: Double,
        windowStartMillis: Long,
        windowEndMillis: Long,
    ): TransactionEntity?

    @Query(
        "SELECT * FROM transactions " +
            "WHERE reminderAtMillis IS NOT NULL " +
            "AND isIgnored = 0 " +
            "AND kind IN ('LENT', 'BORROWED')",
    )
    suspend fun getActiveFriendReminders(): List<TransactionEntity>

    @Query("UPDATE transactions SET reminderAtMillis = :reminderAtMillis WHERE id = :id")
    suspend fun updateReminder(id: Long, reminderAtMillis: Long?)

    @Query(
        "UPDATE transactions " +
            "SET kind = :kind, " +
            "linkedContactId = :contactId, " +
            "linkedLoanId = :loanId, " +
            "kindConfident = 1, " +
            "userReviewed = 1, " +
            "reminderAtMillis = :reminderAtMillis " +
            "WHERE id = :id",
    )
    suspend fun updateKindAndReminder(
        id: Long,
        kind: TransactionKind,
        contactId: String?,
        loanId: String?,
        reminderAtMillis: Long?,
    )

    @Query("UPDATE transactions SET isIgnored = 1, reminderAtMillis = NULL WHERE id = :id")
    suspend fun markIgnoredAndClearReminder(id: Long)
}