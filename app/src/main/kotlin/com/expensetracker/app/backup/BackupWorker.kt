package com.expensetracker.app.backup

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.core.backup.BackupOutcome
import com.expensetracker.core.backup.BackupPolicy
import java.util.concurrent.TimeUnit

/**
 * Runs one backup cycle in the background.
 *
 * WorkManager rather than a coroutine on the application scope, for three reasons that all
 * matter here: the work survives the process being killed (routine on this device's OEM build),
 * it will not run at all until there is a network (so being offline defers rather than fails),
 * and it is the only scheduler Android will honour while the app is not in the foreground.
 */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = ExpenseTrackerApp.from(applicationContext)
        // Only "Back up now" forces an upload of an unchanged database — see runNow.
        val force = inputData.getBoolean(KEY_FORCE, false)
        val outcome = app.backupRepository.backUpNow(force = force)
        Log.d(LOG_TAG, "backup cycle finished: $outcome")

        return when (outcome) {
            // Nothing to do and nothing wrong. The common case for the periodic job.
            BackupOutcome.UPLOADED, BackupOutcome.SKIPPED_UNCHANGED, BackupOutcome.NOT_CONFIGURED ->
                Result.success()

            // Result.retry() hands this to WorkManager's own exponential backoff, which is what
            // "retry on the next natural trigger" should mean in practice — it also re-applies
            // the network constraint, so a retry does not fire while still offline.
            BackupOutcome.TRANSIENT_FAILURE -> Result.retry()

            // Out of Drive storage, or access revoked. Retrying cannot fix either, and backing
            // off forever would keep waking the radio. Settings shows the error; the next real
            // trigger will try again once something changes.
            BackupOutcome.PERMANENT_FAILURE -> Result.failure()
        }
    }

    companion object {
        const val LOG_TAG = "Backup"

        private const val KEY_FORCE = "force"
        private const val DEBOUNCED_WORK = "backup-debounced"
        private const val PERIODIC_WORK = "backup-periodic"

        /** Backups are worth a little mobile data (tens of kilobytes) but not a dropped one, so
         * the only constraint is "there is a network". */
        private val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        /**
         * Called after a transaction is captured or resolved. Replaces any upload already
         * waiting, which is what turns a burst of messages from one purchase into a single
         * upload — see [BackupPolicy] for why that is the chosen tradeoff rather than uploading
         * per transaction or on a fixed timer.
         */
        fun scheduleAfterChange(context: Context) {
            val request = OneTimeWorkRequestBuilder<BackupWorker>()
                .setConstraints(constraints)
                .setInitialDelay(BackupPolicy.DEBOUNCE_MILLIS, TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(DEBOUNCED_WORK, ExistingWorkPolicy.REPLACE, request)
        }

        /**
         * The periodic backstop, enqueued once at app start. KEEP rather than UPDATE so restarts
         * do not reset its interval and push the next run further away each time.
         *
         * This job does almost nothing almost every time it runs: [BackupRepository] compares the
         * database's state token against what was last uploaded and skips without touching the
         * network when they match. That is what makes a half-hourly schedule affordable.
         */
        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<BackupWorker>(
                BackupPolicy.SAFETY_NET_MINUTES,
                TimeUnit.MINUTES,
            ).setConstraints(constraints).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** "Back up now" in Settings: no delay, and it uploads even if nothing changed, because
         * the user pressed it to find out whether backups work. */
        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<BackupWorker>()
                .setConstraints(constraints)
                .setInputData(workDataOf(KEY_FORCE to true))
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(DEBOUNCED_WORK, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
