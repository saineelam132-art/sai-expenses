package com.expensetracker.core.capture

/**
 * The three channels worth monitoring: [CaptureChannel.MANUAL] is you typing, which cannot break.
 */
val MONITORED_CHANNELS: List<CaptureChannel> = listOf(
    CaptureChannel.BANK_MESSAGE,
    CaptureChannel.UPI_APP_NOTIFICATION,
    CaptureChannel.PAYMENT_SCREEN,
)

/** What to call a channel on screen. */
val CaptureChannel.label: String
    get() = when (this) {
        CaptureChannel.BANK_MESSAGE -> "Bank SMS"
        CaptureChannel.UPI_APP_NOTIFICATION -> "UPI app notifications"
        CaptureChannel.PAYMENT_SCREEN -> "Payment-screen reading"
        CaptureChannel.MANUAL -> "Added by hand"
    }

/**
 * What a channel is doing, as far as the app can tell.
 *
 * The distinction that matters is between [OFF] and [QUIET]. A channel that is switched off
 * explains missing payments. A channel that is switched on but has heard nothing for a week is
 * the harder case: the permission looks fine in system settings, so nothing looks wrong, and the
 * app is deaf anyway. That is what happens when Android kills a service to save battery, or when
 * reinstalling the app silently revokes accessibility.
 */
enum class ChannelState {
    /** The permission is not granted. Nothing can arrive this way. */
    OFF,

    /** Granted, but it has never delivered anything. Normal for the first day. */
    NEVER_HEARD,

    /** Granted and it did work once, but it has gone silent for longer than expected. */
    QUIET,

    /** Granted and heard from recently. */
    LIVE,
}

data class ChannelHealth(
    val channel: CaptureChannel,
    val state: ChannelState,
    /** When this channel last delivered anything at all, transaction or not. */
    val lastHeardMillis: Long?,
    /** Days since that, where there is one. */
    val quietForDays: Long?,
) {
    val needsAttention: Boolean
        get() = state == ChannelState.OFF || state == ChannelState.QUIET
}

/**
 * Turns "is the permission granted" and "when did we last hear anything" into a verdict.
 *
 * It tracks a **heartbeat**, not a transaction: the stamp is set whenever the channel delivers
 * anything, including an SMS that turned out to be an OTP or a notification that was not a
 * payment. That is deliberate. A channel that is alive but has seen nothing worth logging is
 * healthy; one that has delivered literally nothing for days is not, and counting only
 * transactions would make a quiet week look identical to a dead service.
 */
object CaptureHealthRules {

    /**
     * How long each channel may stay silent before it is worth questioning.
     *
     * A phone goes days without a bank SMS quite normally, so that one waits longest. A UPI app
     * posts notifications for far more than payments, and its payment screens appear whenever one
     * is used, so a week of silence from either is a real signal.
     */
    fun quietAfterDays(channel: CaptureChannel): Long = when (channel) {
        CaptureChannel.BANK_MESSAGE -> 10L
        CaptureChannel.UPI_APP_NOTIFICATION -> 7L
        CaptureChannel.PAYMENT_SCREEN -> 7L
        // Typing a payment in yourself cannot stop working, so it is never watched.
        CaptureChannel.MANUAL -> Long.MAX_VALUE
    }

    private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L

    fun assess(
        channel: CaptureChannel,
        permitted: Boolean,
        lastHeardMillis: Long?,
        nowMillis: Long,
        quietAfterDays: Long = quietAfterDays(channel),
    ): ChannelHealth {
        val elapsedDays = lastHeardMillis
            ?.takeIf { it in 1..nowMillis }
            ?.let { (nowMillis - it) / MILLIS_PER_DAY }

        val state = when {
            !permitted -> ChannelState.OFF
            elapsedDays == null -> ChannelState.NEVER_HEARD
            elapsedDays >= quietAfterDays -> ChannelState.QUIET
            else -> ChannelState.LIVE
        }

        return ChannelHealth(
            channel = channel,
            state = state,
            // A stamp only means something while the channel is on. Reporting "last heard four
            // days ago" next to "switched off" invites the reading that it is still working.
            lastHeardMillis = lastHeardMillis?.takeIf { permitted && elapsedDays != null },
            quietForDays = elapsedDays?.takeIf { permitted },
        )
    }
}

/** All three channels, plus whether the system is allowed to stop the app in the background. */
data class CaptureHealth(
    val channels: List<ChannelHealth>,
    /** False when Android may kill the app's services to save battery. */
    val runsUnrestricted: Boolean,
) {
    val troubled: List<ChannelHealth> get() = channels.filter { it.needsAttention }

    val allWell: Boolean get() = troubled.isEmpty() && runsUnrestricted

    /** True when nothing at all can be captured, which is worth saying louder than a list. */
    val allChannelsOff: Boolean
        get() = channels.isNotEmpty() && channels.all { it.state == ChannelState.OFF }
}
