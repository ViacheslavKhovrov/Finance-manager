package com.moneymanager.core

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.importexport.MmBackupImportMode
import com.moneymanager.core.importexport.MmBackupImporter
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.SeedData
import com.moneymanager.core.persistence.SystemCategoryIds
import com.moneymanager.core.services.AnalyticsService
import com.moneymanager.core.services.FxConverter
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MmBackupImporterTest {

    private lateinit var context: Context
    private lateinit var db: MoneyManagerDatabase
    private lateinit var importer: MmBackupImporter

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        db = MoneyManagerDatabase.buildInMemory(context)
        SeedData.ensureSeeded(db)
        importer = MmBackupImporter(db, context.cacheDir, FxConverter(db))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun syntheticMmBackupImportsAccountsCategoriesCryptoAndIsIdempotentOnMerge() = runTest {
        val bytes = buildSyntheticMmBackupBytes()

        assertTrue(importer.isMmBackup(bytes))
        assertFalse(importer.isMmBackup("{\"hello\":\"world\"}".toByteArray()))

        val preview = importer.inspect(bytes, "sample.mmbackup")
        assertEquals(CurrencyCode.KZT, preview.defaultCurrency)
        assertEquals(3, preview.accountCount)
        assertEquals(1, preview.archivedAccountCount)
        assertEquals(1, preview.customCategoryCount)
        assertEquals(2, preview.expenseCount)
        assertEquals(1, preview.incomeCount)
        assertEquals(1, preview.adjustmentCount)
        assertEquals(1, preview.transferCount)

        // 1. Replace import
        val res = importer.importBytes(bytes, "sample.mmbackup", MmBackupImportMode.REPLACE)
        assertEquals(4, res.accountsImported)
        assertEquals(1, res.categoriesImported)
        assertEquals(4, res.transactionsImported)
        assertEquals(1, res.transfersImported)
        assertEquals(0, res.skippedDuplicates)

        // Verify exact balances across KZT, USD, BTC (exp=8), JPY (exp=0)
        val balances = db.accountDao().getAllBalances().associate { it.accountId to it.currentBalanceMinor }
        assertEquals(85_000_00L, balances["mm_acc_main"]) // +100,000 opening adj - 15,000 cafe
        assertEquals(70_00L, balances["mm_acc_usd"])      // +100 USD - 30 USD transfer to BTC
        assertEquals(33_258L, balances["mm_acc_btc"])     // 0.00033258 BTC (satoshis)
        assertEquals(-1_000L, balances["mm_acc_jpy"])     // -1000 JPY (exp=0)

        // Verify bank & type inference
        val accountsById = db.accountDao().getAll().associateBy { it.id }
        assertEquals(BankProvider.FREEDOM.dbValue, accountsById["mm_acc_main"]!!.bankProvider)
        assertEquals(AccountType.INVESTMENT.dbValue, accountsById["mm_acc_btc"]!!.type)
        assertEquals(1, accountsById["mm_acc_jpy"]!!.isArchived)

        // Verify uncategorized opening balance became ADJUSTMENT_IN (excluded from income analytics!)
        val adjTx = db.transactionDao().getById("mm_tx_tx_adj")!!
        assertEquals(TransactionType.ADJUSTMENT_IN.dbValue, adjTx.type)

        // Verify DefaultCafe mapped to SystemCategoryIds.DINING and foreign currency saved to note
        val cafeTx = db.transactionDao().getById("mm_tx_tx_cafe")!!
        assertEquals(SystemCategoryIds.DINING, cafeTx.categoryId)
        assertEquals("Original: $30", cafeTx.note)

        // Verify crypto formatting & inverted BTC->KZT rate work cleanly
        assertEquals("0.00033258 ₿", MoneyFormatting.format(33_258L, CurrencyCode.BTC, stripZeroDecimals = true))
        assertEquals("1 000 ¥", MoneyFormatting.format(1_000L, CurrencyCode.JPY, stripZeroDecimals = true))

        val snap = AnalyticsService(db).buildFullSnapshot()
        assertTrue(snap.netWorthMinor > 0L)

        // 2. Merge re-import is 100% idempotent (all 5 records skipped, balances unchanged)
        val mergeRes = importer.importBytes(bytes, "sample.mmbackup", MmBackupImportMode.MERGE)
        assertEquals(0, mergeRes.transactionsImported)
        assertEquals(0, mergeRes.transfersImported)
        assertEquals(5, mergeRes.skippedDuplicates)
        val balancesAfterMerge = db.accountDao().getAllBalances().associate { it.accountId to it.currentBalanceMinor }
        assertEquals(balances, balancesAfterMerge)
    }

    private fun buildSyntheticMmBackupBytes(): ByteArray {
        val tempDb = File.createTempFile("synth_myfinance_", ".db", context.cacheDir)
        try {
            val sqlite = SQLiteDatabase.openOrCreateDatabase(tempDb, null)
            sqlite.use { s ->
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
                s.execSQL("INSERT INTO account VALUES ('main', '2026-01-01T10:00:00Z', '2026-01-01T10:00:00Z', 'Freedom Tenge', 'bank', 4284985157, 'KZT', 0, 1, 0, 0, 0)")
                s.execSQL("INSERT INTO account VALUES ('usd', '2026-01-01T10:00:00Z', '2026-01-01T10:00:00Z', 'Binance', 'binance_coin', 4294095112, 'USD', 0, 1, 0, 1, 0)")
                s.execSQL("INSERT INTO account VALUES ('btc', '2026-01-01T10:00:00Z', '2026-01-01T10:00:00Z', 'Bitcoin', 'bitcoin', 4294678789, 'ct:BTC', 0, 1, 0, 2, 0)")
                s.execSQL("INSERT INTO account VALUES ('jpy', '2026-01-01T10:00:00Z', '2026-01-01T10:00:00Z', 'Cash Yen', 'cash', 4294325557, 'JPY', 0, 0, 0, 3, 0)")

                s.execSQL(
                    """
                    CREATE TABLE category (
                        uid TEXT PRIMARY KEY, created TEXT, modified TEXT, title TEXT, type TEXT,
                        icon TEXT, color INTEGER, isRemoved INTEGER, isArchived INTEGER DEFAULT 0, position INTEGER
                    )
                    """.trimIndent(),
                )
                s.execSQL("INSERT INTO category VALUES ('DefaultCafe', '2026-01-01T10:00:00Z', '2026-01-01T10:00:00Z', '', 'Expense', 'cafe', 4289169622, 0, 0, 1)")
                s.execSQL("INSERT INTO category VALUES ('cat_custom', '2026-01-01T10:00:00Z', '2026-01-01T10:00:00Z', 'Ramen', 'Expense', 'cafe', 4294325557, 0, 0, 2)")

                s.execSQL("CREATE TABLE rates (fromCurrencyCode TEXT, toCurrencyCode TEXT, modified TEXT, value NUMERIC)")
                s.execSQL("INSERT INTO rates VALUES ('KZT', 'USD', '2026-12-12T10:00:00Z', 0.002)")
                s.execSQL("INSERT INTO rates VALUES ('KZT', 'ct:BTC', '2026-12-12T10:00:00Z', 0.00000004)")
                s.execSQL("INSERT INTO rates VALUES ('KZT', 'JPY', '2026-12-12T10:00:00Z', 0.333333)")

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
                // Opening balance adjustment (no category, empty comment)
                s.execSQL("INSERT INTO `transaction` VALUES ('tx_adj', '2026-01-01T10:00:00Z', '2026-01-01T10:00:00Z', 'Income', 10000000, NULL, NULL, 10000000, 'KZT', '2026-01-01', '', 0)")
                // Foreign-currency expense on KZT account
                s.execSQL("INSERT INTO `transaction` VALUES ('tx_cafe', '2026-01-02T12:30:00Z', '2026-01-02T12:30:00Z', 'Expense', 1500000, 3000, 'USD', 1500000, 'KZT', '2026-01-02', 'Coffee', 0)")
                // Non-KZT account where amountInAccountCurrency IS NULL and realCurrencyCode == account.currencyCode
                s.execSQL("INSERT INTO `transaction` VALUES ('tx_jpy', '2026-01-03T15:00:00Z', '2026-01-03T15:00:00Z', 'Expense', 300000, 1000, 'JPY', NULL, NULL, '2026-01-03', 'Ichiran', 0)")
                // USD opening balance on Binance (100.00 USD) — use tx with realCurrencyCode
                s.execSQL("INSERT INTO `transaction` VALUES ('tx_usd_in', '2026-01-01T11:00:00Z', '2026-01-01T11:00:00Z', 'Income', 5000000, 10000, 'USD', NULL, NULL, '2026-01-01', 'Deposit', 0)")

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
                s.execSQL("INSERT INTO `transfer` VALUES ('tr_btc', '2026-01-04T02:40:22Z', '2026-01-04T02:40:22Z', 3000, 'USD', 33258, 'ct:BTC', '2026-01-04', '', 0)")

                s.execSQL(
                    """
                    CREATE TABLE sync_link (
                        entityType TEXT, entityUid TEXT, otherType TEXT, otherUid TEXT,
                        modified TEXT, isRemoved INTEGER
                    )
                    """.trimIndent(),
                )
                s.execSQL("INSERT INTO sync_link VALUES ('Transaction', 'tx_adj', 'Account', 'main', '2026-01-01T10:00:00Z', 0)")
                s.execSQL("INSERT INTO sync_link VALUES ('Transaction', 'tx_cafe', 'Account', 'main', '2026-01-02T12:30:00Z', 0)")
                s.execSQL("INSERT INTO sync_link VALUES ('Transaction', 'tx_cafe', 'Category', 'DefaultCafe', '2026-01-02T12:30:00Z', 0)")
                s.execSQL("INSERT INTO sync_link VALUES ('Transaction', 'tx_jpy', 'Account', 'jpy', '2026-01-03T15:00:00Z', 0)")
                s.execSQL("INSERT INTO sync_link VALUES ('Transaction', 'tx_jpy', 'Category', 'cat_custom', '2026-01-03T15:00:00Z', 0)")
                s.execSQL("INSERT INTO sync_link VALUES ('Transaction', 'tx_usd_in', 'Account', 'usd', '2026-01-01T11:00:00Z', 0)")
                s.execSQL("INSERT INTO sync_link VALUES ('Transfer', 'tr_btc', 'FromAccount', 'usd', '2026-01-04T02:40:22Z', 0)")
                s.execSQL("INSERT INTO sync_link VALUES ('Transfer', 'tr_btc', 'ToAccount', 'btc', '2026-01-04T02:40:22Z', 0)")
            }

            val out = ByteArrayOutputStream()
            // 8-byte 0x08 header matching Innim .mmbackup format
            repeat(8) { out.write(0x08) }
            ZipOutputStream(out).use { zos ->
                zos.putNextEntry(ZipEntry("MyFinance.db"))
                zos.write(tempDb.readBytes())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("backup_meta"))
                zos.write("""{"version":1,"hash":"test"}""".toByteArray())
                zos.closeEntry()
            }
            return out.toByteArray()
        } finally {
            tempDb.delete()
        }
    }
}
