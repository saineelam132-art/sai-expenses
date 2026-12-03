package com.expensetracker.app.backup

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.expensetracker.app.data.db.AppDatabase
import com.expensetracker.app.diagnostics.CrashLog
import com.expensetracker.core.backup.BackupOutcome
import com.expensetracker.core.backup.BackupPolicy
import com.expensetracker.core.backup.BackupStateToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private val Context.backupStore by preferencesDataStore(name = "backup")

/** What Settings shows about the state of backups. */
data class BackupStatus(
    val enabled: Boolean,
    val accountEmail: String?,
    val lastSuccessMillis: Long?,
    val lastAttemptMillis: Long?,
    val lastError: String?,
) {
    val isConfigured: Boolean get() = enabled && accountEmail != null

    /** True when backups are set up but nothing has ever succeeded — the state most worth
     * surfacing, because it looks configured while protecting nothing. */
    val configuredButNeverSucceeded: Boolean get() = isConfigured && lastSuccessMillis == null
}

/**
 * Owns the backup cycle: snapshot the database, upload it to Drive, prune old generations,
 * remember what happened.
 *
 * **Failure is never the user's problem during normal use.** Every path through [backUpNow]
 * returns a [BackupOutcome] and throws nothing. No network, Drive out of storage, a revoked
 * token, a corrupt read — all of it is recorded via [CrashLog] and in [lastError] for Settings to
 * show, and the next trigger tries again. Nothing here can block a capture or fail a transaction:
 * the backup runs in its own WorkManager job, and the only thing it does to the database is read
 * it and run a WAL checkpoint.
 *
 * **It reads the database and nothing else.** It never goes near the SMS inbox, a notification
 * or a payment screen: the only input is the already-processed database, captured messages
 * included, which is what makes a restored ledger auditable against its own evidence.
 */
