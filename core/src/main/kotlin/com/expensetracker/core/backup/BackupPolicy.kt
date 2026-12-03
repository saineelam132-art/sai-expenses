package com.expensetracker.core.backup

/**
 * Identifies the exact state of the database, so a scheduled backup can tell "nothing has
 * changed since last time" from "there is new data" and skip the upload entirely.
 *
 * This is what makes a frequent safety-net schedule cheap. A periodic job that uploads
 * unconditionally every half hour costs the user battery and mobile data 48 times a day to
 * re-send bytes Drive already has; one that compares this token first costs a few database
 * counts and then does nothing.
 *
 * [rowCount] and [latestTransactionId] together catch the cases a single counter misses: inserts
 * move both, a delete moves only the count, and an edit moves neither — which is why
 * [lastModifiedMillis] (the database file's own mtime) is also part of it. Any write SQLite makes
 * touches the file, so a changed category or a corrected kind still produces a new token.
 */
data class BackupStateToken(
    val rowCount: Long,
    val latestTransactionId: Long,
    val lastModifiedMillis: Long,
) {
    /** Compact form, so the last-backed-up token can be kept in preferences as one string. */
    fun encode(): String = "$rowCount:$latestTransactionId:$lastModifiedMillis"

    companion object {
        fun decode(raw: String?): BackupStateToken? {
            val parts = raw?.split(":") ?: return null
            if (parts.size != 3) return null
            val row = parts[0].toLongOrNull() ?: return null
            val latest = parts[1].toLongOrNull() ?: return null
            val modified = parts[2].toLongOrNull() ?: return null
            return BackupStateToken(row, latest, modified)
        }
    }
}

/** What a backup attempt did, for the Settings indicator and for deciding whether to retry. */
enum class BackupOutcome {
    /** Uploaded. */
    UPLOADED,

    /** Nothing had changed since the last successful upload, so nothing was sent. */
    SKIPPED_UNCHANGED,

    /** Not signed in to a Google account, or backup is switched off. Not an error. */
    NOT_CONFIGURED,

    /** Something went wrong that is likely to work later — no network, a timeout, a 5xx, an
     * expired token. Worth retrying. */
    TRANSIENT_FAILURE,

    /** Something went wrong that retrying will not fix — Drive is out of storage, access was
     * revoked, the account was removed. Needs the user to act, so retrying just burns battery. */
    PERMANENT_FAILURE,
}

/**
 * Decides how often the database is actually uploaded, and classifies failures.
 *
 * **The scheduling question, and the answer.** The two obvious options are "upload after every
 * captured transaction" and "upload on a fixed 15–30 minute timer". Both are worse than
 * combining them, because they fail in opposite directions:
 *
 *  - *Per transaction* is wasteful in a way that isn't obvious from the payload size. The
 *    database gzips to tens of kilobytes, so the bytes are irrelevant — the cost is the cellular
 *    radio. Each upload wakes it and holds it in a high-power state for ten to twenty seconds
 *    afterwards whether or not anything else is sent. And transactions do not arrive evenly:
 *    one card payment can produce a bank SMS, a UPI app notification and a payment screen within
 *    seconds of each other, so "per transaction" means three radio wake-ups for one purchase.
 *  - *A fixed timer* leaves a window where a transaction exists only on the phone. On a 30-minute
 *    timer, a phone lost at the wrong moment loses up to half an hour of entries — which is
 *    precisely the failure this feature exists to prevent.
 *
 * So: **every capture schedules an upload [DEBOUNCE_MILLIS] in the future, replacing any upload
 * already scheduled.** A burst of three messages produces one upload, two minutes after the last
 * of them. Steady-state lag is two minutes rather than zero, and the radio wakes once per burst
 * rather than once per message. A [SAFETY_NET_MINUTES] periodic job sits behind that purely as a
 * backstop, and because of [BackupStateToken] it does nothing at all when nothing has changed.
 */
object BackupPolicy {

