package com.expensetracker.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.time.LocalDate

/** Where a lump sum came from. Labels only; none of these is ever forecast. */
enum class ExtraMoneyType(val label: String) {
    WINDFALL("Windfall"),
    IPO_PROFIT("IPO profit"),
    GIFT("Gift"),
}

/**
 * Money that arrived outside the monthly income and went straight at a debt.
 *
 * Recorded only after it exists. The plan never predicts a windfall or an IPO profit: a payoff
 * date resting on money that has not arrived is a wish with a date on it, and the whole point of
 * the plan is that it survives contact with a bad month.
 */
@Entity(tableName = "extra_money")
data class ExtraMoneyEntity(
    @PrimaryKey val id: String,
    val amount: BigDecimal,
    val type: ExtraMoneyType,
    val note: String? = null,
    val receivedOn: LocalDate,
    /** The debt it was put against, so the log explains where the money went. */
    val appliedToDebtId: String? = null,
    val appliedToDebtName: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
)
