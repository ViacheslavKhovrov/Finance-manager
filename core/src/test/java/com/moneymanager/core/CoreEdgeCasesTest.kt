package com.moneymanager.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.moneymanager.core.ai.AiLanguage
import com.moneymanager.core.ai.DeterministicFinanceAiProvider
import com.moneymanager.core.ai.PrivacyScrubber
import com.moneymanager.core.automation.RuleEngine
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.DebtDirection
import com.moneymanager.core.domain.DebtStatus
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.RecurringFrequency
import com.moneymanager.core.domain.SpendingPeriodMode
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.importexport.FreedomPdfParser
import com.moneymanager.core.importexport.HalykPdfParser
import com.moneymanager.core.importexport.KaspiPdfParser
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.SeedData
import com.moneymanager.core.persistence.SystemCategoryIds
import com.moneymanager.core.services.AccountService
import com.moneymanager.core.services.AnalyticsService
import com.moneymanager.core.services.CreateTransactionRequest
import com.moneymanager.core.services.DebtService
import com.moneymanager.core.services.RecurringService
import com.moneymanager.core.services.SplitInput
import com.moneymanager.core.services.TransactionService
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
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoreEdgeCasesTest {

    private lateinit var db: MoneyManagerDatabase
    private lateinit var accountService: AccountService
    private lateinit var txService: TransactionService
    private lateinit var analyticsService: AnalyticsService
    private lateinit var debtService: DebtService
    private lateinit var recurringService: RecurringService

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = MoneyManagerDatabase.buildInMemory(context)
        SeedData.ensureSeeded(db)
        accountService = AccountService(db)
        txService = TransactionService(db)
        analyticsService = AnalyticsService(db)
        debtService = DebtService(db)
        recurringService = RecurringService(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroAmountTransactionIsRejected() = runTest {
        val acc = accountService.createAccount("Cash", AccountType.CASH, BankProvider.NONE, CurrencyCode.KZT, 10_000_00L)
        txService.createTransaction(CreateTransactionRequest(TransactionType.EXPENSE, acc.id, 0L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun sameAccountTransferIsRejected() = runTest {
        val acc = accountService.createAccount("Kaspi", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 10_000_00L)
        txService.createTransaction(CreateTransactionRequest(TransactionType.TRANSFER, acc.id, 1_000_00L, counterAccountId = acc.id))
    }

    @Test
    fun multiCurrencyTransferAutoConvertsAndSupportsManualOverride() = runTest {
        val kztAcc = accountService.createAccount("Kaspi KZT", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 500_000_00L)
        val usdAcc = accountService.createAccount("Freedom USD", AccountType.SAVINGS, BankProvider.FREEDOM, CurrencyCode.USD, 0L)

        // Auto convert 50,000 KZT at 500 KZT/USD -> 100 USD
        val autoTx = txService.createTransaction(
            CreateTransactionRequest(TransactionType.TRANSFER, kztAcc.id, 50_000_00L, counterAccountId = usdAcc.id)
        )
        assertEquals(100_00L, autoTx.counterAmountMinor)
        assertEquals(CurrencyCode.USD, autoTx.counterCurrencyCode)

        // Manual override: 50,000 KZT -> 98.50 USD (bank spread)
        val manualTx = txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.TRANSFER,
                accountId = kztAcc.id,
                amountMinor = 50_000_00L,
                counterAccountId = usdAcc.id,
                counterAmountMinor = 98_50L,
                counterCurrencyCode = CurrencyCode.USD,
            )
        )
        assertEquals(98_50L, manualTx.counterAmountMinor)
        assertEquals(198_50L, accountService.getAccountWithBalance(usdAcc.id)!!.currentBalanceMinor)
    }

    @Test
    fun splitsRejectSingleItemAndAllowClearing() = runTest {
        val acc = accountService.createAccount("Kaspi", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 50_000_00L)
        val tx = txService.createTransaction(CreateTransactionRequest(TransactionType.EXPENSE, acc.id, 10_000_00L, categoryId = SystemCategoryIds.GROCERIES))

        var failed = false
        try {
            txService.replaceSplits(tx.id, listOf(SplitInput(SystemCategoryIds.GROCERIES, 10_000_00L)))
        } catch (_: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed)

        txService.replaceSplits(
            tx.id,
            listOf(
                SplitInput(SystemCategoryIds.GROCERIES, 6_000_00L),
                SplitInput(SystemCategoryIds.DINING, 4_000_00L),
            ),
        )
        assertEquals(2, txService.fetchSplits(tx.id).size)

        txService.replaceSplits(tx.id, emptyList())
        assertTrue(txService.fetchSplits(tx.id).isEmpty())
    }

    @Test
    fun kaspiParserDistinguishesIncomingAndOutgoingP2pTransfers() = runTest {
        val text = """
            10.05.26 25 000,00 ₸ Перевод от Алия К.
            11.05.26 15 000,00 ₸ Перевод Тимуру С.
        """.trimIndent()
        val parsed = KaspiPdfParser(RuleEngine(db)).parseText(text)
        assertEquals(2, parsed.transactions.size)
        assertEquals(TransactionType.INCOME, parsed.transactions[0].type)
        assertEquals(TransactionType.EXPENSE, parsed.transactions[1].type)
    }

    @Test
    fun freedomParserSupportsAllSevenCurrencies() = runTest {
        val text = """
            10.05.2026 Shop Istanbul - 500,00 TRY
            11.05.2026 Dubai Mall - 200.00 AED
            12.05.2026 Taobao - 300.00 CNY
            13.05.2026 Paris Cafe - 45.50 EUR
        """.trimIndent()
        val parsed = FreedomPdfParser(RuleEngine(db)).parseText(text)
        assertEquals(4, parsed.transactions.size)
        assertEquals(CurrencyCode.TRY, parsed.transactions[0].currencyCode)
        assertEquals(CurrencyCode.AED, parsed.transactions[1].currencyCode)
        assertEquals(CurrencyCode.CNY, parsed.transactions[2].currencyCode)
        assertEquals(CurrencyCode.EUR, parsed.transactions[3].currencyCode)
    }

    @Test
    fun halykParserHandlesSingleDateFallback() = runTest {
        val text = "12.05.2026 SULPAK ALMATY - 45 000,00 KZT"
        val parsed = HalykPdfParser(RuleEngine(db)).parseText(text)
        assertEquals(1, parsed.transactions.size)
        assertEquals(LocalDate.of(2026, 5, 12), parsed.transactions[0].occurredDate)
        assertEquals(SystemCategoryIds.SHOPPING, parsed.transactions[0].suggestedCategoryId)
    }

    @Test
    fun debtForgiveUpdatesStatusAndExcludesFromNetWorth() = runTest {
        val acc = accountService.createAccount("Cash", AccountType.CASH, BankProvider.NONE, CurrencyCode.KZT, 100_000_00L)
        val debt = debtService.createLoan("Friend", DebtDirection.OWED_TO_ME, 40_000_00L, CurrencyCode.KZT)
        assertEquals(140_000_00L, analyticsService.computeNetWorth())

        debtService.forgiveDebt(debt.id)
        assertEquals(DebtStatus.FORGIVEN.dbValue, db.debtDao().getById(debt.id)!!.status)
        assertEquals(100_000_00L, analyticsService.computeNetWorth())
        assertEquals(100_000_00L, accountService.getAccountWithBalance(acc.id)!!.currentBalanceMinor)
    }

    @Test
    fun recurringYearlySubscriptionNormalizesToMonthlyEquivalent() = runTest {
        val acc = accountService.createAccount("Kaspi", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 100_000_00L)
        recurringService.createRule(
            title = "Annual Cloud",
            type = TransactionType.EXPENSE,
            accountId = acc.id,
            amountMinor = 24_000_00L,
            currencyCode = CurrencyCode.KZT,
            frequency = RecurringFrequency.YEARLY,
            isSubscription = true,
        )
        val summary = recurringService.computeSubscriptionCostSummary()
        assertEquals(2_000_00L, summary.monthlyTotalBaseMinor)
        assertEquals(24_000_00L, summary.yearlyTotalBaseMinor)
    }

    @Test
    fun privacyScrubberAggregateContextNeverLeaksPersonalNotes() = runTest {
        val acc = accountService.createAccount("Kaspi", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 100_000_00L)
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = acc.id,
                amountMinor = 15_000_00L,
                categoryId = SystemCategoryIds.GROCERIES,
                merchant = "Magnum",
                note = "SECRET_PRIVATE_NOTE_IIN_950412301234",
            )
        )
        val snap = analyticsService.buildFullSnapshot()
        val cloudContext = PrivacyScrubber.buildAggregateContext(snap)
        assertFalse(cloudContext.contains("SECRET_PRIVATE_NOTE"))
        assertFalse(cloudContext.contains("950412301234"))
        assertTrue(cloudContext.contains("Groceries"))
    }

    @Test
    fun deterministicAiAnswersNetWorthInRuAndEn() = runTest {
        val acc = accountService.createAccount("Kaspi", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 250_000_00L)
        assertEquals(250_000_00L, accountService.getAccountWithBalance(acc.id)!!.currentBalanceMinor)
        val snap = analyticsService.buildFullSnapshot()
        val ai = DeterministicFinanceAiProvider()

        val ru = ai.answer("Какой у меня чистый капитал?", AiLanguage.RU, snap)
        assertTrue(ru.text.contains("250 000 ₸"))

        val en = ai.answer("What is my net worth?", AiLanguage.EN, snap)
        assertTrue(en.text.contains("250 000 ₸"))
    }

    @Test
    fun compactMoneyFormattingUsesBigDecimalOnly() {
        assertEquals("1.5M ₸", MoneyFormatting.formatCompact(1_500_000_00L, CurrencyCode.KZT))
        assertEquals("$250K", MoneyFormatting.formatCompact(250_000_00L, CurrencyCode.USD))
    }

    @Test
    fun spendingSummaryFiltersByDayWeekMonthYearAndAllTime() = runTest {
        val acc = accountService.createAccount("Kaspi", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 500_000_00L)

        // Same day: Wed 2026-06-10
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = acc.id,
                amountMinor = 1_000_00L,
                currencyCode = CurrencyCode.KZT,
                categoryId = SystemCategoryIds.GROCERIES,
                occurredAtIso = "2026-06-10T10:00:00Z",
            )
        )
        // Same week (Mon 2026-06-08)
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = acc.id,
                amountMinor = 2_000_00L,
                currencyCode = CurrencyCode.KZT,
                categoryId = SystemCategoryIds.DINING,
                occurredAtIso = "2026-06-08T12:00:00Z",
            )
        )
        // Same month (2026-06-25)
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = acc.id,
                amountMinor = 4_000_00L,
                currencyCode = CurrencyCode.KZT,
                categoryId = SystemCategoryIds.TRANSPORT,
                occurredAtIso = "2026-06-25T15:00:00Z",
            )
        )
        // Same year (2026-02-14)
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = acc.id,
                amountMinor = 8_000_00L,
                currencyCode = CurrencyCode.KZT,
                categoryId = SystemCategoryIds.SHOPPING,
                occurredAtIso = "2026-02-14T18:00:00Z",
            )
        )
        // Previous year (2025-11-20)
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = acc.id,
                amountMinor = 16_000_00L,
                currencyCode = CurrencyCode.KZT,
                categoryId = SystemCategoryIds.GROCERIES,
                occurredAtIso = "2025-11-20T09:00:00Z",
            )
        )

        val anchor = LocalDate.of(2026, 6, 10)
        assertEquals(1_000_00L, analyticsService.computeSpendingSummary(SpendingPeriodMode.DAY, anchor).expenseMinor)
        assertEquals(3_000_00L, analyticsService.computeSpendingSummary(SpendingPeriodMode.WEEK, anchor).expenseMinor)
        assertEquals(7_000_00L, analyticsService.computeSpendingSummary(SpendingPeriodMode.MONTH, anchor).expenseMinor)
        assertEquals(15_000_00L, analyticsService.computeSpendingSummary(SpendingPeriodMode.YEAR, anchor).expenseMinor)
        assertEquals(31_000_00L, analyticsService.computeSpendingSummary(SpendingPeriodMode.ALL_TIME, anchor).expenseMinor)

        // Verify shifting periods moves cleanly to previous year / month
        val prevYearAnchor = DateFormatting.shiftAnchorDate(anchor, SpendingPeriodMode.YEAR, -1)
        assertEquals(16_000_00L, analyticsService.computeSpendingSummary(SpendingPeriodMode.YEAR, prevYearAnchor).expenseMinor)
    }
}
