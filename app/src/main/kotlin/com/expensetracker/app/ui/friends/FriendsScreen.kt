package com.expensetracker.app.ui.friends

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.unit.dp
import com.expensetracker.app.ui.AppViewModelFactory
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

/** Section 8: who owes the user, who the user owes — excluded from normal cash-flow totals. */
@Composable
fun FriendsScreen(factory: AppViewModelFactory) {
    val viewModel: FriendsViewModel = viewModel(factory = factory)
    val state by viewModel.uiState.collectAsState()
    val inr = remember { NumberFormat.getCurrencyInstance(Locale("en", "IN")) }
    var editing by remember { mutableStateOf<FriendBalance?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            val net = state.balances.sumOf { it.netBalance.toDouble() }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Net across friends", style = MaterialTheme.typography.labelLarge)
                    Text(inr.format(net), style = MaterialTheme.typography.headlineMedium)
                }
            }
        }

        if (state.balances.isEmpty()) {
            item { Text("No friends added yet — add one in Settings.", style = MaterialTheme.typography.bodySmall) }
        }

        items(state.balances, key = { it.contact.id }) { balance ->
            FriendRow(balance, inr) { editing = balance }
        }
    }

    editing?.let { balance ->
        AdjustFriendDialog(
            balance = balance,
            inr = inr,
            onDismiss = { editing = null },
            onConfirm = { newNet ->
                viewModel.setNetBalance(balance.contact, newNet)
                editing = null
            },
        )
    }
}

@Composable
private fun FriendRow(balance: FriendBalance, inr: NumberFormat, onAdjust: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(balance.contact.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            val label = when {
                balance.netBalance > BigDecimal.ZERO -> "Owes you ${inr.format(balance.netBalance)}"
                balance.netBalance < BigDecimal.ZERO -> "You owe ${inr.format(balance.netBalance.abs())}"
                else -> "Settled up"
            }
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (balance.netBalance >= BigDecimal.ZERO) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
        }
        TextButton(onClick = onAdjust, modifier = Modifier.padding(start = 12.dp, bottom = 4.dp)) {
            Text("Adjust or settle")
        }
    }
}

/**
 * Sets a friend's balance to what the two of you actually agreed.
 *
 * The figure the app computes is a sum of payments it managed to see. People settle at round
 * numbers, write a bit off, or square things against something that never touched a bank — none
 * of which is a transaction. Without a way to say so, the number stayed wrong indefinitely.
 */
@Composable
private fun AdjustFriendDialog(
    balance: FriendBalance,
    inr: NumberFormat,
    onDismiss: () -> Unit,
    onConfirm: (BigDecimal) -> Unit,
) {
    var amountText by remember(balance.contact.id) {
        mutableStateOf(balance.netBalance.abs().toPlainString())
    }
    var theyOweMe by remember(balance.contact.id) {
        mutableStateOf(balance.netBalance >= BigDecimal.ZERO)
    }
    val amount = amountText.trim().toBigDecimalOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(balance.contact.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "The app currently makes it " + when {
                        balance.netBalance > BigDecimal.ZERO ->
                            "${inr.format(balance.netBalance)} owed to you."
                        balance.netBalance < BigDecimal.ZERO ->
                            "${inr.format(balance.netBalance.abs())} owed by you."
                        else -> "settled up."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Agreed amount (₹)") },
                    supportingText = { Text("Enter 0 to settle up completely.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = theyOweMe, onCheckedChange = { theyOweMe = it })
                    Text(
                        if (theyOweMe) "  They owe me" else "  I owe them",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = amount != null && amount >= BigDecimal.ZERO,
                onClick = {
                    val value = amount ?: return@Button
                    onConfirm(if (theyOweMe) value else value.negate())
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
