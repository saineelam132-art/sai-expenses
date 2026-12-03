package com.expensetracker.app.capture.screen

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.expensetracker.core.capture.CaptureReconciler
import com.expensetracker.core.capture.PaymentScreenCapture
import com.expensetracker.core.capture.UpiApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.math.BigDecimal

private val Context.screenCaptureStore by preferencesDataStore(name = "pending_screen_captures")

/**
 * The short list of payments read off a UPI app's screen that are still waiting to be matched
 * against a bank SMS or app notification (see [CaptureReconciler]).
 *
 * Kept in DataStore rather than in a field, for one reason: a capture that is dropped is a
 * transaction the user never sees. The window between the success screen and the bank's SMS is
 * only minutes, but Android is free to kill the process inside it — an accessibility service is
 * not a foreground service, and on OEM builds like this device's it gets killed aggressively.
 * Surviving that is worth a few bytes of disk.
 *
 * Deliberately *not* a Room table: a new table means a schema version bump, and this database
 * migrates destructively (see AppDatabase), so adding one would wipe the user's real captured
 * transactions to store a five-minute queue. DataStore has no such cost.
 *
 * Every operation is serialized through [mutex] because three separate entry points reach this at
 * once — the accessibility service on an event, the SMS receiver on a message, and the overdue
 * flush — and "find a match and remove it" must be atomic or the same capture can be consumed
 * twice.
 */
class PendingScreenCaptureStore(private val context: Context) {

    /**
     * One record per line, fields separated by the ASCII unit separator rather than a printable
     * character: a payee name is arbitrary merchant-supplied text and can contain commas, pipes
     * and colons, but not a control character.
     */
    private fun encode(capture: PaymentScreenCapture): String = listOf(
        capture.app.name,
        capture.amount.toPlainString(),
        capture.capturedAtMillis.toString(),
        capture.payee ?: "",
    ).joinToString(SEPARATOR)

    private fun decode(raw: String): PaymentScreenCapture? {
        val parts = raw.split(SEPARATOR)
        if (parts.size != 4) return null
        val app = runCatching { UpiApp.valueOf(parts[0]) }.getOrNull() ?: return null
        val amount = runCatching { BigDecimal(parts[1]) }.getOrNull() ?: return null
        val at = parts[2].toLongOrNull() ?: return null
        return PaymentScreenCapture(app, amount, parts[3].takeIf { it.isNotEmpty() }, at)
    }

    private suspend fun read(): List<PaymentScreenCapture> =
        context.screenCaptureStore.data.first()[PENDING]
            .orEmpty()
            .mapNotNull(::decode)
            .sortedBy { it.capturedAtMillis }

    private suspend fun write(captures: List<PaymentScreenCapture>) {
        context.screenCaptureStore.edit { prefs ->
            prefs[PENDING] = captures.map(::encode).toSet()
        }
    }

    /**
     * Records a capture unless it is the same screen being re-read (see
     * [CaptureReconciler.isDuplicateOf]). Returns true if it was actually added, so the caller
     * knows whether to bother scheduling an overdue flush for it.
     */
    suspend fun addIfNew(capture: PaymentScreenCapture): Boolean = mutex.withLock {
        val existing = read()
        if (existing.any { CaptureReconciler.isDuplicateOf(capture, it) }) return@withLock false
        write(existing + capture)
        true
    }

    /**
     * Finds the capture that belongs to a message-sourced payment of [amount] that arrived at
     * [atMillis], removes it from the queue, and returns it. Removal is the point: once a capture
     * has been merged into a real transaction it must never be written again as a provisional one.
     */
    suspend fun takeMatching(amount: BigDecimal?, atMillis: Long): PaymentScreenCapture? = mutex.withLock {
        val existing = read()
        val match = CaptureReconciler.bestMatch(existing, amount, atMillis) ?: return@withLock null
        write(existing - match)
        match
    }

    /**
     * Removes and returns every capture that has waited out its window with no matching message.
     * These are the ones that get written as provisional transactions.
     */
    suspend fun takeOverdue(nowMillis: Long): List<PaymentScreenCapture> = mutex.withLock {
        val existing = read()
        val (overdue, still) = existing.partition { CaptureReconciler.isOverdue(it, nowMillis) }
        if (overdue.isNotEmpty()) write(still)
        overdue
    }

    /** Whether anything is still waiting — used to decide if a flush needs rescheduling. */
    suspend fun isEmpty(): Boolean = mutex.withLock { read().isEmpty() }

    private companion object {
        /** ASCII unit separator (0x1F). */
        const val SEPARATOR = "\u001F"
        val PENDING = stringSetPreferencesKey("pending_captures")

        /** Shared across instances: the store is a thin wrapper over one process-wide DataStore,
         * so the lock has to be process-wide too. */
        val mutex = Mutex()
    }
}
