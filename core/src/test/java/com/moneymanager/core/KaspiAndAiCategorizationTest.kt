package com.moneymanager.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.moneymanager.core.ai.AiCategorizationGrouper
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.importexport.ImportExecutionService
import com.moneymanager.core.importexport.KaspiPdfParser
import com.moneymanager.core.importexport.UniversalCsvImporter
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.SeedData
import com.moneymanager.core.persistence.SystemCategoryIds
import com.moneymanager.core.persistence.TransactionEntity
import com.moneymanager.core.persistence.toDomain
import com.moneymanager.core.services.AccountService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KaspiAndAiCategorizationTest {

    private lateinit var context: Context
    private lateinit var db: MoneyManagerDatabase
    private lateinit var accountService: AccountService
    private lateinit var importService: ImportExecutionService

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        db = MoneyManagerDatabase.buildInMemory(context)
        SeedData.ensureSeeded(db)
        accountService = AccountService(db)
        importService = ImportExecutionService(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun kaspiPdfParserAccuratelyDistinguishesIncomingTransfersAndUnicodeFormatting() = runTest {
        val sampleStatement = """
            Выписка по Kaspi Gold *4821
            Дата Сумма Операция Детали
            12.05.26 – 4${'\u202F'}500,00 ₸ Покупка MAGNUM SUPER
            13.05.26 3 200,00 ₸ Покупка Yandex Go
            14.05.26 + 50${'\u202F'}000,00 ₸ Перевод Асан Б.
            15.05.26 25 000,00 ₸ Перевод Марат К.
            15.05.26 - 15 000,00 ₸ Перевод Айжан К.
            16.05.26 40 000,00 ₸ Перевод С Kaspi Депозита
            16.05.26 10 000,00 ₸ Перевод На Kaspi Депозит
            17.05.26 + 1 500,00 ₸ Разное Возврат оплаты MAGNUM SUPER
            18.05.26 850,00 ₸ Разное Кэшбэк Kaspi Бонус
            19.05.26 120 000,00 ₸ Пополнение Зарплата ТОО Альфа
        """.trimIndent()

        val result = KaspiPdfParser().parseText(sampleStatement)
        assertEquals(10, result.transactions.size)

        // 0: Purchase with en-dash & narrow no-break space -> EXPENSE
        assertEquals(TransactionType.EXPENSE, result.transactions[0].type)
        assertEquals(4500_00L, result.transactions[0].amountMinor)

        // 1: Unsigned Purchase -> EXPENSE
        assertEquals(TransactionType.EXPENSE, result.transactions[1].type)

        // 2: Incoming transfer with explicit + and narrow no-break space -> INCOME
        assertEquals(TransactionType.INCOME, result.transactions[2].type)
        assertEquals(50000_00L, result.transactions[2].amountMinor)

        // 3: Unsigned incoming transfer in statement where expenses have `-` -> INCOME
        assertEquals(TransactionType.INCOME, result.transactions[3].type)
        assertEquals(25000_00L, result.transactions[3].amountMinor)

        // 4: Outgoing transfer with `-` -> EXPENSE
        assertEquals(TransactionType.EXPENSE, result.transactions[4].type)
        assertEquals(15000_00L, result.transactions[4].amountMinor)

        // 5: Transfer from Kaspi Deposit -> INCOME
        assertEquals(TransactionType.INCOME, result.transactions[5].type)

        // 6: Transfer to Kaspi Deposit -> EXPENSE
        assertEquals(TransactionType.EXPENSE, result.transactions[6].type)

        // 7: Refund from Magnum -> INCOME, must NOT get EXPENSE category (cat_groceries)
        assertEquals(TransactionType.INCOME, result.transactions[7].type)
        assertNotEquals(SystemCategoryIds.GROCERIES, result.transactions[7].suggestedCategoryId)

        // 8: Cashback bonus -> INCOME + cat_cashback
        assertEquals(TransactionType.INCOME, result.transactions[8].type)
        assertEquals(SystemCategoryIds.CASHBACK, result.transactions[8].suggestedCategoryId)

        // 9: Salary replenishment -> INCOME + cat_salary
        assertEquals(TransactionType.INCOME, result.transactions[9].type)
        assertEquals(SystemCategoryIds.SALARY, result.transactions[9].suggestedCategoryId)
    }

    @Test
    fun universalCsvImporterTreatsUnsignedPositiveRowsAsIncomeWhenExpensesAreNegative() = runTest {
        val csv = """
            Дата;Сумма;Операция;Детали
            2025-02-01;-4 500,00;Покупка;Magnum Cash & Carry
            2025-02-02;85 000,00;Перевод;Асан Б.
            2025-02-03;-12 000,00;Перевод;Айжан К.
            2025-02-04;250 000,00;Пополнение;ТОО Бета
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val importer = UniversalCsvImporter()
        val preview = importer.inspect(csv, CurrencyCode.KZT)
        val parsed = importer.parse(csv, preview.suggestedMapping)

        assertEquals(4, parsed.transactions.size)
        assertEquals(TransactionType.EXPENSE, parsed.transactions[0].type)
        assertEquals(TransactionType.INCOME, parsed.transactions[1].type)
        assertEquals(TransactionType.EXPENSE, parsed.transactions[2].type)
        assertEquals(TransactionType.INCOME, parsed.transactions[3].type)
    }

    @Test
    fun aiCategorizationGrouperDeduplicatesAndStrictlyValidatesCategoryKinds() = runTest {
        val categories = db.categoryDao().getAll().map { it.toDomain() }
        val now = DateFormatting.nowUtcIso()

        val entities = buildList {
            repeat(50) { i ->
                add(
                    TransactionEntity(
                        id = "exp_coffee_$i",
                        accountId = "acc_1",
                        type = TransactionType.EXPENSE.dbValue,
                        status = "posted",
                        amountMinor = 1500_00L,
                        currencyCode = CurrencyCode.KZT,
                        baseCurrencyCode = CurrencyCode.KZT,
                        baseAmountMinor = 1500_00L,
                        fxRateMicros = 1_000_000L,
                        categoryId = null,
                        merchant = if (i % 2 == 0) "Coffee Boom" else "  coffee   boom! ",
                        rawMerchant = "COFFEE BOOM",
                        note = "Покупка",
                        occurredAt = now,
                        source = ImportSource.KASPI_PDF.dbValue,
                        importBatchId = "batch_1",
                        importHash = "h_exp_$i",
                        isReconciled = 1,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            }
            repeat(10) { i ->
                add(
                    TransactionEntity(
                        id = "inc_transfer_$i",
                        accountId = "acc_1",
                        type = TransactionType.INCOME.dbValue,
                        status = "posted",
                        amountMinor = 50_000_00L,
                        currencyCode = CurrencyCode.KZT,
                        baseCurrencyCode = CurrencyCode.KZT,
                        baseAmountMinor = 50_000_00L,
                        fxRateMicros = 1_000_000L,
                        categoryId = null,
                        merchant = "Асан Б.",
                        rawMerchant = "Асан Б.",
                        note = "Перевод",
                        occurredAt = now,
                        source = ImportSource.KASPI_PDF.dbValue,
                        importBatchId = "batch_1",
                        importHash = "h_inc_$i",
                        isReconciled = 1,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            }
        }

        val groups = AiCategorizationGrouper.groupTransactions(entities)
        assertEquals(2, groups.size)
        assertEquals(50, groups[0].transactionIds.size)
        assertEquals(10, groups[1].transactionIds.size)

        val groupsByKey = groups.associateBy { it.groupKey }
        val expenseGroupKey = groups.first { it.transactionType == TransactionType.EXPENSE }.groupKey
        val incomeGroupKey = groups.first { it.transactionType == TransactionType.INCOME }.groupKey

        // Mismatched kinds must be rejected; matching kinds accepted
        val validated = AiCategorizationGrouper.validateAssignments(
            rawAssignments = mapOf(
                expenseGroupKey to SystemCategoryIds.DINING,
                incomeGroupKey to SystemCategoryIds.GROCERIES, // WRONG KIND (expense category for income)
            ),
            groupsByKey = groupsByKey,
            categories = categories,
        )
        assertEquals(SystemCategoryIds.DINING, validated[expenseGroupKey])
        assertNull(validated[incomeGroupKey])
    }

    @Test
    fun bulkCategorizationAndImportRollbackWorkEndToEndInRoom() = runTest {
        val acc = accountService.createAccount(
            name = "Kaspi Gold",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.KASPI,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 100_000_00L,
        )
        val parsed = KaspiPdfParser().parseText(
            """
            14.05.26 - 2 500,00 ₸ Покупка Local Bakery KZ
            15.05.26 + 30 000,00 ₸ Перевод Асан Б.
            """.trimIndent(),
        )
        val importRes = importService.executeImport(
            targetAccountId = acc.id,
            source = ImportSource.KASPI_PDF,
            fileName = "kaspi_2025.pdf",
            parsedTransactions = parsed.transactions,
            preserveAccountBalance = true,
        )
        assertEquals(2, importRes.importedCount)

        val txDao = db.transactionDao()
        assertEquals(2, txDao.observeUncategorizedCount().first())
        val uncat = txDao.getUncategorized(importRes.batch.id)
        assertEquals(2, uncat.size)

        val expId = uncat.first { it.type == TransactionType.EXPENSE.dbValue }.id
        val incId = uncat.first { it.type == TransactionType.INCOME.dbValue }.id
        val now = DateFormatting.nowUtcIso()

        txDao.bulkAssignCategory(listOf(expId), SystemCategoryIds.DINING, now)
        txDao.bulkAssignCategory(listOf(incId), SystemCategoryIds.OTHER_INCOME, now)
        assertEquals(0, txDao.observeUncategorizedCount().first())

        // Rollback removes all imported rows & batch cleanly
        val deleted = importService.rollbackImportBatch(importRes.batch.id)
        assertEquals(2, deleted)
        assertTrue(db.importBatchDao().getAll().isEmpty())
    }
}
