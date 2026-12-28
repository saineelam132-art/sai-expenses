package com.expensetracker.app.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.diagnostics.CrashLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class FriendReminderBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (
            action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }

        val pendingResult = goAsync()
        val app = context.applicationContext as? ExpenseTrackerApp ?: run {
            pendingResult.finish()
            return
        }

        // Every alarm is lost on reboot, this one included.
        MonthlyPlanReminder.scheduleNext(context.applicationContext)

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val reminders = app.database.transactionDao().getActiveFriendReminders()
                val now = System.currentTimeMillis()
                val zoneId = ZoneId.systemDefault()
                val contactDao = app.database.contactDao()

                for (tx in reminders) {
                    val reminderAtMillis = tx.reminderAtMillis ?: continue
                    val contactName = tx.linkedContactId?.let { id ->
                        runCatching { contactDao.getById(id)?.name }.getOrNull()
                    } ?: tx.merchant?.takeIf { it.isNotBlank() } ?: "Friend"
                    val amountText = formatAmount(tx.amount)

                    val effectiveMillis = if (reminderAtMillis <= now) now + 2_000L else reminderAtMillis
                    val reminderAt = LocalDateTime.ofInstant(
                        Instant.ofEpochMilli(effectiveMillis),
                        zoneId,
                    )

                    FriendReminderScheduler.schedule(
                        context = context,
                        transactionId = tx.id,
                        kind = tx.kind,
                        contactName = contactName,
                        amountText = amountText,
                        reminderAt = reminderAt,
                    )
                }
            } catch (t: Throwable) {
                CrashLog.record(app, "FriendReminderBootReceiver", t)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun formatAmount(amount: BigDecimal?): String {
        val value = amount ?: return "₹0"
        return "₹${value.stripTrailingZeros().toPlainString()}"
    }
}