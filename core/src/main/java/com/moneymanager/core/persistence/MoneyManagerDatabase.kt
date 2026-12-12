package com.moneymanager.core.persistence

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CurrencyEntity::class,
        ExchangeRateEntity::class,
        AccountEntity::class,
        CreditCardDetailsEntity::class,
        CategoryEntity::class,
        TagEntity::class,
        DebtEntity::class,
        RecurringRuleEntity::class,
        ImportBatchEntity::class,
        MerchantRuleEntity::class,
        TransactionEntity::class,
        TransactionFtsEntity::class,
        TransactionSplitEntity::class,
        TransactionTagEntity::class,
        BudgetEntity::class,
        AppSettingEntity::class,
    ],
    views = [
        AccountBalanceView::class,
        DebtBalanceView::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class MoneyManagerDatabase : RoomDatabase() {
    abstract fun currencyDao(): CurrencyDao
    abstract fun exchangeRateDao(): ExchangeRateDao
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun tagDao(): TagDao
    abstract fun debtDao(): DebtDao
    abstract fun recurringRuleDao(): RecurringRuleDao
    abstract fun importBatchDao(): ImportBatchDao
    abstract fun merchantRuleDao(): MerchantRuleDao
    abstract fun transactionDao(): TransactionDao
    abstract fun budgetDao(): BudgetDao
    abstract fun appSettingDao(): AppSettingDao

    companion object {
        const val DB_NAME = "money_manager.db"

        fun buildPersistent(context: Context): MoneyManagerDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                MoneyManagerDatabase::class.java,
                DB_NAME,
            )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addCallback(DatabaseIntegrityCallback)
                .build()
        }

        fun buildInMemory(context: Context): MoneyManagerDatabase {
            return Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                MoneyManagerDatabase::class.java,
            )
                .allowMainThreadQueries()
                .addCallback(DatabaseIntegrityCallback)
                .build()
        }
    }

    private object DatabaseIntegrityCallback : Callback() {
        override fun onOpen(db: SupportSQLiteDatabase) {
            super.onOpen(db)
            db.execSQL("PRAGMA foreign_keys = ON")
            runCatching { db.execSQL("PRAGMA optimize = 0x10002") }
        }
    }
}
