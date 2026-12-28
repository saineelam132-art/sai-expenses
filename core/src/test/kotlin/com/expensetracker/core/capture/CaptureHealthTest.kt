package com.expensetracker.core.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureHealthTest {

    private val now = 1_800_000_000_000L
    private val day = 24L * 60L * 60L * 1000L

    private fun assess(
        permitted: Boolean,
        daysAgo: Long?,
        channel: CaptureChannel = CaptureChannel.PAYMENT_SCREEN,
    ) = CaptureHealthRules.assess(
        channel = channel,
        permitted = permitted,
        lastHeardMillis = daysAgo?.let { now - it * day },
        nowMillis = now,
    )

    @Test
    fun `a channel heard from today is live`() {
        assertEquals(ChannelState.LIVE, assess(permitted = true, daysAgo = 0).state)
    }

    @Test
    fun `a channel with no permission is off, whatever it once did`() {
        val health = assess(permitted = false, daysAgo = 1)

        assertEquals(ChannelState.OFF, health.state)
        assertTrue(health.needsAttention)
    }

    @Test
    fun `a switched-off channel does not report when it last worked`() {
        // Showing "last heard yesterday" beside "switched off" reads as though it still works.
        val health = assess(permitted = false, daysAgo = 1)

        assertNull(health.lastHeardMillis)
        assertNull(health.quietForDays)
    }

    @Test
    fun `granted but never heard from is its own state, not a fault`() {
        val health = assess(permitted = true, daysAgo = null)

        assertEquals(ChannelState.NEVER_HEARD, health.state)
        assertFalse("a fresh install should not look broken", health.needsAttention)
    }

    @Test
    fun `silence past the window is flagged even though the permission looks fine`() {
        val health = assess(permitted = true, daysAgo = 8, channel = CaptureChannel.PAYMENT_SCREEN)

        assertEquals(ChannelState.QUIET, health.state)
        assertEquals(8L, health.quietForDays)
        assertTrue(health.needsAttention)
    }

    @Test
    fun `the window is per channel, because a quiet week means different things`() {
        // Eight days without a bank SMS is ordinary; eight days without a UPI app is not.
        assertEquals(ChannelState.LIVE, assess(true, 8, CaptureChannel.BANK_MESSAGE).state)
        assertEquals(ChannelState.QUIET, assess(true, 8, CaptureChannel.UPI_APP_NOTIFICATION).state)

        assertEquals(10L, CaptureHealthRules.quietAfterDays(CaptureChannel.BANK_MESSAGE))
        assertEquals(7L, CaptureHealthRules.quietAfterDays(CaptureChannel.UPI_APP_NOTIFICATION))
        assertEquals(7L, CaptureHealthRules.quietAfterDays(CaptureChannel.PAYMENT_SCREEN))
    }

    @Test
    fun `the boundary day counts as quiet`() {
        assertEquals(ChannelState.LIVE, assess(true, 6, CaptureChannel.PAYMENT_SCREEN).state)
        assertEquals(ChannelState.QUIET, assess(true, 7, CaptureChannel.PAYMENT_SCREEN).state)
    }

    @Test
    fun `a stamp from the future is ignored rather than trusted`() {
        // A clock change should not make a dead channel look alive.
        val health = CaptureHealthRules.assess(
            channel = CaptureChannel.BANK_MESSAGE,
            permitted = true,
            lastHeardMillis = now + 5 * day,
            nowMillis = now,
        )

        assertEquals(ChannelState.NEVER_HEARD, health.state)
    }

    @Test
    fun `health is well only when every channel is on and the app runs unrestricted`() {
        val live = assess(permitted = true, daysAgo = 0)
        val off = assess(permitted = false, daysAgo = null)

        assertTrue(CaptureHealth(listOf(live), runsUnrestricted = true).allWell)
        assertFalse(
            "battery restrictions kill the services, so this is not well",
            CaptureHealth(listOf(live), runsUnrestricted = false).allWell,
        )
        assertFalse(CaptureHealth(listOf(live, off), runsUnrestricted = true).allWell)
        assertEquals(1, CaptureHealth(listOf(live, off), runsUnrestricted = true).troubled.size)
    }

    @Test
    fun `everything being off is called out separately`() {
        val off = assess(permitted = false, daysAgo = null)
        val live = assess(permitted = true, daysAgo = 0)

        assertTrue(CaptureHealth(listOf(off, off, off), runsUnrestricted = true).allChannelsOff)
        assertFalse(CaptureHealth(listOf(off, off, live), runsUnrestricted = true).allChannelsOff)
        assertFalse(CaptureHealth(emptyList(), runsUnrestricted = true).allChannelsOff)
    }
}
