package com.expensetracker.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

const val APP_DATABASE_VERSION = 10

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
        ExtraMoneyEntity::class,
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
    abstract fun extraMoneyDao(): ExtraMoneyDao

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

        /**
         * Everything the multi-factor payoff comparison needs to know about a debt beyond its
         * size and rate: who it is owed to, whether the date can move, what paying early or late
         * costs, and when it is due.
         *
         * Every column is added with a default that matches what these debts already were — an
         * informal, flexible loan with no instalment and no charges — so nothing already entered
         * changes meaning. New columns only; no row is rewritten.
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // SQLite needs a default on a NOT NULL column added to an existing table. The
                // entity deliberately does not declare @ColumnInfo(defaultValue=...), so Room
                // does not compare defaults and these stay compatible.
                db.execSQL("ALTER TABLE family_debts ADD COLUMN interestPaidAmount TEXT NOT NULL DEFAULT '0'")
                db.execSQL("ALTER TABLE family_debts ADD COLUMN lenderType TEXT NOT NULL DEFAULT 'INFORMAL'")
                db.execSQL("ALTER TABLE family_debts ADD COLUMN flexibility TEXT NOT NULL DEFAULT 'FLEXIBLE'")
                db.execSQL("ALTER TABLE family_debts ADD COLUMN prepaymentChargePercent REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE family_debts ADD COLUMN latePenaltyAmount TEXT NOT NULL DEFAULT '0'")
                // Nullable: absent means "no such date / no instalment", which is the truth for
                // an informal loan rather than a value worth inventing.
                db.execSQL("ALTER TABLE family_debts ADD COLUMN dueDate INTEGER")
                db.execSQL("ALTER TABLE family_debts ADD COLUMN tenureMonths INTEGER")
                db.execSQL("ALTER TABLE family_debts ADD COLUMN minimumPayment TEXT")
            }
        }

        /**
         * What the simple monthly plan needs: who actually repays each debt, when repayment
         * begins, whether a subsidy covers the interest until then, which debt jumps the queue,
         * the cushion to build before any extra goes at the debts, and a log of money that
         * arrived outside the monthly income.
         *
         * Columns only. Every NOT NULL one defaults to what these debts already meant — mine,
         * repaying now, no subsidy, not pinned, no cushion — so nothing already entered changes
         * meaning and no row is rewritten.
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE family_debts ADD COLUMN repaidBy TEXT NOT NULL DEFAULT 'ME'")
                db.execSQL("ALTER TABLE family_debts ADD COLUMN interestCoveredBySubsidy INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE family_debts ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
                // Nullable: no repayment-start date means repayment has already begun, which is
                // true of every debt entered before this migration.
                db.execSQL("ALTER TABLE family_debts ADD COLUMN repaymentStartDate INTEGER")

                db.execSQL("ALTER TABLE income_plan_settings ADD COLUMN cushionTarget TEXT NOT NULL DEFAULT '0'")
                db.execSQL("ALTER TABLE income_plan_settings ADD COLUMN cushionSaved TEXT NOT NULL DEFAULT '0'")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS extra_money (
                        id TEXT NOT NULL PRIMARY KEY,
                        amount TEXT NOT NULL,
                        type TEXT NOT NULL,
                        note TEXT,
                        receivedOn INTEGER NOT NULL,
                        appliedToDebtId TEXT,
                        appliedToDebtName TEXT,
                        createdAtMillis INTEGER NOT NULL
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
                    .addMigrations(MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10)
                    .build()
                INSTANCE = instance
                instance
            }
        }

        fun getDatabase(context: Context): AppDatabase = getInstance(context)
    }
}