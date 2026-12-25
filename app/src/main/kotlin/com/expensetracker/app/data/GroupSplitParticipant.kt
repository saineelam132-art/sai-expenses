package com.expensetracker.app.data

import java.math.BigDecimal

data class GroupSplitParticipant(
    val name: String,
    val shareAmount: BigDecimal,
    val friendId: String? = null,
)