package com.expensetracker.core.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupPolicyTest {

    private fun token(rows: Long, latest: Long, modified: Long) = BackupStateToken(rows, latest, modified)

    @Test
    fun `a new transaction means an upload is needed`() {
        val before = token(10, 10, 1_000)
        val after = token(11, 11, 2_000)
        assertTrue(BackupPolicy.shouldUpload(after, before))
    }

    @Test
    fun `nothing changed means no upload`() {
        val state = token(10, 10, 1_000)
        assertFalse(BackupPolicy.shouldUpload(state, state))
    }

    @Test
    fun `never having backed up means an upload is needed`() {
        assertTrue(BackupPolicy.shouldUpload(token(0, 0, 0), null))
    }

    @Test
    fun `a deleted transaction is detected even though the latest id is unchanged`() {
        val before = token(10, 10, 1_000)
        val after = token(9, 10, 2_000)
        assertTrue(BackupPolicy.shouldUpload(after, before))
    }

    @Test
    fun `an edited transaction is detected by the file timestamp alone`() {
        // Re-categorizing a transaction changes no count and no id — only the file's mtime.
        val before = token(10, 10, 1_000)
        val after = token(10, 10, 2_000)
        assertTrue(BackupPolicy.shouldUpload(after, before))
    }

    @Test
    fun `a token survives a round trip through preferences`() {
        val original = token(123, 456, 789_000)
        assertEquals(original, BackupStateToken.decode(original.encode()))
    }

    @Test
    fun `a missing or corrupt stored token reads as never backed up`() {
        assertNull(BackupStateToken.decode(null))
        assertNull(BackupStateToken.decode(""))
        assertNull(BackupStateToken.decode("garbage"))
        assertNull(BackupStateToken.decode("1:2"))
        assertNull(BackupStateToken.decode("1:2:3:4"))
        assertNull(BackupStateToken.decode("a:b:c"))
    }

    @Test
    fun `a backup file name round trips its timestamp`() {
        val name = BackupPolicy.fileName(1_765_000_000_000L)
        assertEquals(1_765_000_000_000L, BackupPolicy.timestampOf(name))
    }

    @Test
    fun `files that are not ours have no timestamp`() {
        assertNull(BackupPolicy.timestampOf("something-else.db.gz"))
        assertNull(BackupPolicy.timestampOf("expense-tracker-backup-notanumber.db.gz"))
        assertNull(BackupPolicy.timestampOf("expense-tracker-backup-123.db"))
        assertNull(BackupPolicy.timestampOf(""))
    }

    @Test
    fun `the newest backup is the one restore should offer`() {
        val files = listOf(
            BackupPolicy.fileName(1_000),
            BackupPolicy.fileName(3_000),
            BackupPolicy.fileName(2_000),
        )
        assertEquals(BackupPolicy.fileName(3_000), BackupPolicy.newestBackup(files))
    }

    @Test
    fun `an empty or unrecognisable folder offers no backup to restore`() {
        assertNull(BackupPolicy.newestBackup(emptyList()))
        assertNull(BackupPolicy.newestBackup(listOf("readme.txt", "other-app.db.gz")))
    }

    @Test
    fun `only backups past the keep count are obsolete, oldest first`() {
        val files = (1L..5L).map { BackupPolicy.fileName(it * 1_000) }
        val obsolete = BackupPolicy.obsoleteBackups(files, keep = 3)
        assertEquals(listOf(BackupPolicy.fileName(2_000), BackupPolicy.fileName(1_000)), obsolete)
    }

    @Test
    fun `fewer backups than the keep count means nothing to delete`() {
        val files = listOf(BackupPolicy.fileName(1_000), BackupPolicy.fileName(2_000))
        assertTrue(BackupPolicy.obsoleteBackups(files, keep = 3).isEmpty())
    }

    @Test
    fun `a file this app did not write is never deleted as obsolete`() {
        // The App Data folder is private to this app, but it is still not this code's business to
        // delete something it cannot identify.
        val files = (1L..5L).map { BackupPolicy.fileName(it * 1_000) } + listOf("mystery.bin", "notes.txt")
        val obsolete = BackupPolicy.obsoleteBackups(files, keep = 3)
        assertFalse(obsolete.contains("mystery.bin"))
        assertFalse(obsolete.contains("notes.txt"))
        assertEquals(2, obsolete.size)
    }

    @Test
    fun `keeping three generations is the default`() {
        val files = (1L..5L).map { BackupPolicy.fileName(it * 1_000) }
        assertEquals(2, BackupPolicy.obsoleteBackups(files).size)
        assertEquals(3, BackupPolicy.GENERATIONS_TO_KEEP)
    }

    @Test
    fun `server errors and rate limits are worth retrying`() {
        assertEquals(BackupOutcome.TRANSIENT_FAILURE, BackupPolicy.classifyHttpStatus(500))
        assertEquals(BackupOutcome.TRANSIENT_FAILURE, BackupPolicy.classifyHttpStatus(503))
        assertEquals(BackupOutcome.TRANSIENT_FAILURE, BackupPolicy.classifyHttpStatus(429))
    }

    @Test
    fun `revoked access and a full Drive are not worth retrying`() {
        assertEquals(BackupOutcome.PERMANENT_FAILURE, BackupPolicy.classifyHttpStatus(401))
        assertEquals(BackupOutcome.PERMANENT_FAILURE, BackupPolicy.classifyHttpStatus(403))
        assertEquals(BackupOutcome.PERMANENT_FAILURE, BackupPolicy.classifyHttpStatus(404))
    }

    @Test
    fun `a successful status is an upload`() {
        assertEquals(BackupOutcome.UPLOADED, BackupPolicy.classifyHttpStatus(200))
        assertEquals(BackupOutcome.UPLOADED, BackupPolicy.classifyHttpStatus(201))
    }

    @Test
    fun `the debounce window absorbs a burst without leaving much at risk`() {
        // Pinned deliberately: these two constants are the whole scheduling tradeoff, and
        // changing either should be a decision, not a drift.
        assertEquals(2 * 60 * 1000L, BackupPolicy.DEBOUNCE_MILLIS)
        assertEquals(30L, BackupPolicy.SAFETY_NET_MINUTES)
        assertTrue(
            "the periodic backstop must not be more frequent than WorkManager's 15-minute floor",
            BackupPolicy.SAFETY_NET_MINUTES >= 15L,
        )
    }
}
