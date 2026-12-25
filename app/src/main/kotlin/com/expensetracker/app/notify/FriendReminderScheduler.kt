package com.expensetracker.app.notify

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.expensetracker.app.ui.MainActivity
import com.expensetracker.core.model.TransactionKind
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

object FriendReminderScheduler {

    const val CHANNEL_ID = "friend_lend_borrow_reminders"
    internal const val EXTRA_TX_ID = "extra_tx_id"
    internal const val EXTRA_KIND_NAME = "extra_kind_name"
    internal const val EXTRA_CONTACT_NAME = "extra_contact_name"
    internal const val EXTRA_AMOUNT_TEXT = "extra_amount_text"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Friend lend & borrow reminders",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Due date and time alerts for money lent to or borrowed from friends"
        }
        manager.createNotificationChannel(channel)
    }

    fun schedule(
        context: Context,
        transactionId: Long,
        kind: TransactionKind,
        contactName: String,
        amountText: String,
        reminderAt: LocalDateTime,
    ) {
        ensureChannel(context)
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val triggerMillis = reminderAt
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
            .coerceAtLeast(Instant.now().plusSeconds(5).toEpochMilli())

        val pendingIntent = buildPendingIntent(
            context = context,
            transactionId = transactionId,
            kind = kind,
            contactName = contactName,
            amountText = amountText,
            flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarmManager.canScheduleExactAlarms()) {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerMillis,
                pendingIntent,
            )
        } else {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerMillis,
                pendingIntent,
            )
        }
    }

    fun cancel(context: Context, transactionId: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, FriendReminderReceiver::class.java).apply {
            putExtra(EXTRA_TX_ID, transactionId)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCodeFor(transactionId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        if (pendingIntent != null) {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }

    private fun buildPendingIntent(
        context: Context,
        transactionId: Long,
        kind: TransactionKind,
        contactName: String,
        amountText: String,
        flags: Int,
    ): PendingIntent {
        val intent = Intent(context, FriendReminderReceiver::class.java).apply {
            putExtra(EXTRA_TX_ID, transactionId)
            putExtra(EXTRA_KIND_NAME, kind.name)
            putExtra(EXTRA_CONTACT_NAME, contactName)
            putExtra(EXTRA_AMOUNT_TEXT, amountText)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCodeFor(transactionId),
            intent,
            flags,
        )
    }

    private fun requestCodeFor(transactionId: Long): Int =
        (transactionId xor (transactionId ushr 32)).toInt()
}

class FriendReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        FriendReminderScheduler.ensureChannel(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val txId = intent.getLongExtra(FriendReminderScheduler.EXTRA_TX_ID, -1L)
        val kindName = intent.getStringExtra(FriendReminderScheduler.EXTRA_KIND_NAME)
        val contactName = intent.getStringExtra(FriendReminderScheduler.EXTRA_CONTACT_NAME) ?: "Friend"
        val amountText = intent.getStringExtra(FriendReminderScheduler.EXTRA_AMOUNT_TEXT) ?: ""

        val isLent = kindName == TransactionKind.LENT.name
        val title = if (isLent) {
            "Reminder: $contactName owes you"
        } else {
            "Reminder: Repay $contactName"
        }
        val body = if (amountText.isNotBlank()) {
            "$amountText is due today."
        } else {
            "Check your open balance with $contactName."
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (txId > 0L) putExtra(MainActivity.EXTRA_OPEN_TRANSACTION_ID, txId)
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            txId.toInt().coerceAtLeast(1),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, FriendReminderScheduler.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        NotificationManagerCompat.from(context).notify(
            txId.toInt().takeIf { it > 0 } ?: System.currentTimeMillis().toInt(),
            notification,
        )
    }
}