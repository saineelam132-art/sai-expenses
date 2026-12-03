package com.expensetracker.app.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.expensetracker.app.data.db.AppDatabase
import com.expensetracker.core.backup.BackupStateToken
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Makes a consistent, self-contained copy of the Room database for upload, and puts a downloaded
 * one back.
 *
 * Two things make this less trivial than copying a file:
 *
 * **WAL.** Room runs SQLite in write-ahead-logging mode, so recent writes live in a separate
 * `-wal` file rather than in the `.db`. Copying the `.db` alone would silently lose the newest
 * transactions — exactly the ones most worth backing up. [checkpoint] forces them into the main
 * file first, which is what makes the single-file copy complete.
 *
 * **Raw SMS text is included, deliberately.** An earlier version of this blanked
 * `transactions.rawMessage` before upload. That is reversed: the original message is the only
 * complete record of what the bank actually said, it is the sole source for credit transactions,
 * and it is what makes re-parsing or hand-checking a transaction possible after the fact. A
 * backup that dropped it would restore a ledger that could not be audited against its own
 * evidence. The backup therefore contains the database as it stands, and the protection is the
 * destination rather than redaction: a hidden per-app folder in the user's own Drive, readable by
 * this app signed in as that account and by nobody else.
 */
object DatabaseSnapshot {

    /** Room's database file name, as passed to `Room.databaseBuilder`. */
    const val DATABASE_NAME = "expense_tracker.db"

    /**
     * Writes a gzipped copy of the database to [into] and returns it.
     *
     * Work happens in the app's cache directory, so a half-finished snapshot is never mistaken
     * for a real one and the OS can reclaim it if the device runs short of space.
     */
    fun create(context: Context, database: AppDatabase, into: File): File {
        checkpoint(database)

        val live = context.getDatabasePath(DATABASE_NAME)
        val staging = File(into.parentFile, "snapshot-staging.db")
        staging.delete()
        live.copyTo(staging, overwrite = true)

        try {
            consolidateJournal(staging)
            gzip(staging, into)
        } finally {
            staging.delete()
            // consolidateJournal opens the copy for writing, which can leave its own journal
            // files beside it. They are of no use to anyone once the gzip is written.
            File(staging.parentFile, "${staging.name}-wal").delete()
            File(staging.parentFile, "${staging.name}-shm").delete()
            File(staging.parentFile, "${staging.name}-journal").delete()
        }
        return into
    }

    /**
     * Forces everything in the write-ahead log into the main database file. Without this, a
     * snapshot taken moments after a transaction was captured would not contain it.
     *
     * TRUNCATE rather than PASSIVE: a passive checkpoint gives up if any reader is active, which
     * on a live app is likely, and would leave the newest writes behind without saying so.
     */
    private fun checkpoint(database: AppDatabase) {
        database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
    }

    /**
     * Switches the copy out of WAL mode, so everything lives in the single file being uploaded
     * rather than in a `-wal` sidecar that the upload would not include.
     *
     * [checkpoint] already emptied the live write-ahead log before the copy was taken, so this is
     * belt-and-braces — but a `.db` file still *in* WAL mode carries a header saying so, and
     * restoring one without its sidecar is the kind of thing that works until it doesn't.
     */
    private fun consolidateJournal(snapshot: File) {
        SQLiteDatabase.openDatabase(snapshot.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            // rawQuery, not execSQL: this PRAGMA returns the resulting journal mode as a row, and
            // execSQL is documented for statements that return nothing.
            db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
        }
    }

    private fun gzip(source: File, destination: File) {
        destination.delete()
        source.inputStream().use { input ->
            GZIPOutputStream(destination.outputStream().buffered()).use { output ->
                input.copyTo(output)
            }
        }
    }

    fun gunzip(source: File, destination: File): File {
        destination.delete()
        GZIPInputStream(source.inputStream().buffered()).use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        }
        return destination
    }

    /**
     * The identity of the database as it stands, for [com.expensetracker.core.backup.BackupPolicy]
     * to compare against what was last uploaded. The file's modification time is read after the
     * checkpoint, since checkpointing is itself a write.
     */
    fun currentToken(context: Context, database: AppDatabase): BackupStateToken {
        checkpoint(database)
        val file = context.getDatabasePath(DATABASE_NAME)
        val helper = database.openHelper.readableDatabase
        var rowCount = 0L
        var latestId = 0L
        helper.query("SELECT COUNT(*), COALESCE(MAX(id), 0) FROM transactions").use { cursor ->
            if (cursor.moveToFirst()) {
                rowCount = cursor.getLong(0)
                latestId = cursor.getLong(1)
            }
        }
        return BackupStateToken(rowCount, latestId, file.lastModified())
    }
}
