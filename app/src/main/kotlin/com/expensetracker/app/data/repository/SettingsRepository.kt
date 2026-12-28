package com.expensetracker.app.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.math.BigDecimal

private val Context.dataStore by preferencesDataStore(name = "settings")

/** Small key-value app settings — everything else lives in Room. */
class SettingsRepository(private val context: Context) {

    val largeTransactionThreshold: Flow<BigDecimal> =
        context.dataStore.data.map { prefs ->
            BigDecimal.valueOf(prefs[LARGE_TXN_THRESHOLD] ?: DEFAULT_LARGE_TXN_THRESHOLD)
        }

    suspend fun setLargeTransactionThreshold(value: BigDecimal) {
        context.dataStore.edit { it[LARGE_TXN_THRESHOLD] = value.toDouble() }
    }

    val encryptedBackupEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[ENCRYPTED_BACKUP_ENABLED] ?: false }

    suspend fun setEncryptedBackupEnabled(enabled: Boolean) {
        context.dataStore.edit { it[ENCRYPTED_BACKUP_ENABLED] = enabled }
    }

    val weeklySummaryEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[WEEKLY_SUMMARY_ENABLED] ?: true }

    suspend fun setWeeklySummaryEnabled(enabled: Boolean) {
        context.dataStore.edit { it[WEEKLY_SUMMARY_ENABLED] = enabled }
    }

    /**
     * Whether the one-time explanation for the payment-screen reader has been shown.
     *
     * Stored so it is shown once and then never again, however the user answered. Declining is a
     * decision, not a thing to re-ask about on every launch — the switch stays available in
     * Settings for as long as they want it.
     */
    val screenReaderPromptSeen: Flow<Boolean> =
        context.dataStore.data.map { it[SCREEN_READER_PROMPT_SEEN] ?: false }

    suspend fun setScreenReaderPromptSeen(seen: Boolean) {
        context.dataStore.edit { it[SCREEN_READER_PROMPT_SEEN] = seen }
    }

    /**
     * Whether the app asks for a fingerprint (or the device PIN) every time it comes to the
     * foreground. Defaults to **on**: this app shows net worth, balances and every transaction,
     * so the safe default is the protective one, and someone who wants it off can say so.
     */
    val appLockEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[APP_LOCK_ENABLED] ?: true }

    suspend fun setAppLockEnabled(enabled: Boolean) {
        context.dataStore.edit { it[APP_LOCK_ENABLED] = enabled }
    }

    /**
     * Where the amber and red marks sit on a debt's interest ratios.
     *
     * Editable because the right line depends on the borrower, not on arithmetic: 10% of what
     * you borrowed, gone on interest, is alarming on a six-month loan and unremarkable on a
     * five-year one.
     */
    val ratioAmberThreshold: Flow<Double> =
        context.dataStore.data.map { it[RATIO_AMBER] ?: DEFAULT_RATIO_AMBER }

    val ratioRedThreshold: Flow<Double> =
        context.dataStore.data.map { it[RATIO_RED] ?: DEFAULT_RATIO_RED }

    suspend fun setRatioThresholds(amber: Double, red: Double) {
        context.dataStore.edit {
            // A red line below the amber one would silently stop amber ever showing.
            val safeAmber = amber.coerceIn(0.0, 5.0)
            it[RATIO_AMBER] = safeAmber
            it[RATIO_RED] = red.coerceIn(safeAmber, 5.0)
        }
    }

    /**
     * The weights behind the "My weighting" plan.
     *
     * Stored as plain numbers rather than a serialised object so that adding a factor later
     * cannot fail to read back an old value — a missing key simply falls back to its default.
     */
    val planWeights: Flow<Map<String, Double>> =
        context.dataStore.data.map { prefs ->
            WEIGHT_KEYS.mapNotNull { (name, key) -> prefs[key]?.let { name to it } }.toMap()
        }

    suspend fun setPlanWeight(name: String, value: Double) {
        val key = WEIGHT_KEYS[name] ?: return
        context.dataStore.edit { it[key] = value.coerceIn(0.0, 2.0) }
    }

    suspend fun resetPlanWeights() {
        context.dataStore.edit { prefs -> WEIGHT_KEYS.values.forEach { prefs.remove(it) } }
    }

    /** Name variants that identify "this is me" as a payee — used to tell a Slice loan
     * disbursement (sent to myself) apart from a Slice-funded payment to a merchant. */
    val ownNameVariants: Flow<Set<String>> =
        context.dataStore.data.map { it[OWN_NAME_VARIANTS] ?: DEFAULT_OWN_NAME_VARIANTS }

    suspend fun setOwnNameVariants(names: Set<String>) {
        context.dataStore.edit { it[OWN_NAME_VARIANTS] = names }
    }

    companion object {
        const val DEFAULT_LARGE_TXN_THRESHOLD = 5000.0
        /**
         * Empty on purpose. These are the names that identify "this is me" as a payee, and they
         * belong to whoever installed the app — so they are typed into Setup and kept on the
         * device, never shipped in the source. An existing install keeps whatever it already
         * stored; a fresh one asks.
         */
        val DEFAULT_OWN_NAME_VARIANTS = emptySet<String>()
        private val LARGE_TXN_THRESHOLD = doublePreferencesKey("large_transaction_threshold")
        private val ENCRYPTED_BACKUP_ENABLED = booleanPreferencesKey("encrypted_backup_enabled")
        private val WEEKLY_SUMMARY_ENABLED = booleanPreferencesKey("weekly_summary_enabled")
        private val SCREEN_READER_PROMPT_SEEN = booleanPreferencesKey("screen_reader_prompt_seen")
        private val APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        private val OWN_NAME_VARIANTS = stringSetPreferencesKey("own_name_variants")
    }
}

private val RATIO_AMBER = doublePreferencesKey("ratio_amber_threshold")
private val RATIO_RED = doublePreferencesKey("ratio_red_threshold")
private const val DEFAULT_RATIO_AMBER = 0.10
private const val DEFAULT_RATIO_RED = 0.15

/** One key per weight slider, by the name the UI shows. */
private val WEIGHT_KEYS: Map<String, androidx.datastore.preferences.core.Preferences.Key<Double>> = mapOf(
    "Interest rate" to doublePreferencesKey("weight_rate"),
    "Interest already cost" to doublePreferencesKey("weight_interest_ratio"),
    "Deadline close" to doublePreferencesKey("weight_tenure"),
    "Small balance" to doublePreferencesKey("weight_balance"),
    "Penalty risk" to doublePreferencesKey("weight_penalty"),
    "Lender won't wait" to doublePreferencesKey("weight_flexibility"),
    "Whose debt it is" to doublePreferencesKey("weight_owner"),
)
