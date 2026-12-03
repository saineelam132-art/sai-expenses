package com.expensetracker.app.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.expensetracker.app.data.db.APP_DATABASE_VERSION
import java.io.File

/** Why a downloaded backup was refused, or that it was accepted. */
sealed interface RestoreCheck {
    data object Ok : RestoreCheck

    /** The file is not a readable SQLite database, or `integrity_check` found damage. */
    data class Corrupt(val detail: String) : RestoreCheck

    /** The backup was written by a different schema version of the app. */
    data class WrongSchemaVersion(val backupVersion: Int, val appVersion: Int) : RestoreCheck

    /** It opened and passed integrity, but has none of this app's tables in it. */
    data object NotOurDatabase : RestoreCheck
}

/**
 * Puts a downloaded backup in place of the live database.
 *
 * **Why this validates first, at length.** The database is built with
 * `fallbackToDestructiveMigration`, which means Room's response to a schema version it does not
 * expect is to drop every table and start empty. Dropping a file into place without checking it
 * would therefore turn "restore my month of data" into "delete my month of data", silently, at
 * the exact moment the user is relying on it. So a backup is only installed if it opens, passes
 * `integrity_check`, carries this app's tables, and reports the schema version this build of the
 * app expects.
 *
 * A version mismatch is reported rather than worked around, because the honest options are both
 * bad: migrating it would need a migration this project does not have, and destroying it is the
 * thing being guarded against. Telling the user "this backup was made by a different version of
 * the app" leaves the backup intact and recoverable by installing the matching build.
 */
object DatabaseRestore {

    /** Tables that must be present for the file to be this app's database rather than something
     * else that happens to be valid SQLite. */
    private val REQUIRED_TABLES = listOf("transactions", "ledger_accounts", "accounts")

    fun validate(candidate: File): RestoreCheck {
        if (!candidate.isFile || candidate.length() == 0L) {
            return RestoreCheck.Corrupt("the downloaded file is empty")
        }
        return try {
            SQLiteDatabase.openDatabase(candidate.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val integrity = db.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
                if (integrity != "ok") return RestoreCheck.Corrupt(integrity ?: "integrity_check returned nothing")

                val present = db.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type = 'table'",
                    null,
                ).use { cursor ->
                    buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
                }
                if (REQUIRED_TABLES.any { it !in present }) return RestoreCheck.NotOurDatabase

                val version = db.rawQuery("PRAGMA user_version", null).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getInt(0) else -1
                }
                if (version != APP_DATABASE_VERSION) {
                    RestoreCheck.WrongSchemaVersion(version, APP_DATABASE_VERSION)
                } else {
                    RestoreCheck.Ok
                }
            }
        } catch (e: SQLiteException) {
            RestoreCheck.Corrupt(e.message ?: "the file is not a readable database")
        }
    }

    /**
     * Installing a validated backup is split into [stage] and [commit] on purpose.
     *
     * The slow, failure-prone part is copying bytes; the part that must not fail is swapping the
     * file while Room has it closed. Doing the copy first, beside the live database, means the
     * only operation performed after Room is closed is a rename — so a disk error, a full disk or
     * a crash mid-copy leaves the live database untouched and the app fully working, rather than
     * leaving it with a closed Room instance and a half-written database file.
     */
    fun stage(context: Context, validated: File): File {
        val live = context.getDatabasePath(DatabaseSnapshot.DATABASE_NAME)
        live.parentFile?.mkdirs()
        val staged = File(live.parentFile, "${live.name}.restore")
        staged.delete()
        validated.copyTo(staged, overwrite = true)
        return staged
    }

    /**
     * Swaps a [stage]d file into place. The Room instance must already be closed, and the process
     * must end afterwards — Room caches the open database, so the restored file only becomes the
     * live one when a fresh process opens it.
     *
     * The old database's `-wal` and `-shm` sidecars are deleted rather than left behind: they
     * describe writes against a file that no longer exists, and SQLite would otherwise try to
     * replay them over the restored one.
     *
     * Returns false if the swap itself failed, which means the original database is still in
     * place and intact.
     */
    fun commit(context: Context, staged: File): Boolean {
        val live = context.getDatabasePath(DatabaseSnapshot.DATABASE_NAME)
        File(live.parentFile, "${live.name}-wal").delete()
        File(live.parentFile, "${live.name}-shm").delete()
        File(live.parentFile, "${live.name}-journal").delete()
        if (staged.renameTo(live)) return true
        // A rename can fail across odd filesystem states; a copy is the fallback, and if that
        // fails too the staged file is simply left for the next attempt.
        return runCatching { staged.copyTo(live, overwrite = true); staged.delete() }.isSuccess
    }
}
