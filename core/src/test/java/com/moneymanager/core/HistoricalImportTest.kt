package com.moneymanager.core

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.SpendingPeriodMode
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.importexport.BackupService
import com.moneymanager.core.importexport.ImportExecutionService
import com.moneymanager.core.importexport.MmBackupImportMode
import com.moneymanager.core.importexport.MmBackupImporter
import com.moneymanager.core.importexport.ParsedStatementTransaction
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.SeedData
import com.moneymanager.core.persistence.SystemCategoryIds
import com.moneymanager.core.services.AccountService
import com.moneymanager.core.services.AnalyticsService
import com.moneymanager.core.services.CreateTransactionRequest
import com.moneymanager.core.services.FxConverter
import com.moneymanager.core.services.TransactionService
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HistoricalImportTest {

    private lateinit var context: Context
    private lateinit var db: MoneyManagerDatabase
    private lateinit var accountService: AccountService
    private lateinit var txService: TransactionService
    private lateinit var analyticsService: AnalyticsService
    private lateinit var importService: ImportExecutionService
    private lateinit var backupService: BackupService
    private lateinit var mmBackupImporter: MmBackupImporter

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        db = MoneyManagerDatabase.buildInMemory(context)
        SeedData.ensureSeeded(db)
        accountService = AccountService(db)
        txService = TransactionService(db)
        analyticsService = AnalyticsService(db)
        importService = ImportExecutionService(db)
        backupService = BackupService(db)
        mmBackupImporter = MmBackupImporter(db, context.cacheDir, FxConverter(db))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun analyticsArchiveImportLeavesActiveAccountsAndNetWorthUntouchedWhileShowing2024CategoryBreakdown() = runTest {
        val currentAcc = accountService.createAccount(
            name = "Kaspi Gold",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.KASPI,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 500_000_00L,
        )
        val netWorthBefore = analyticsService.computeNetWorth(CurrencyCode.KZT)
        assertEquals(500_000_00L, netWorthBefore)

        val rows2024 = listOf(
            ParsedStatementTransaction(
                occurredDate = LocalDate.of(2024, 3, 15),
                occurredAtIso = DateFormatting.middayUtcIso(LocalDate.of(2024, 3, 15)),
                type = TransactionType.EXPENSE,
                amountMinor = 45_000_00L,
                currencyCode = CurrencyCode.KZT,
                rawMerchant = "MAGNUM CASH&CARRY",
                normalizedMerchant = "Magnum",
                suggestedCategoryId = SystemCategoryIds.GROCERIES,
                source = ImportSource.KASPI_PDF,
            ),
            ParsedStatementTransaction(
                occurredDate = LocalDate.of(2024, 8, 22),
                occurredAtIso = DateFormatting.middayUtcIso(LocalDate.of(2024, 8, 22)),
                type = TransactionType.EXPENSE,
                amountMinor = 18_500_00L,
                currencyCode = CurrencyCode.KZT,
                rawMerchant = "COFFEEDOM ALMATY",
                normalizedMerchant = "CoffeeDom",
                suggestedCategoryId = SystemCategoryIds.DINING,
                source = ImportSource.KASPI_PDF,
            ),
        )

        val res = importService.executeImport(
            targetAccountId = ImportExecutionService.ANALYTICS_ARCHIVE_ACCOUNT_SENTINEL,
            source = ImportSource.KASPI_PDF,
            fileName = "kaspi_2024.pdf",
            parsedTransactions = rows2024,
            preserveAccountBalance = true,
        )
        assertEquals(2, res.importedCount)

        // Active accounts list and Net Worth must be 100% untouched
        val activeAccounts = db.accountDao().getAll().filter { it.isArchived == 0 }
        assertEquals(1, activeAccounts.size)
        assertEquals(currentAcc.id, activeAccounts.first().id)
        assertEquals(500_000_00L, db.accountDao().getBalanceByAccountId(currentAcc.id)!!.currentBalanceMinor)
        assertEquals(netWorthBefore, analyticsService.computeNetWorth(CurrencyCode.KZT))

        // Yearly category spending summary for 2024 must show both imported categories accurately
        val summary2024 = analyticsService.computeSpendingSummary(
            mode = SpendingPeriodMode.YEAR,
            anchorDate = LocalDate.of(2024, 6, 1),
            baseCurrencyCode = CurrencyCode.KZT,
        )
        assertEquals(63_500_00L, summary2024.expenseMinor)
        assertEquals(2, summary2024.categoryBreakdown.size)
        assertEquals(SystemCategoryIds.GROCERIES, summary2024.categoryBreakdown[0].categoryId)
        assertEquals(45_000_00L, summary2024.categoryBreakdown[0].amountMinor)
        assertEquals(SystemCategoryIds.DINING, summary2024.categoryBreakdown[1].categoryId)
        assertEquals(18_500_00L, summary2024.categoryBreakdown[1].amountMinor)
    }

    @Test
    fun statementImportWithPreserveBalanceKeepsBalanceZeroDriftAndRollsBackCleanly() = runTest {
        val acc = accountService.createAccount(
            name = "Halyk Card",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.HALYK,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 250_000_00L,
        )
        val rows = listOf(
            ParsedStatementTransaction(
                occurredDate = LocalDate.of(2024, 5, 10),
                occurredAtIso = DateFormatting.middayUtcIso(LocalDate.of(2024, 5, 10)),
                type = TransactionType.EXPENSE,
                amountMinor = 32_000_00L,
                currencyCode = CurrencyCode.KZT,
                rawMerchant = "SMALL MARKET",
                normalizedMerchant = "Small",
                suggestedCategoryId = SystemCategoryIds.GROCERIES,
                source = ImportSource.HALYK_PDF,
            ),
            ParsedStatementTransaction(
                occurredDate = LocalDate.of(2024, 5, 12),
                occurredAtIso = DateFormatting.middayUtcIso(LocalDate.of(2024, 5, 12)),
                type = TransactionType.INCOME,
                amountMinor = 10_000_00L,
                currencyCode = CurrencyCode.KZT,
                rawMerchant = "CASHBACK",
                normalizedMerchant = "Cashback",
                suggestedCategoryId = SystemCategoryIds.OTHER_INCOME,
                source = ImportSource.HALYK_PDF,
            ),
        )

        val res = importService.executeImport(
            targetAccountId = acc.id,
            source = ImportSource.HALYK_PDF,
            fileName = "halyk_2024.pdf",
            parsedTransactions = rows,
            preserveAccountBalance = true,
        )
        assertEquals(2, res.importedCount)
        assertEquals(250_000_00L, db.accountDao().getBalanceByAccountId(acc.id)!!.currentBalanceMinor)

        // Rollback must delete the imported transactions AND restore opening_balance_minor so balance stays 250,000
        val rolledBack = importService.rollbackImportBatch(res.batch.id)
        assertEquals(2, rolledBack)
        assertEquals(250_000_00L, db.accountDao().getBalanceByAccountId(acc.id)!!.currentBalanceMinor)
        assertEquals(250_000_00L, db.accountDao().getById(acc.id)!!.openingBalanceMinor)
    }

    @Test
    fun mmBackupHistoryOnlyImportPreservesExistingAccountsAndPopulatesHistoricalAnalytics() = runTest {
        val currentAcc = accountService.createAccount(
            name = "My Current Card",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.KASPI,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 400_000_00L,
        )
        val mmBytes = build2024MmBackupBytes()

        val first = mmBackupImporter.importBytes(mmBytes, "backup_2024.mmbackup", MmBackupImportMode.HISTORY_ONLY)
        assertEquals(MmBackupImportMode.HISTORY_ONLY, first.mode)
        assertEquals(0, first.accountsImported)
        assertEquals(1, first.transactionsImported)
        assertEquals(0, first.transfersImported)

        // Existing active account and Net Worth untouched
        val activeAccounts = db.accountDao().getAll().filter { it.isArchived == 0 }
        assertEquals(1, activeAccounts.size)
        assertEquals(currentAcc.id, activeAccounts.first().id)
        assertEquals(400_000_00L, analyticsService.computeNetWorth(CurrencyCode.KZT))

        // 2024 expense appears in Yearly spending analytics
        val summary2024 = analyticsService.computeSpendingSummary(
            mode = SpendingPeriodMode.YEAR,
            anchorDate = LocalDate.of(2024, 7, 1),
            baseCurrencyCode = CurrencyCode.KZT,
        )
        assertEquals(12_500_00L, summary2024.expenseMinor)
        assertEquals(SystemCategoryIds.DINING, summary2024.categoryBreakdown.first().categoryId)

        // Re-importing in HISTORY_ONLY is idempotent (skips duplicate)
        val second = mmBackupImporter.importBytes(mmBytes, "backup_2024.mmbackup", MmBackupImportMode.HISTORY_ONLY)
        assertEquals(0, second.transactionsImported)
        assertEquals(1, second.skippedDuplicates)
    }

    @Test
    fun jsonMergeImportNeverDeletesExistingDataAndPreservesNetWorth() = runTest {
        // Build a 2024 JSON backup in a separate DB
        val sourceDb = MoneyManagerDatabase.buildInMemory(context)
        SeedData.ensureSeeded(sourceDb)
        val srcAcc = AccountService(sourceDb).createAccount(
            name = "Old 2024 Card",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.KASPI,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 999_000_00L,
        )
        TransactionService(sourceDb).createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = srcAcc.id,
                amountMinor = 25_000_00L,
                currencyCode = CurrencyCode.KZT,
                categoryId = SystemCategoryIds.TRANSPORT,
                merchant = "Yandex Go",
                occurredAtIso = DateFormatting.middayUtcIso(LocalDate.of(2024, 11, 5)),
            ),
        )
        val jsonBytes = BackupService(sourceDb).exportJsonBytes()
        sourceDb.close()

        // Current user DB has their own current account & balance
        val myAcc = accountService.createAccount(
            name = "Active Freedom",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.FREEDOM,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 300_000_00L,
        )

        val added = backupService.mergeJsonBytes(jsonBytes)
        assertEquals(1, added)

        // Existing active account and Net Worth untouched
        val activeAccounts = db.accountDao().getAll().filter { it.isArchived == 0 }
        assertEquals(1, activeAccounts.size)
        assertEquals(myAcc.id, activeAccounts.first().id)
        assertEquals(300_000_00L, analyticsService.computeNetWorth(CurrencyCode.KZT))

        // 2024 spending shows up in category breakdown
        val summary2024 = analyticsService.computeSpendingSummary(
            mode = SpendingPeriodMode.YEAR,
            anchorDate = LocalDate.of(2024, 1, 1),
            baseCurrencyCode = CurrencyCode.KZT,
        )
        assertEquals(25_000_00L, summary2024.expenseMinor)
        assertEquals(SystemCategoryIds.TRANSPORT, summary2024.categoryBreakdown.first().categoryId)

        // Second merge skips duplicate cleanly
        assertEquals(0, backupService.mergeJsonBytes(jsonBytes))
        assertTrue(db.accountDao().getById(myAcc.id) != null)
    }

    private fun build2024MmBackupBytes(): ByteArray {
        val tempDb = File.createTempFile("hist2024_myfinance_", ".db", context.cacheDir)
        try {
            SQLiteDatabase.openOrCreateDatabase(tempDb, null).use { s ->
                s.execSQL("CREATE TABLE syncable_settings (uid TEXT PRIMARY KEY, value TEXT, isRemoved INTEGER)")
                s.execSQL("INSERT INTO syncable_settings VALUES ('defaultCurrencyCode', 'KZT', 0)")
                s.execSQL(
                    """
                    CREATE TABLE account (
                        uid TEXT PRIMARY KEY, created TEXT, modified TEXT, title TEXT, icon TEXT,
                        color INTEGER, currencyCode TEXT, ignoreInBalance INTEGER, isActive INTEGER,
                        isRemoved INTEGER, position INTEGER, isArchived INTEGER DEFAULT 0
                    )
                    """.trimIndent(),
                )
                s.execSQL("INSERT INTO account VALUES ('old_acc', '2024-01-01T10:00:00Z', '2024-01-01T10:00:00Z', 'Old Card', 'bank', 4284985157, 'KZT', 0, 1, 0, 0, 0)")
                s.execSQL(
                    """
                    CREATE TABLE category (
                        uid TEXT PRIMARY KEY, created TEXT, modified TEXT, title TEXT, type TEXT,
                        icon TEXT, color INTEGER, isRemoved INTEGER, isArchived INTEGER DEFAULT 0, position INTEGER
                    )
                    """.trimIndent(),
                )
                s.execSQL("INSERT INTO category VALUES ('DefaultCafe', '2024-01-01T10:00:00Z', '2024-01-01T10:00:00Z', '', 'Expense', 'cafe', 4289169622, 0, 0, 1)")
                s.execSQL("CREATE TABLE rates (fromCurrencyCode TEXT, toCurrencyCode TEXT, modified TEXT, value NUMERIC)")
                s.execSQL(
                    """
                    CREATE TABLE `transaction` (
                        uid TEXT PRIMARY KEY, created TEXT, modified TEXT, type TEXT,
                        amountInDefaultCurrency INTEGER, amountInRealCurrency INTEGER, realCurrencyCode TEXT,
                        amountInAccountCurrency INTEGER, accountCurrencyCode TEXT,
                        date TEXT, comment TEXT, isRemoved INTEGER
                    )
                    """.trimIndent(),
                )
                s.execSQL("INSERT INTO `transaction` VALUES ('tx_2024_cafe', '2024-07-10T12:00:00Z', '2024-07-10T12:00:00Z', 'Expense', 1250000, 1250000, 'KZT', 1250000, 'KZT', '2024-07-10', 'Lunch 2024', 0)")
                s.execSQL(
                    """
                    CREATE TABLE `transfer` (
                        uid TEXT PRIMARY KEY, created TEXT, modified TEXT,
                        fromAmount INTEGER, fromCurrencyCode TEXT,
                        toAmount INTEGER, toCurrencyCode TEXT,
                        date TEXT, comment TEXT, isRemoved INTEGER
                    )
                    """.trimIndent(),
                )
                s.execSQL(
                    """
                    CREATE TABLE sync_link (
                        entityType TEXT, entityUid TEXT, otherType TEXT, otherUid TEXT,
                        modified TEXT, isRemoved INTEGER
                    )
                    """.trimIndent(),
                )
                s.execSQL("INSERT INTO sync_link VALUES ('Transaction', 'tx_2024_cafe', 'Account', 'old_acc', '2024-07-10T12:00:00Z', 0)")
                s.execSQL("INSERT INTO sync_link VALUES ('Transaction', 'tx_2024_cafe', 'Category', 'DefaultCafe', '2024-07-10T12:00:00Z', 0)")
            }
            val baos = ByteArrayOutputStream()
            baos.write(ByteArray(8) { 0x08 })
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("MyFinance.db"))
                zos.write(tempDb.readBytes())
                zos.closeEntry()
            }
            return baos.toByteArray()
        } finally {
            tempDb.delete()
        }
    }
}
