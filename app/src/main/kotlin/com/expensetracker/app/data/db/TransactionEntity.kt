package com.expensetracker.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.expensetracker.core.model.Category
import com.expensetracker.core.model.ParseConfidence
import com.expensetracker.core.model.TransactionKind
import com.expensetracker.core.model.TransactionType
import java.math.BigDecimal
import java.time.LocalDateTime

@Entity(
    tableName = "transactions",
    indices = [
        Index(value = ["referenceId"]),
        Index(value = ["transactionDateTime"]),
        Index(value = ["accountId"]),
        Index(value = ["kind"]),
    ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val amount: BigDecimal?,
    val type: TransactionType,
    val merchant: String?,
    val category: Category,
    val customCategory: String? = null,
    val categoryConfident: Boolean = true,
    val accountId: String? = null,
    val referenceId: String? = null,
    val sourceLabel: String = "",
    val rawMessage: String = "",
    val parseConfidence: ParseConfidence = ParseConfidence.HIGH,
    val transactionDateTime: LocalDateTime,
    val capturedAt: Long = System.currentTimeMillis(),
    val availableBalance: BigDecimal? = null,
    val needsReview: Boolean = false,
    val isLargeTransaction: Boolean = false,
    val userReviewed: Boolean = false,
    val kind: TransactionKind = TransactionKind.EXPENSE,
    val kindConfident: Boolean = true,
    val linkedContactId: String? = null,
    val linkedLoanId: String? = null,
    val principalPortion: BigDecimal? = null,
    val interestPortion: BigDecimal? = null,
    val notes: String? = null,
    @ColumnInfo(defaultValue = "0")
    val isIgnored: Boolean = false,
    val reminderAtMillis: Long? = null,
)

val TransactionEntity.sectorLabel: String
    get() = customCategory?.takeIf { it.isNotBlank() } ?: category.displayName