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
 * **Raw SMS text.** `transactions.rawMessage` holds the bank's original message body verbatim.
 * Transaction *processing* has always been local-only, and a backup that shipped the raw messages
 * off the device would quietly undo that, so [redactRawMessages] blanks that column in the copy.
 * Nothing reads it after capture — [com.expensetracker.app.accounting.TypeInferenceEngine] uses
 * it only while inferring a brand-new transaction's kind — so a restored database behaves
 * identically; the column is simply empty on restored rows.
 */
object DatabaseSnapshot {

    /** Room's database file name, as passed to `Room.databaseBuilder`. */
    const val DATABASE_NAME = "expense_tracker.db"

    /** What [redactRawMessages] leaves behind, so a restored row reads as deliberately empty
     * rather than as a parse failure. */
    private const val REDACTED = "(original message not included in backup)"

    /**
     * Writes a gzipped, redacted copy of the database to [into] and returns it.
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
            redactRawMessages(staging)
            gzip(staging, into)
        } finally {
            staging.delete()
            // The redaction pass opens the copy for writing, which can leave its own journal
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
     * Blanks the raw bank message on every row of the copy. Also switches the copy out of WAL
     * mode, so the redaction's own writes land in the file being uploaded rather than in a `-wal`
     * sidecar that the upload would not include.
     */
    private fun redactRawMessages(snapshot: File) {
        SQLiteDatabase.openDatabase(snapshot.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            // rawQuery, not execSQL: this PRAGMA returns the resulting journal mode as a row, and
            // execSQL is documented for statements that return nothing.
            db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
            db.execSQL("UPDATE transactions SET rawMessage = ?", arrayOf<Any>(REDACTED))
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