class BackupRepository(
    private val context: Context,
    private val database: AppDatabase,
    private val drive: DriveAppDataClient = DriveAppDataClient(),
) {

    val status: Flow<BackupStatus> = context.backupStore.data.map { prefs ->
        BackupStatus(
            enabled = prefs[ENABLED] ?: true,
            accountEmail = prefs[ACCOUNT_EMAIL],
            lastSuccessMillis = prefs[LAST_SUCCESS_AT],
            lastAttemptMillis = prefs[LAST_ATTEMPT_AT],
            lastError = prefs[LAST_ERROR],
        )
    }

    suspend fun setEnabled(enabled: Boolean) {
        context.backupStore.edit { it[ENABLED] = enabled }
    }

    /** Records the account the user picked. Called from the sign-in result on the main thread's
     * coroutine; the first upload is scheduled separately. */
    suspend fun setAccount(email: String?) {
        context.backupStore.edit { prefs ->
            if (email == null) {
                prefs.remove(ACCOUNT_EMAIL)
            } else {
                prefs[ACCOUNT_EMAIL] = email
            }
            // A new account has none of this app's backups in it yet, so whatever was last
            // uploaded to the previous one says nothing about what this one needs.
            prefs.remove(LAST_UPLOADED_TOKEN)
            prefs.remove(LAST_SUCCESS_AT)
            prefs.remove(LAST_ERROR)
        }
    }

    /**
     * Runs one backup cycle. Safe to call from anywhere; serialized through [uploadMutex] so a
     * debounced job and the periodic safety net cannot snapshot the database at the same time.
     */
    suspend fun backUpNow(force: Boolean = false): BackupOutcome = uploadMutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val settings = status.first()
                val account = DriveAuth.authorisedAccount(context)
                if (!settings.enabled || account?.email == null) return@withContext BackupOutcome.NOT_CONFIGURED

                val current = DatabaseSnapshot.currentToken(context, database)
                val lastUploaded = BackupStateToken.decode(
                    context.backupStore.data.first()[LAST_UPLOADED_TOKEN],
                )
                if (!force && !BackupPolicy.shouldUpload(current, lastUploaded)) {
                    return@withContext BackupOutcome.SKIPPED_UNCHANGED
                }

                markAttempt()
                uploadSnapshot(account.email!!, current)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                CrashLog.record(context, "BackupRepository.backUpNow", t)
                recordFailure(t.message ?: t::class.java.simpleName)
                BackupOutcome.TRANSIENT_FAILURE
            }
        }
    }

    private suspend fun uploadSnapshot(accountEmail: String, token: BackupStateToken): BackupOutcome {
        val workDir = File(context.cacheDir, "backup").apply { mkdirs() }
        val takenAt = System.currentTimeMillis()
        val archive = File(workDir, BackupPolicy.fileName(takenAt))

        return try {
            DatabaseSnapshot.create(context, database, archive)
            // One retry with a fresh token, and only for a 401. Access tokens are short-lived, so
            // "the token I had went stale between jobs" is an ordinary event rather than an error
            // worth reporting; anything else is reported on the first failure.
            val outcome = withFreshToken(accountEmail) { accessToken ->
                drive.upload(accessToken, archive.name, archive)
                prune(accessToken)
            }
            if (outcome == BackupOutcome.UPLOADED) recordSuccess(takenAt, token)
            outcome
        } finally {
            archive.delete()
        }
    }

    /**
     * Runs [block] with an access token, retrying exactly once with a freshly fetched token if
     * Drive rejects the first one as unauthorized.
     */
    private suspend fun withFreshToken(accountEmail: String, block: (String) -> Unit): BackupOutcome {
        var token = try {
            DriveAuth.accessToken(context, accountEmail)
        } catch (e: Exception) {
            CrashLog.record(context, "BackupRepository.token", e)
            recordFailure("could not get a Google token: ${e.message}")
            return BackupOutcome.TRANSIENT_FAILURE
        }

        repeat(2) { attempt ->
            try {
                block(token)
                return BackupOutcome.UPLOADED
            } catch (e: DriveHttpException) {
                if (e.status == 401 && attempt == 0) {
                    DriveAuth.invalidate(context, token)
                    token = runCatching { DriveAuth.accessToken(context, accountEmail) }.getOrNull()
                        ?: return BackupOutcome.TRANSIENT_FAILURE
                    return@repeat
                }
                val classified = BackupPolicy.classifyHttpStatus(e.status)
                CrashLog.record(context, "BackupRepository.upload", e)
                recordFailure(e.message)
                return classified
            } catch (e: IOException) {
                // No network, DNS failure, a dropped connection. The commonest case by far, and
                // the one the user must never be told about: it fixes itself.
                CrashLog.record(context, "BackupRepository.upload", e)
                recordFailure(e.message ?: "no connection")
                return BackupOutcome.TRANSIENT_FAILURE
            }
        }
        return BackupOutcome.TRANSIENT_FAILURE
    }

    /** Deletes generations past [BackupPolicy.GENERATIONS_TO_KEEP]. A failure here is not a
     * failed backup — the upload already succeeded — so it is logged and ignored. */
    private fun prune(accessToken: String) {
        runCatching {
            val existing = drive.list(accessToken)
            BackupPolicy.obsoleteBackups(existing.map { it.name }).forEach { name ->
                existing.firstOrNull { it.name == name }?.let { drive.delete(accessToken, it.id) }
            }
        }.onFailure { CrashLog.record(context, "BackupRepository.prune", it) }
    }

    /** The newest backup available to the signed-in account, for the restore offer in Setup. */
    suspend fun findRestorableBackup(): DriveFile? = withContext(Dispatchers.IO) {
        try {
            val account = DriveAuth.authorisedAccount(context) ?: return@withContext null
            val email = account.email ?: return@withContext null
            val token = DriveAuth.accessToken(context, email)
            val files = drive.list(token)
            val newest = BackupPolicy.newestBackup(files.map { it.name }) ?: return@withContext null
            files.firstOrNull { it.name == newest }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            CrashLog.record(context, "BackupRepository.findRestorableBackup", t)
            null
        }
    }

    /**
     * Downloads [backup], checks it, and installs it over the live database.
     *
     * Returns the reason it was refused, or [RestoreCheck.Ok] on success — in which case **the
     * caller must end the process**. Room has the old database file open and cached in memory; a
     * restored file only becomes the live one when Room next opens it, which means a fresh
     * process. Continuing in-process would show stale data and could write the old contents back
     * over the restored file.
     */
    suspend fun restoreFromBackup(backup: DriveFile): RestoreCheck = withContext(Dispatchers.IO) {
        val workDir = File(context.cacheDir, "restore").apply { mkdirs() }
        val archive = File(workDir, backup.name)
        val candidate = File(workDir, "restored.db")
        try {
            val account = DriveAuth.authorisedAccount(context)
                ?: return@withContext RestoreCheck.Corrupt("not signed in to Google")
            val email = account.email
                ?: return@withContext RestoreCheck.Corrupt("the signed-in account has no address")

            val token = DriveAuth.accessToken(context, email)
            drive.download(token, backup.id, archive)
            DatabaseSnapshot.gunzip(archive, candidate)

            when (val check = DatabaseRestore.validate(candidate)) {
                is RestoreCheck.Ok -> {
                    // Copy beside the live database first, while it is still open and working;
                    // only the rename happens after Room is closed. See DatabaseRestore.stage.
                    val staged = DatabaseRestore.stage(context, candidate)
                    database.close()
                    if (!DatabaseRestore.commit(context, staged)) {
                        RestoreCheck.Corrupt("the restored database could not be put into place")
                    } else {
                        // The restored contents were uploaded by some other install, so nothing
                        // is known about what this one has uploaded.
                        context.backupStore.edit { it.remove(LAST_UPLOADED_TOKEN) }
                        RestoreCheck.Ok
                    }
                }
                else -> check
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            CrashLog.record(context, "BackupRepository.restoreFromBackup", t)
            RestoreCheck.Corrupt(t.message ?: "the backup could not be downloaded")
        } finally {
            archive.delete()
            candidate.delete()
        }
    }

    private suspend fun markAttempt() {
        context.backupStore.edit { it[LAST_ATTEMPT_AT] = System.currentTimeMillis() }
    }

    private suspend fun recordSuccess(atMillis: Long, token: BackupStateToken) {
        context.backupStore.edit { prefs ->
            prefs[LAST_SUCCESS_AT] = atMillis
            prefs[LAST_UPLOADED_TOKEN] = token.encode()
            prefs.remove(LAST_ERROR)
        }
    }

    private suspend fun recordFailure(message: String) {
        context.backupStore.edit { it[LAST_ERROR] = message.take(MAX_ERROR_CHARS) }
    }

    private companion object {
        val ENABLED = booleanPreferencesKey("backup_enabled")
        val ACCOUNT_EMAIL = stringPreferencesKey("backup_account_email")
        val LAST_SUCCESS_AT = longPreferencesKey("backup_last_success_at")
        val LAST_ATTEMPT_AT = longPreferencesKey("backup_last_attempt_at")
        val LAST_ERROR = stringPreferencesKey("backup_last_error")
        val LAST_UPLOADED_TOKEN = stringPreferencesKey("backup_last_uploaded_token")

        const val MAX_ERROR_CHARS = 300

        /** Process-wide: two WorkManager jobs must not snapshot the database concurrently. */
        val uploadMutex = Mutex()
    }
}
