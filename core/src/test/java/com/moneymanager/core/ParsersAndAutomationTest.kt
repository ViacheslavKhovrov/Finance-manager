package com.moneymanager.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.moneymanager.core.automation.DeduplicationDecision
import com.moneymanager.core.automation.Deduplicator
import com.moneymanager.core.automation.RuleEngine
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.MatchType
import com.moneymanager.core.domain.MerchantRuleRecord
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.importexport.BackupService
import com.moneymanager.core.importexport.FreedomPdfParser
import com.moneymanager.core.importexport.HalykPdfParser
import com.moneymanager.core.importexport.ImportExecutionService
import com.moneymanager.core.importexport.KaspiPdfParser
import com.moneymanager.core.importexport.ReceiptTextParser
import com.moneymanager.core.importexport.UniversalCsvImporter
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.SeedData
import com.moneymanager.core.persistence.SharedImportInbox
import com.moneymanager.core.persistence.SystemCategoryIds
import com.moneymanager.core.persistence.WidgetAccountSummary
import com.moneymanager.core.persistence.WidgetSnapshot
import com.moneymanager.core.persistence.WidgetSnapshotStore
import com.moneymanager.core.services.AccountService
import com.moneymanager.core.services.CreateTransactionRequest
import com.moneymanager.core.services.TransactionService
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.charset.Charset
import java.time.LocalDate
import javax.crypto.AEADBadTagException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ParsersAndAutomationTest {

    private lateinit var context: Context
    private lateinit var db: MoneyManagerDatabase
    private lateinit var accountService: AccountService
    private lateinit var txService: TransactionService
    private lateinit var ruleEngine: RuleEngine
    private lateinit var deduplicator: Deduplicator

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        db = MoneyManagerDatabase.buildInMemory(context)
        SeedData.ensureSeeded(db)
        accountService = AccountService(db)
        txService = TransactionService(db)
        ruleEngine = RuleEngine(db)
        deduplicator = Deduplicator(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun ruleEngineHandlesNfcCyrillicPriorityAndRejectsGenericTokens() = runTest {
        val decomposed = "Магнум" // NFD/NFC normalized transparently
        val match = ruleEngine.classify(decomposed)
        assertEquals(SystemCategoryIds.GROCERIES, match.categoryId)
        assertEquals("Magnum", match.normalizedMerchant)

        // Unknown merchant stays null (never Groceries!)
        val unknown = ruleEngine.classify("TOO UNKNOWN CONSULTING KZ")
        assertNull(unknown.categoryId)
        assertFalse(unknown.isKnownMerchant)

        // Generic bank tokens rejected by learnRule
        assertNull(ruleEngine.learnRule("Покупка", SystemCategoryIds.SHOPPING))
        assertNull(ruleEngine.learnRule("Kaspi QR", SystemCategoryIds.SHOPPING))
        assertNull(ruleEngine.learnRule("Перевод", SystemCategoryIds.OTHER_EXPENSE))

        // Real merchant IS learned and matched with higher priority
        val learned = ruleEngine.learnRule("My Local Bakery", SystemCategoryIds.DINING, "Local Bakery")
        assertNotNull(learned)
        val afterLearn = ruleEngine.classify("MY LOCAL BAKERY ALMATY")
        assertEquals(SystemCategoryIds.DINING, afterLearn.categoryId)
        assertEquals("Local Bakery", afterLearn.normalizedMerchant)

        // Regex rule test
        val regexRule = MerchantRuleRecord(
            id = "r_regex",
            matchPattern = "^ip\\s+coffee.*$",
            matchType = MatchType.REGEX,
            normalizedMerchant = "IP Coffee",
            categoryId = SystemCategoryIds.DINING,
            priority = 10,
            createdAt = DateFormatting.nowUtcIso(),
        )
        val regexResult = ruleEngine.classify("IP Coffee House", userRulesOverride = listOf(regexRule))
        assertEquals(SystemCategoryIds.DINING, regexResult.categoryId)
    }

    @Test
    fun kaspiPdfParserHandlesMultilinePageBreaksUnsignedRowsAndKzBrands() = runTest {
        val sampleKaspi = """
            АО «Kaspi Bank»
            Выписка по Kaspi Gold *4821
            Дата Сумма Операция Детали
            12.05.26 - 14 500,00 ₸ Покупка Magnum Cash
            Страница 1 / 2
            Дата Сумма Операция Детали
            & Carry Almaty
            13.05.26 3 200,00 ₸ Покупка Yandex Go
            14.05.26 - 8 900,00 ₸ Покупка IP ZHANNA FLOWERS
            15.05.26 + 250 000,00 ₸ Пополнение Зарплата от ТОО Техно
        """.trimIndent()

        val result = KaspiPdfParser(ruleEngine).parseText(sampleKaspi)
        assertEquals("4821", result.detectedCardLastFour)
        assertEquals(4, result.transactions.size)

        // Multiline Magnum -> Groceries
        assertEquals(14_500_00L, result.transactions[0].amountMinor)
        assertEquals(SystemCategoryIds.GROCERIES, result.transactions[0].suggestedCategoryId)
        assertEquals(TransactionType.EXPENSE, result.transactions[0].type)

        // Unsigned Покупка Yandex Go -> Transport EXPENSE
        assertEquals(3_200_00L, result.transactions[1].amountMinor)
        assertEquals(SystemCategoryIds.TRANSPORT, result.transactions[1].suggestedCategoryId)
        assertEquals(TransactionType.EXPENSE, result.transactions[1].type)

        // Unknown merchant -> MUST remain null (Uncategorized / pending_review), NEVER Groceries!
        assertNull(result.transactions[2].suggestedCategoryId)

        // Income Пополнение
        assertEquals(TransactionType.INCOME, result.transactions[3].type)
        assertEquals(250_000_00L, result.transactions[3].amountMinor)
    }

    @Test
    fun freedomPdfParserHandlesMultiCurrencyFlexibleDatesAndCashback() = runTest {
        val sampleFreedom = """
            Freedom Bank Выписка по счету **** 7742
            10.05.2026 Wolt Almaty - 6 500,00 KZT
            2026-05-11 Apple.com/bill - 12.99 USD
            12/05/2026 Freedom Cashback + 1 450,00 KZT
        """.trimIndent()

        val result = FreedomPdfParser(ruleEngine).parseText(sampleFreedom)
        assertEquals("7742", result.detectedCardLastFour)
        assertEquals(3, result.transactions.size)

        assertEquals(CurrencyCode.KZT, result.transactions[0].currencyCode)
        assertEquals(SystemCategoryIds.DINING, result.transactions[0].suggestedCategoryId)

        assertEquals(CurrencyCode.USD, result.transactions[1].currencyCode)
        assertEquals(12_99L, result.transactions[1].amountMinor)
        assertEquals(SystemCategoryIds.SUBSCRIPTIONS, result.transactions[1].suggestedCategoryId)

        assertEquals(TransactionType.INCOME, result.transactions[2].type)
        assertEquals(SystemCategoryIds.CASHBACK, result.transactions[2].suggestedCategoryId)
    }

    @Test
    fun halykPdfParserPrefersOperationDateOverClearingDateAndExtractsLast4() = runTest {
        val sampleHalyk = """
            Halyk Bank Card 4405 **** 9104
            Дата операции Дата проведения Описание Сумма
            08.05.2026 11.05.2026 EUROPHARMA ALMATY - 9 400,00 KZT
            09.05.2026 12.05.2026 TECHNODOM KZ - 85 000,00 KZT
        """.trimIndent()

        val result = HalykPdfParser(ruleEngine).parseText(sampleHalyk)
        assertEquals("9104", result.detectedCardLastFour)
        assertEquals(2, result.transactions.size)
        assertEquals(LocalDate.of(2026, 5, 8), result.transactions[0].occurredDate)
        assertEquals(SystemCategoryIds.HEALTH, result.transactions[0].suggestedCategoryId)
        assertEquals(LocalDate.of(2026, 5, 9), result.transactions[1].occurredDate)
        assertEquals(SystemCategoryIds.SHOPPING, result.transactions[1].suggestedCategoryId)
    }

    @Test
    fun universalCsvImporterDecodesWindows1251AndUtf8Bom() = runTest {
        val csvText = "Дата;Сумма;Описание;Валюта\n15.05.2026;-4500,50;Магнум;KZT\n16.05.2026;+120000;Зарплата;KZT\n"
        val cp1251Bytes = csvText.toByteArray(Charset.forName("windows-1251"))

        val importer = UniversalCsvImporter(ruleEngine)
        val preview = importer.inspect(cp1251Bytes)
        assertEquals("windows-1251", preview.detectedCharset)
        assertEquals(';', preview.detectedDelimiter)

        val parsed = importer.parse(cp1251Bytes, preview.suggestedMapping)
        assertEquals(2, parsed.transactions.size)
        assertEquals(4_500_50L, parsed.transactions[0].amountMinor)
        assertEquals(SystemCategoryIds.GROCERIES, parsed.transactions[0].suggestedCategoryId)
        assertEquals(TransactionType.INCOME, parsed.transactions[1].type)
    }

    @Test
    fun deduplicatorExactHashAndFuzzy3DayReconcilePreservesUserEdits() = runTest {
        val acc = accountService.createAccount("Kaspi Gold", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 100_000_00L)

        // User captured via push notification and renamed/categorized it manually
        val manualTx = txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = acc.id,
                amountMinor = 12_300_00L,
                categoryId = SystemCategoryIds.ENTERTAINMENT,
                merchant = "Cinema with friends",
                note = "My custom note",
                occurredAtIso = DateFormatting.middayUtcIso(LocalDate.of(2026, 5, 10)),
                source = ImportSource.NOTIFICATION_CAPTURE,
            )
        )

        // Statement arrives cleared 2 days later (within ±3 days)
        val decision = deduplicator.evaluate(
            accountId = acc.id,
            occurredAtIso = DateFormatting.middayUtcIso(LocalDate.of(2026, 5, 12)),
            amountMinor = 12_300_00L,
            currencyCode = CurrencyCode.KZT,
            rawMerchant = "CHAPLIN CINEMA POS",
        )
        assertTrue(decision is DeduplicationDecision.FuzzyReconcile)
        val fuzzy = decision as DeduplicationDecision.FuzzyReconcile
        val reconciled = deduplicator.reconcilePreservingUserEdits(
            existing = fuzzy.existing,
            importHash = fuzzy.importHash,
            statementRawMerchant = "CHAPLIN CINEMA POS",
            importBatchId = null,
        )
        assertEquals(manualTx.id, reconciled.id)
        assertTrue(reconciled.isReconciled)
        assertEquals("Cinema with friends", reconciled.merchant)
        assertEquals(SystemCategoryIds.ENTERTAINMENT, reconciled.categoryId)
        assertEquals("My custom note", reconciled.note)

        // Re-evaluating the same statement row now yields ExactDuplicate!
        val secondPass = deduplicator.evaluate(
            accountId = acc.id,
            occurredAtIso = DateFormatting.middayUtcIso(LocalDate.of(2026, 5, 12)),
            amountMinor = 12_300_00L,
            currencyCode = CurrencyCode.KZT,
            rawMerchant = "CHAPLIN CINEMA POS",
        )
        assertTrue(secondPass is DeduplicationDecision.ExactDuplicate)
    }

    @Test
    fun importExecutionSupportsOneTapRollback() = runTest {
        val acc = accountService.createAccount("Kaspi Gold", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 100_000_00L)
        val parsed = KaspiPdfParser(ruleEngine).parseText(
            """
            12.05.26 - 5 000,00 ₸ Покупка Magnum
            13.05.26 - 7 000,00 ₸ Покупка Unknown Local Cafe
            """.trimIndent()
        )
        val exec = ImportExecutionService(db)
        val res = exec.executeImport(acc.id, ImportSource.KASPI_PDF, "kaspi.pdf", parsed.transactions)
        assertEquals(2, res.importedCount)
        assertEquals(88_000_00L, accountService.getAccountWithBalance(acc.id)!!.currentBalanceMinor)

        // Rollback removes both transactions and restores balance to 100,000
        val deleted = exec.rollbackImportBatch(res.batch.id)
        assertEquals(2, deleted)
        assertEquals(100_000_00L, accountService.getAccountWithBalance(acc.id)!!.currentBalanceMinor)
    }

    @Test
    fun receiptTextParserExtractsKzFiscalReceiptAndFlagsCurrencyMismatch() = runTest {
        val kzReceipt = """
            ТОО "MAGNUM CASH & CARRY"
            БИН 070940004312
            ФИСКАЛЬНЫЙ ЧЕК №4821
            Хлеб Бородинский 450.00
            Молоко 680.00
            ИТОГО К ОПЛАТЕ: 12 450,00 ₸
            Дата: 14.05.2026
        """.trimIndent()

        val parser = ReceiptTextParser(ruleEngine)
        val kztResult = parser.parse(kzReceipt, targetAccountCurrency = CurrencyCode.KZT)
        assertEquals("Magnum", kztResult.merchant)
        assertEquals(12_450_00L, kztResult.totalAmountMinor)
        assertEquals(CurrencyCode.KZT, kztResult.detectedCurrency)
        assertEquals(SystemCategoryIds.GROCERIES, kztResult.suggestedCategoryId)
        assertEquals(LocalDate.of(2026, 5, 14), kztResult.receiptDate)
        assertFalse(kztResult.currencyMismatchWithAccount)

        val usdMismatch = parser.parse(kzReceipt, targetAccountCurrency = CurrencyCode.USD)
        assertTrue(usdMismatch.currencyMismatchWithAccount)
    }

    @Test
    fun backupServiceJsonAesGcmCsvBomAndSqliteVacuumInto() = runTest {
        val acc = accountService.createAccount("Kaspi Gold", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 100_000_00L)
        txService.createTransaction(CreateTransactionRequest(TransactionType.EXPENSE, acc.id, 4_500_00L, categoryId = SystemCategoryIds.GROCERIES, merchant = "=CMD|Magnum"))

        val backupService = BackupService(db)

        // 1. Encrypted JSON backup & restore
        val encBytes = backupService.exportJsonBytes(password = "SuperSecret#2026")
        assertTrue(backupService.isEncryptedBackup(encBytes))

        // Wrong password fails AES-GCM authentication tag
        var authFailed = false
        try {
            backupService.restoreJsonBytes(encBytes, password = "WrongPassword")
        } catch (_: AEADBadTagException) {
            authFailed = true
        }
        assertTrue(authFailed)

        // Clear and restore with correct password
        db.transactionDao().deleteAll()
        assertEquals(0, txService.getPage(limit = 10).size)
        val restoredCount = backupService.restoreJsonBytes(encBytes, password = "SuperSecret#2026")
        assertEquals(1, restoredCount)
        assertEquals(1, txService.getPage(limit = 10).size)

        // 2. CSV with UTF-8 BOM + formula injection neutralization
        val csvBytes = backupService.exportCsvWithBom()
        assertEquals(0xEF.toByte(), csvBytes[0])
        assertEquals(0xBB.toByte(), csvBytes[1])
        assertEquals(0xBF.toByte(), csvBytes[2])
        val csvText = csvBytes.toString(Charsets.UTF_8)
        assertTrue(csvText.contains("'=CMD|Magnum"))

        // 3. SQLite VACUUM INTO
        val snapshotFile = File(context.cacheDir, "test_backup.sqlite")
        backupService.exportSqliteSnapshot(snapshotFile)
        assertTrue(snapshotFile.exists() && snapshotFile.length() > 0L)
        snapshotFile.delete()
    }

    @Test
    fun widgetSnapshotStoreAndSharedImportInboxWorkAtomicallyAndSafely() {
        val tempDir = File(context.cacheDir, "mm_test_${System.nanoTime()}").apply { mkdirs() }
        val store = WidgetSnapshotStore(tempDir)
        val snap = WidgetSnapshot(
            netWorthMinor = 1_500_000_00L,
            baseCurrencyCode = CurrencyCode.KZT,
            monthIncomeMinor = 850_000_00L,
            monthExpenseMinor = 320_000_00L,
            pendingInboxCount = 2,
            topAccounts = listOf(WidgetAccountSummary("1", "Kaspi Gold", "kaspi", 500_000_00L, CurrencyCode.KZT)),
            updatedAtIso = DateFormatting.nowUtcIso(),
        )
        store.write(snap)
        val loaded = store.read()
        assertEquals(snap, loaded)

        val inbox = SharedImportInbox(tempDir)
        val staged = inbox.stageFile("../../evil/kaspi.pdf", "PDFDATA".toByteArray())
        assertTrue(staged.file.exists())
        assertEquals(1, inbox.listPending().size)
        assertTrue(inbox.consume(staged.file))
        assertTrue(inbox.listPending().isEmpty())

        tempDir.deleteRecursively()
    }
}
