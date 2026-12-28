package com.expensetracker.app.diagnostics

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.expensetracker.core.capture.CaptureChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.captureHeartbeatStore by preferencesDataStore(name = "capture_heartbeat")

/**
 * When each capture channel last delivered **anything**.
 *
 * Deliberately not "when it last logged a transaction". A week with no payments and a week with
 * a dead accessibility service look identical if you only count transactions, and it is the
 * second one that needs saying. So an SMS that turned out to be an OTP, or a UPI notification
 * that was not a payment, still counts as a sign of life.
 *
 * Writes are frequent and tiny, and nothing here is worth failing a capture over, so every call
 * swallows its own errors.
 */
object CaptureHeartbeat {

    /**
     * The shortest gap between two writes for the same channel.
     *
     * The accessibility service sees events many times a second while a UPI app is open, and the
     * card only ever shows this to the day. Writing every event would be thousands of disk writes
     * for no extra information.
     */
    private const val WRITE_THROTTLE_MILLIS = 5L * 60L * 1000L

    private val lastWrittenAt = java.util.concurrent.ConcurrentHashMap<CaptureChannel, Long>()

    private fun key(channel: CaptureChannel): Preferences.Key<Long> =
        longPreferencesKey("heard_${channel.name.lowercase()}")

    /** Call from a capture channel the moment it receives anything at all. */
    suspend fun markHeard(context: Context, channel: CaptureChannel) {
        val now = System.currentTimeMillis()
        val previous = lastWrittenAt[channel]
        if (previous != null && now - previous < WRITE_THROTTLE_MILLIS && now >= previous) return
        lastWrittenAt[channel] = now

        runCatching {
            context.applicationContext.captureHeartbeatStore.edit { it[key(channel)] = now }
        }
    }

    fun observe(context: Context): Flow<Map<CaptureChannel, Long>> =
        context.applicationContext.captureHeartbeatStore.data.map { prefs ->
            CaptureChannel.entries.mapNotNull { channel ->
                prefs[key(channel)]?.let { channel to it }
            }.toMap()
        }
}