    /**
     * How long to wait after a transaction before uploading, restarting the clock on each new
     * one. Two minutes is long enough to absorb a multi-message burst from one purchase and short
     * enough that the amount of data at risk stays trivial.
     */
    const val DEBOUNCE_MILLIS: Long = 2 * 60 * 1000L

    /**
     * The periodic backstop, in minutes. Covers the one case the debounced job cannot: a trigger
     * that never fired because the database was changed by something other than a capture (an
     * edit in Setup, a restored loan schedule). WorkManager will not run a periodic job more
     * often than every 15 minutes, so this cannot be set lower than that in practice.
     */
    const val SAFETY_NET_MINUTES: Long = 30L

    /**
     * How many uploads to keep in the Drive folder.
     *
     * More than one on purpose. If a snapshot is taken while the database is in some bad state —
     * a half-applied edit, a disk error mid-copy — a single-slot scheme would overwrite the last
     * good copy with the bad one and the backup would be worth nothing at the moment it was
     * needed. Three generations means the two previous good copies survive one bad upload. The
     * cost is three small files in the user's Drive quota.
     */
    const val GENERATIONS_TO_KEEP: Int = 3

    /** Backup file name for a snapshot taken at [atMillis]. Sorts chronologically as a string,
     * which is what lets the oldest be identified without parsing dates back out. */
    fun fileName(atMillis: Long): String = "$FILE_PREFIX$atMillis$FILE_SUFFIX"

    private const val FILE_PREFIX = "expense-tracker-backup-"
    private const val FILE_SUFFIX = ".db.gz"

    /** The millisecond timestamp encoded in a backup's name, or null if the name isn't one of
     * ours — so a stray file in the folder is left alone rather than deleted as "old". */
    fun timestampOf(fileName: String): Long? {
        if (!fileName.startsWith(FILE_PREFIX) || !fileName.endsWith(FILE_SUFFIX)) return null
        return fileName.removePrefix(FILE_PREFIX).removeSuffix(FILE_SUFFIX).toLongOrNull()
    }

    /**
     * Which of the backups currently in the folder should be deleted, keeping the newest
     * [GENERATIONS_TO_KEEP]. Files whose names this app doesn't recognise are never returned:
     * deleting something it cannot identify is not this code's business.
     */
    fun obsoleteBackups(fileNames: List<String>, keep: Int = GENERATIONS_TO_KEEP): List<String> =
        fileNames
            .mapNotNull { name -> timestampOf(name)?.let { name to it } }
            .sortedByDescending { it.second }
            .drop(keep)
            .map { it.first }

    /** The newest recognisable backup in the folder — the one a restore should offer. */
    fun newestBackup(fileNames: List<String>): String? =
        fileNames
            .mapNotNull { name -> timestampOf(name)?.let { name to it } }
            .maxByOrNull { it.second }
            ?.first

    /** Whether an upload is needed, given where the database is now and what was last uploaded. */
    fun shouldUpload(current: BackupStateToken, lastUploaded: BackupStateToken?): Boolean =
        current != lastUploaded

    /**
     * Whether a failure is worth retrying. Drive reports "out of storage" and "you revoked
     * access" with the same kind of 4xx as a malformed request, and none of those get better on
     * their own — retrying them on every trigger would wake the radio indefinitely for an upload
     * that cannot succeed. Everything else (no network, timeouts, 5xx, a stale token) is assumed
     * temporary.
     */
    fun classifyHttpStatus(status: Int): BackupOutcome = when {
        status in 200..299 -> BackupOutcome.UPLOADED
        // 401 is a token that has expired or been revoked. Worth exactly one more go with a
        // freshly fetched token, which the caller does before reporting a failure at all; by the
        // time it reaches here it has already failed twice, so treat it as needing the user.
        status == 401 || status == 403 -> BackupOutcome.PERMANENT_FAILURE
        status == 404 -> BackupOutcome.PERMANENT_FAILURE
        status == 429 -> BackupOutcome.TRANSIENT_FAILURE
        status in 500..599 -> BackupOutcome.TRANSIENT_FAILURE
        else -> BackupOutcome.TRANSIENT_FAILURE
    }
}
