package com.expensetracker.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.time.LocalDate

@Entity(tableName = "sister_expenses")
data class SisterExpenseEntity(
    @PrimaryKey val id: String,
    val title: String,
    val amount: BigDecimal,
    val date: LocalDate,
    val notes: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
)