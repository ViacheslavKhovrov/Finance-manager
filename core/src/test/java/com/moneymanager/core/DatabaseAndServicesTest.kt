package com.moneymanager.core

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.BudgetPeriodType
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.DebtDirection
import com.moneymanager.core.domain.DebtStatus
import com.moneymanager.core.domain.RecurringFrequency
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.persistence.DemoDataSeeder
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.SeedData
import com.moneymanager.core.persistence.SystemCategoryIds
import com.moneymanager.core.persistence.TransactionEntity
import com.moneymanager.core.services.AccountService
import com.moneymanager.core.services.AnalyticsService
import com.moneymanager.core.services.BudgetService
import com.moneymanager.core.services.CreateTransactionRequest
import com.moneymanager.core.services.DebtService
import com.moneymanager.core.services.FxRateSyncService
import com.moneymanager.core.services.InstallmentPlanner
import com.moneymanager.core.services.RecurringService
import com.moneymanager.core.services.SplitInput
import com.moneymanager.core.services.TransactionService
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseAndServicesTest {

    private lateinit var db: MoneyManagerDatabase
    private lateinit var accountService: AccountService
    private lateinit var txService: TransactionService
    private lateinit var analyticsService: AnalyticsService
    private lateinit var installmentPlanner: InstallmentPlanner
    private lateinit var debtService: DebtService
    private lateinit var recurringService: RecurringService
    private lateinit var budgetService: BudgetService

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = MoneyManagerDatabase.buildInMemory(context)
        SeedData.ensureSeeded(db)
        accountService = AccountService(db)
        txService = TransactionService(db)
        analyticsService = AnalyticsService(db)
        installmentPlanner = InstallmentPlanner(db)
        debtService = DebtService(db)
        recurringService = RecurringService(db)
        budgetService = BudgetService(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun seedDataPopulatesCurrenciesAnd17SystemCategories() = runTest {
        val currencies = db.currencyDao().getAll()
        assertEquals(CurrencyCode.defaultCurrencies.size + CurrencyCode.extraKnownCurrencies.size, currencies.size)
        val categories = db.categoryDao().getAll()
        assertEquals(17, categories.size)
        assertEquals(12, categories.count { it.kind == "expense" })
        assertEquals(5, categories.count { it.kind == "income" })
    }

    @Test(expected = SQLiteConstraintException::class)
    fun foreignKeyConstraintBlocksInvalidAccountInsert() = runTest {
        val now = DateFormatting.nowUtcIso()
        db.transactionDao().insert(
            TransactionEntity(
                id = "bad_tx",
                type = "expense",
                status = "posted",
                accountId = "non_existent_account",
                amountMinor = 1000L,
                currencyCode = CurrencyCode.KZT,
                baseCurrencyCode = CurrencyCode.KZT,
                baseAmountMinor = 1000L,
                occurredAt = now,
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    @Test
    fun accountBalanceViewIncludesPendingReviewAndExcludesScheduled() = runTest {
        val kaspi = accountService.createAccount("Kaspi Gold", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 100_000_00L)
        val cash = accountService.createAccount("Cash", AccountType.CASH, BankProvider.NONE, CurrencyCode.KZT, 20_000_00L)

        // Posted expense (-15,000)
        txService.createTransaction(CreateTransactionRequest(TransactionType.EXPENSE, kaspi.id, 15_000_00L, categoryId = SystemCategoryIds.GROCERIES, merchant = "Magnum"))
        // Pending review expense (-5,000) -> MUST immediately reduce balance
        txService.createTransaction(CreateTransactionRequest(TransactionType.EXPENSE, kaspi.id, 5_000_00L, status = TransactionStatus.PENDING_REVIEW, merchant = "Unknown Shop"))
        // Scheduled future expense (-30,000) -> MUST NOT reduce balance
        txService.createTransaction(CreateTransactionRequest(TransactionType.EXPENSE, kaspi.id, 30_000_00L, status = TransactionStatus.SCHEDULED, merchant = "Future Rent"))
        // Transfer from Kaspi to Cash (10,000 + 200 fee)
        txService.createTransaction(CreateTransactionRequest(TransactionType.TRANSFER, kaspi.id, 10_000_00L, counterAccountId = cash.id, feeMinor = 200_00L))

        val kaspiBal = accountService.getAccountWithBalance(kaspi.id)!!.currentBalanceMinor
        val cashBal = accountService.getAccountWithBalance(cash.id)!!.currentBalanceMinor

        assertEquals(69_800_00L, kaspiBal) // 100,000 - 15,000 - 5,000 - 10,000 - 200
        assertEquals(30_000_00L, cashBal)  // 20,000 + 10,000
    }

    @Test
    fun manualBalanceEditDefaultShiftsOpeningBalanceWithoutTransaction() = runTest {
        val acc = accountService.createAccount("Cash", AccountType.CASH, BankProvider.NONE, CurrencyCode.KZT, 10_000_00L)
        val delta = accountService.setManualBalance(acc.id, 14_500_00L, recordInHistory = false)
        assertEquals(4_500_00L, delta)
        assertEquals(14_500_00L, accountService.getAccountWithBalance(acc.id)!!.currentBalanceMinor)
        assertTrue(txService.getPage(limit = 10).isEmpty())
    }

    @Test
    fun manualBalanceEditWithHistoryCreatesAdjustmentExcludedFromCharts() = runTest {
        val acc = accountService.createAccount("Cash", AccountType.CASH, BankProvider.NONE, CurrencyCode.KZT, 10_000_00L)
        accountService.setManualBalance(acc.id, 13_000_00L, recordInHistory = true, note = "Found cash")
        assertEquals(13_000_00L, accountService.getAccountWithBalance(acc.id)!!.currentBalanceMinor)

        val txs = txService.getPage(limit = 10)
        assertEquals(1, txs.size)
        assertEquals(TransactionType.ADJUSTMENT_IN, txs.first().type)

        val summary = analyticsService.computePeriodSummary(DateFormatting.financialMonthRange(DateFormatting.todayUtc(), 1))
        assertEquals(0L, summary.incomeMinor)
        assertEquals(0L, summary.expenseMinor)
    }

    @Test
    fun ftsSearchFindsCyrillicAndLatinMerchantsAndNotes() = runTest {
        val acc = accountService.createAccount("Kaspi Gold", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 100_000_00L)
        txService.createTransaction(CreateTransactionRequest(TransactionType.EXPENSE, acc.id, 5_000_00L, merchant = "Магнум Супермаркет", note = "Продукты на неделю"))
        txService.createTransaction(CreateTransactionRequest(TransactionType.EXPENSE, acc.id, 2_500_00L, merchant = "Coffee Boom", note = "Morning latte"))

        val ruResults = txService.searchFts("Магнум")
        assertEquals(1, ruResults.size)
        assertEquals("Магнум Супермаркет", ruResults.first().merchant)

        val noteResults = txService.searchFts("latte")
        assertEquals(1, noteResults.size)
        assertEquals("Coffee Boom", noteResults.first().merchant)
    }

    @Test
    fun splitsEnforceSumInvariantAndAffectCategoryAnalytics() = runTest {
        val acc = accountService.createAccount("Kaspi Gold", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 100_000_00L)
        val tx = txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = acc.id,
                amountMinor = 10_000_00L,
                categoryId = SystemCategoryIds.GROCERIES,
                merchant = "Magnum",
            )
        )

        // Replace splits with valid sum == 10,000
        val saved = txService.replaceSplits(
            tx.id,
            listOf(
                SplitInput(SystemCategoryIds.GROCERIES, 7_000_00L, "Food"),
                SplitInput(SystemCategoryIds.PERSONAL_CARE, 3_000_00L, "Shampoo"),
            ),
        )
        assertEquals(2, saved.size)
        assertEquals(2, txService.fetchSplits(tx.id).size)

        val summary = analyticsService.computePeriodSummary(DateFormatting.financialMonthRange(DateFormatting.todayUtc(), 1))
        assertEquals(7_000_00L, summary.categoryBreakdown.first { it.categoryId == SystemCategoryIds.GROCERIES }.amountMinor)
        assertEquals(3_000_00L, summary.categoryBreakdown.first { it.categoryId == SystemCategoryIds.PERSONAL_CARE }.amountMinor)

        // Invalid sum must throw
        var threw = false
        try {
            txService.replaceSplits(
                tx.id,
                listOf(
                    SplitInput(SystemCategoryIds.GROCERIES, 5_000_00L),
                    SplitInput(SystemCategoryIds.PERSONAL_CARE, 4_000_00L),
                ),
            )
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun installmentPlanReducesNetWorthAndAutoSettlesOnFinalPayment() = runTest {
        val acc = accountService.createAccount("Kaspi Gold", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 200_000_00L)
        val plan = installmentPlanner.createInstallmentPlan(
            title = "Kaspi 0-0-3 AirPods",
            totalPrincipalMinor = 90_000_00L,
            installmentsCount = 3,
            paymentAccountId = acc.id,
            categoryId = SystemCategoryIds.SHOPPING,
            currencyCode = CurrencyCode.KZT,
            startDate = LocalDate.of(2026, 3, 1),
            firstPaymentDate = LocalDate.of(2026, 4, 1),
        )

        // Immediately reduces Net Worth: 200,000 - 90,000 = 110,000
        assertEquals(110_000_00L, analyticsService.computeNetWorth())

        // Payment 1, 2, 3
        installmentPlanner.recordInstallmentPayment(plan.debt.id, paymentDate = LocalDate.of(2026, 4, 1))
        assertEquals(60_000_00L, db.debtDao().getBalanceById(plan.debt.id)!!.remainingMinor)
        assertEquals(DebtStatus.ACTIVE.dbValue, db.debtDao().getById(plan.debt.id)!!.status)

        installmentPlanner.recordInstallmentPayment(plan.debt.id, paymentDate = LocalDate.of(2026, 5, 1))
        assertEquals(30_000_00L, db.debtDao().getBalanceById(plan.debt.id)!!.remainingMinor)

        installmentPlanner.recordInstallmentPayment(plan.debt.id, paymentDate = LocalDate.of(2026, 6, 1))
        assertEquals(0L, db.debtDao().getBalanceById(plan.debt.id)!!.remainingMinor)
        assertEquals(DebtStatus.SETTLED.dbValue, db.debtDao().getById(plan.debt.id)!!.status)
        assertEquals(0, db.recurringRuleDao().getByDebtId(plan.debt.id)!!.isActive)
    }

    @Test
    fun debtServiceHandlesPartialAndFullRepayment() = runTest {
        val acc = accountService.createAccount("Kaspi Gold", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 100_000_00L)
        val debt = debtService.createLoan("Alex", DebtDirection.OWED_TO_ME, 50_000_00L, CurrencyCode.KZT)

        debtService.recordRepayment(debt.id, acc.id, 20_000_00L)
        assertEquals(30_000_00L, db.debtDao().getBalanceById(debt.id)!!.remainingMinor)
        assertEquals(DebtStatus.ACTIVE.dbValue, db.debtDao().getById(debt.id)!!.status)

        debtService.recordRepayment(debt.id, acc.id, 30_000_00L)
        assertEquals(0L, db.debtDao().getBalanceById(debt.id)!!.remainingMinor)
        assertEquals(DebtStatus.SETTLED.dbValue, db.debtDao().getById(debt.id)!!.status)
        assertEquals(150_000_00L, accountService.getAccountWithBalance(acc.id)!!.currentBalanceMinor)
    }

    @Test
    fun recurringServiceLogsPaymentClampsDatesAndSummarizesMonthlyYearly() = runTest {
        val acc = accountService.createAccount("Freedom", AccountType.DEBIT_CARD, BankProvider.FREEDOM, CurrencyCode.KZT, 50_000_00L)
        val sub = recurringService.createRule(
            title = "iCloud+ 2TB",
            type = TransactionType.EXPENSE,
            accountId = acc.id,
            amountMinor = 5_000_00L,
            currencyCode = CurrencyCode.KZT,
            frequency = RecurringFrequency.MONTHLY,
            nextDueDate = LocalDate.of(2026, 1, 31),
            categoryId = SystemCategoryIds.SUBSCRIPTIONS,
            dayOfMonth = 31,
            isSubscription = true,
        )

        recurringService.logPayment(sub.id, paymentDate = LocalDate.of(2026, 1, 31))
        val updated = db.recurringRuleDao().getById(sub.id)!!
        assertEquals("2026-02-28", updated.nextDueDate)
        assertEquals(45_000_00L, accountService.getAccountWithBalance(acc.id)!!.currentBalanceMinor)

        val summary = recurringService.computeSubscriptionCostSummary()
        assertEquals(5_000_00L, summary.monthlyTotalBaseMinor)
        assertEquals(60_000_00L, summary.yearlyTotalBaseMinor)
    }

    @Test
    fun budgetRolloverAndPaceCalculation() = runTest {
        val acc = accountService.createAccount("Kaspi Gold", AccountType.DEBIT_CARD, BankProvider.KASPI, CurrencyCode.KZT, 300_000_00L)
        val refDate = LocalDate.of(2026, 5, 16)
        budgetService.createBudget(
            name = "Groceries",
            categoryId = SystemCategoryIds.GROCERIES,
            currencyCode = CurrencyCode.KZT,
            limitMinor = 100_000_00L,
            periodType = BudgetPeriodType.MONTHLY,
            startDate = LocalDate.of(2026, 4, 1),
            rolloverEnabled = true,
        )
        // Previous month spent 70,000 -> rollover = 30,000
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = acc.id,
                amountMinor = 70_000_00L,
                categoryId = SystemCategoryIds.GROCERIES,
                occurredAtIso = DateFormatting.middayUtcIso(LocalDate.of(2026, 4, 10)),
            )
        )
        // Current month spent 65,000 out of effective limit 130,000 -> 50%
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = acc.id,
                amountMinor = 65_000_00L,
                categoryId = SystemCategoryIds.GROCERIES,
                occurredAtIso = DateFormatting.middayUtcIso(LocalDate.of(2026, 5, 10)),
            )
        )

        val progress = analyticsService.computeBudgetsProgress(refDate).first()
        assertEquals(30_000_00L, progress.rolloverMinor)
        assertEquals(130_000_00L, progress.effectiveLimitMinor)
        assertEquals(50, progress.spentPct)
        assertTrue(progress.pacePct in 48..55)
    }

    @Test
    fun fxRateSyncServiceParsesNbkXmlAndFrankfurterJson() = runTest {
        val syncService = FxRateSyncService(db)
        val nbkXml = """
            <rates>
              <item><title>USD</title><description>502.40</description><quant>1</quant></item>
              <item><title>RUB</title><description>540.00</description><quant>100</quant></item>
            </rates>
        """.trimIndent()
        val nbkRates = syncService.parseNbkXml(nbkXml)
        assertEquals(2, nbkRates.size)
        assertEquals(502_400_000L, nbkRates.first { it.baseCurrency == CurrencyCode.USD }.rateMicros)
        assertEquals(5_400_000L, nbkRates.first { it.baseCurrency == CurrencyCode.RUB }.rateMicros)

        val frankfurterJson = """{"amount":1.0,"base":"USD","date":"2026-05-01","rates":{"EUR":0.9150,"TRY":34.20}}"""
        val ecbRates = syncService.parseFrankfurterJson(frankfurterJson)
        assertEquals(2, ecbRates.size)
        assertEquals(915_000L, ecbRates.first { it.quoteCurrency == CurrencyCode.EUR }.rateMicros)
        assertEquals(34_200_000L, ecbRates.first { it.quoteCurrency == CurrencyCode.TRY }.rateMicros)
    }

    @Test
    fun demoDataSeederPopulatesPortfolioAndDetectsDiningAnomaly() = runTest {
        val refDate = LocalDate.of(2026, 5, 15)
        DemoDataSeeder.seedDemoPortfolio(db, refDate)
        val snapshot = analyticsService.buildFullSnapshot(refDate)

        assertTrue(snapshot.netWorthMinor > 0L)
        assertEquals(2, snapshot.pendingInboxCount)
        assertTrue(snapshot.anomalies.any { it.categoryId == SystemCategoryIds.DINING && it.increasePct >= 30 })
        assertTrue(snapshot.upcomingBills14Days.isNotEmpty())
        assertEquals(6, snapshot.cashFlow6Months.size)

        val widgetSnap = analyticsService.buildWidgetSnapshot(refDate)
        assertEquals(snapshot.netWorthMinor, widgetSnap.netWorthMinor)
        assertNotNull(widgetSnap.topAccounts.firstOrNull())

        DemoDataSeeder.clearUserData(db)
        assertTrue(db.accountDao().getAll().isEmpty())
    }
}
