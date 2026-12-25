package com.expensetracker.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

const val APP_DATABASE_VERSION = 8

@Database(
    entities = [
        TransactionEntity::class,
        MerchantRuleEntity::class,
        KeywordRuleEntity::class,
        BudgetEntity::class,
        AccountEntity::class,
        LedgerAccountEntity::class,
        ContactEntity::class,
        LoanScheduleEntity::class,
        RecurringBillEntity::class,
        CustomCategoryEntity::class,
        FamilyDebtEntity::class,
        SisterExpenseEntity::class,
        IncomePhaseEntity::class,
        IncomePlanSettingsEntity::class,
    ],
    version = APP_DATABASE_VERSION,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao
    abstract fun merchantRuleDao(): MerchantRuleDao
    abstract fun keywordRuleDao(): KeywordRuleDao
    abstract fun budgetDao(): BudgetDao
    abstract fun accountDao(): AccountDao
    abstract fun ledgerAccountDao(): LedgerAccountDao
    abstract fun contactDao(): ContactDao
    abstract fun loanScheduleDao(): LoanScheduleDao
    abstract fun recurringBillDao(): RecurringBillDao
    abstract fun customCategoryDao(): CustomCategoryDao
    abstract fun familyDao(): FamilyDao
    abstract fun incomePlanDao(): IncomePlanDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE transactions ADD COLUMN isIgnored INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS family_debts (
                        id TEXT NOT NULL PRIMARY KEY,
                        holder TEXT NOT NULL,
                        lenderName TEXT NOT NULL,
                        principalAmount TEXT NOT NULL,
                        rateMode TEXT NOT NULL,
                        rateValue TEXT NOT NULL,
                        compounding TEXT NOT NULL,
                        startDate INTEGER NOT NULL,
                        repaidAmount TEXT NOT NULL,
                        isSettled INTEGER NOT NULL,
                        notes TEXT,
                        createdAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS sister_expenses (
                        id TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        amount TEXT NOT NULL,
                        date INTEGER NOT NULL,
                        notes TEXT,
                        createdAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_referenceId ON transactions (referenceId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_transactionDateTime ON transactions (transactionDateTime)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_accountId ON transactions (accountId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_kind ON transactions (kind)")
            }
        }

        /**
         * Adds the entered income plan: the phases of income and the living cost the payoff plan
         * is built from. Nothing is back-filled — an empty plan is the honest starting state, and
         * the Family tab asks for it rather than inventing numbers.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS income_phases (
                        id TEXT NOT NULL PRIMARY KEY,
                        label TEXT NOT NULL,
                        monthlyIncome TEXT NOT NULL,
                        startMonth TEXT NOT NULL,
                        endMonth TEXT,
                        sortOrder INTEGER NOT NULL,
                        createdAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS income_plan_settings (
                        id INTEGER NOT NULL PRIMARY KEY,
                        monthlyLivingCost TEXT NOT NULL,
                        monthlyBuffer TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "expense_tracker.db",
                )
                    .addMigrations(MIGRATION_6_7, MIGRATION_7_8)
                    .build()
                INSTANCE = instance
                instance
            }
        }

        fun getDatabase(context: Context): AppDatabase = getInstance(context)
    }
}