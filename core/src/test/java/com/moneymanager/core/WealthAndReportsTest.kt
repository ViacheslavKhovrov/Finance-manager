package com.moneymanager.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.moneymanager.core.domain.AccountAssetMetadata
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.ChartGranularity
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateRange
import com.moneymanager.core.domain.ReportTimeRange
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.persistence.ExchangeRateEntity
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.SeedData
import com.moneymanager.core.persistence.SystemCategoryIds
import com.moneymanager.core.services.AccountService
import com.moneymanager.core.services.AnalyticsService
import com.moneymanager.core.services.CreateTransactionRequest
import com.moneymanager.core.services.TransactionService
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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
class WealthAndReportsTest {

    private lateinit var db: MoneyManagerDatabase
    private lateinit var accountService: AccountService
    private lateinit var txService: TransactionService
    private lateinit var analyticsService: AnalyticsService

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = MoneyManagerDatabase.buildInMemory(context)
        SeedData.ensureSeeded(db)
        accountService = AccountService(db)
        txService = TransactionService(db)
        analyticsService = AnalyticsService(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun netWorthAndLiquidCapitalRespectNonWithdrawableDepositsLoansAndCrypto() = runTest {
        // 1. Debit card: 500,000 KZT -> Liquid + Net Worth
        accountService.createAccount(
            name = "Kaspi Gold",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.KASPI,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 50_000_000L,
        )
        // 2. Withdrawable deposit: 1,000,000 KZT -> Liquid + Net Worth
        accountService.createAccount(
            name = "Kaspi Deposit",
            type = AccountType.DEPOSIT,
            bankProvider = BankProvider.KASPI,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 100_000_000L,
            assetMetadata = AccountAssetMetadata(
                accountId = "",
                depositTermMonths = 12,
                isNonWithdrawable = false,
            ),
        )
        // 3. Non-withdrawable deposit: 2,000,000 KZT -> Net Worth ONLY (NOT Liquid)
        accountService.createAccount(
            name = "Freedom Locked Deposit",
            type = AccountType.DEPOSIT,
            bankProvider = BankProvider.FREEDOM,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 200_000_000L,
            assetMetadata = AccountAssetMetadata(
                accountId = "",
                depositTermMonths = 24,
                isNonWithdrawable = true,
            ),
        )
        // 4. Liquid investments: 3,000,000 KZT -> Liquid + Net Worth
        accountService.createAccount(
            name = "Brokerage",
            type = AccountType.INVESTMENT,
            bankProvider = BankProvider.FREEDOM,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 300_000_000L,
        )
        // 4b. Illiquid investment: 1,500,000 KZT -> Net Worth ONLY (NOT Liquid)
        accountService.createAccount(
            name = "Private Equity Lockup",
            type = AccountType.INVESTMENT,
            bankProvider = BankProvider.OTHER,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 150_000_000L,
            assetMetadata = AccountAssetMetadata(
                accountId = "",
                isNonWithdrawable = true,
            ),
        )
        // 5. Crypto: 1,000 USDT at 500 KZT/USDT = 500,000 KZT -> Liquid + Net Worth
        accountService.createAccount(
            name = "Binance USDT",
            type = AccountType.CRYPTO,
            bankProvider = BankProvider.OTHER,
            currencyCode = CurrencyCode.USDT,
            openingBalanceMinor = 100_000L, // 1,000.00 USDT
        )
        db.exchangeRateDao().upsert(
            ExchangeRateEntity(
                baseCurrency = CurrencyCode.USDT,
                quoteCurrency = CurrencyCode.KZT,
                rateMicros = 500_000_000L,
                effectiveDate = "2026-12-15",
                source = "test",
                updatedAt = "2026-12-15T00:00:00Z",
            )
        )
        // 6. Real estate: 40,000,000 KZT with 15,000,000 KZT mortgage -> +25,000,000 equity in Net Worth ONLY
        accountService.createAccount(
            name = "Apartment",
            type = AccountType.REAL_ESTATE,
            bankProvider = BankProvider.NONE,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 4_000_000_000L,
            assetMetadata = AccountAssetMetadata(
                accountId = "",
                hasLoan = true,
                loanRemainingMinor = 1_500_000_000L,
                loanTermMonths = 120,
            ),
        )
        // 7. Vehicle: 10,000,000 KZT with 3,000,000 KZT car loan -> +7,000,000 equity in Net Worth ONLY
        accountService.createAccount(
            name = "Crossover",
            type = AccountType.VEHICLE,
            bankProvider = BankProvider.NONE,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 1_000_000_000L,
            assetMetadata = AccountAssetMetadata(
                accountId = "",
                hasLoan = true,
                loanRemainingMinor = 300_000_000L,
                loanTermMonths = 36,
            ),
        )

        val snapshot = analyticsService.buildFullSnapshot(
            referenceDate = LocalDate.of(2026, 12, 15),
        )

        // Liquid = 500k (debit) + 1M (withdrawable deposit) + 3M (liquid investment) + 500k (crypto) = 5,000,000 KZT
        assertEquals(500_000_000L, snapshot.liquidCapitalMinor)
        assertEquals(snapshot.liquidCapitalMinor, analyticsService.computeLiquidCapital())

        // Asset loans = 15,000,000 (mortgage) + 3,000,000 (car loan) = 18,000,000 KZT
        assertEquals(1_800_000_000L, snapshot.assetLoansMinor)

        // Total assets = 500k + 1M + 2M + 3M + 1.5M + 500k + 40M + 10M = 58,500,000 KZT
        // Net Worth = 58,500,000 - 18,000,000 = 40,500,000 KZT = 4,050,000,000 minor
        assertEquals(4_050_000_000L, snapshot.netWorthMinor)
        assertEquals(snapshot.netWorthMinor, analyticsService.computeNetWorth())
    }

    @Test
    fun movingAccountAcrossCategoriesPreservesBalanceCleansMetadataAndUpdatesCapital() = runTest {
        val acc = accountService.createAccount(
            name = "Main Card",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.KASPI,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 100_000_000L, // 1,000,000 KZT
        )
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = acc.id,
                categoryId = SystemCategoryIds.GROCERIES,
                amountMinor = 10_000_000L, // -100,000 KZT -> current balance 900,000 KZT
                currencyCode = CurrencyCode.KZT,
                occurredAtIso = "2026-12-10T10:00:00Z",
            )
        )

        // Initial: Debit Card = 900k in both Net Worth & Liquid Capital
        var snap = analyticsService.buildFullSnapshot(LocalDate.of(2026, 12, 15))
        assertEquals(90_000_000L, snap.netWorthMinor)
        assertEquals(90_000_000L, snap.liquidCapitalMinor)

        // 1. Move to Non-Withdrawable Deposit (keeping balance 900k)
        accountService.updateAccountDetails(
            accountId = acc.id,
            newName = "Locked Deposit",
            newType = AccountType.DEPOSIT,
            targetBalanceMinor = 90_000_000L,
            assetMetadata = AccountAssetMetadata(
                accountId = acc.id,
                depositTermMonths = 12,
                isNonWithdrawable = true,
            ),
        )
        snap = analyticsService.buildFullSnapshot(LocalDate.of(2026, 12, 15))
        assertEquals(90_000_000L, accountService.getAccountWithBalance(acc.id)!!.currentBalanceMinor)
        assertEquals(90_000_000L, snap.netWorthMinor)
        assertEquals(0L, snap.liquidCapitalMinor)

        // 2. Move to Liquid Investment (deposit metadata cleaned, liquid restored)
        accountService.updateAccountDetails(
            accountId = acc.id,
            newName = "Freedom Broker",
            newType = AccountType.INVESTMENT,
            targetBalanceMinor = 90_000_000L,
            assetMetadata = AccountAssetMetadata(
                accountId = acc.id,
                isNonWithdrawable = false,
            ),
        )
        snap = analyticsService.buildFullSnapshot(LocalDate.of(2026, 12, 15))
        assertEquals(90_000_000L, accountService.getAccountWithBalance(acc.id)!!.currentBalanceMinor)
        assertEquals(90_000_000L, snap.netWorthMinor)
        assertEquals(90_000_000L, snap.liquidCapitalMinor)
        assertEquals(null, accountService.getAssetMetadataMap()[acc.id])

        // 3. Move to Real Estate with 400k mortgage -> Net Worth = 500k, Liquid = 0
        accountService.updateAccountDetails(
            accountId = acc.id,
            newName = "Studio",
            newType = AccountType.REAL_ESTATE,
            targetBalanceMinor = 90_000_000L,
            assetMetadata = AccountAssetMetadata(
                accountId = acc.id,
                hasLoan = true,
                loanRemainingMinor = 40_000_000L,
                loanTermMonths = 60,
            ),
        )
        snap = analyticsService.buildFullSnapshot(LocalDate.of(2026, 12, 15))
        assertEquals(50_000_000L, snap.netWorthMinor)
        assertEquals(40_000_000L, snap.assetLoansMinor)
        assertEquals(0L, snap.liquidCapitalMinor)

        // 4. Move back to Debit Card -> mortgage metadata cleared automatically, both back to 900k
        accountService.updateAccountDetails(
            accountId = acc.id,
            newName = "Main Card",
            newType = AccountType.DEBIT_CARD,
            targetBalanceMinor = 90_000_000L,
        )
        snap = analyticsService.buildFullSnapshot(LocalDate.of(2026, 12, 15))
        assertEquals(90_000_000L, accountService.getAccountWithBalance(acc.id)!!.currentBalanceMinor)
        assertEquals(90_000_000L, snap.netWorthMinor)
        assertEquals(0L, snap.assetLoansMinor)
        assertEquals(90_000_000L, snap.liquidCapitalMinor)
        assertEquals(null, accountService.getAssetMetadataMap()[acc.id])

        // 5. Toggle includeInNetWorth = false -> excluded from both Net Worth and Liquid Capital
        accountService.updateAccountDetails(
            accountId = acc.id,
            includeInNetWorth = false,
        )
        snap = analyticsService.buildFullSnapshot(LocalDate.of(2026, 12, 15))
        assertEquals(0L, snap.netWorthMinor)
        assertEquals(0L, snap.liquidCapitalMinor)

        // 6. Toggle includeInNetWorth = true -> restored to both
        accountService.updateAccountDetails(
            accountId = acc.id,
            includeInNetWorth = true,
        )
        snap = analyticsService.buildFullSnapshot(LocalDate.of(2026, 12, 15))
        assertEquals(90_000_000L, snap.netWorthMinor)
        assertEquals(90_000_000L, snap.liquidCapitalMinor)
    }

    @Test
    fun cryptoAccountsConvertViaSeededUsdTriangulationWithoutDirectKztRate() = runTest {
        // SeedData seeds USD->KZT (500), USDT->USD (1), BTC->USD (95,000)
        accountService.createAccount(
            name = "USDT Wallet",
            type = AccountType.CRYPTO,
            bankProvider = BankProvider.NONE,
            currencyCode = CurrencyCode.USDT,
            openingBalanceMinor = 100_000L, // 1,000.00 USDT -> 500,000 KZT
        )
        accountService.createAccount(
            name = "Bitcoin",
            type = AccountType.CRYPTO,
            bankProvider = BankProvider.NONE,
            currencyCode = CurrencyCode.BTC,
            openingBalanceMinor = 10_000_000L, // 0.10000000 BTC -> 9,500 USD -> 4,750,000 KZT
        )

        val snap = analyticsService.buildFullSnapshot(LocalDate.of(2026, 12, 15))
        // Expected: 500,000 + 4,750,000 = 5,250,000 KZT = 525,000,000 minor
        assertEquals(525_000_000L, snap.netWorthMinor)
        assertEquals(525_000_000L, snap.liquidCapitalMinor)
    }

    @Test
    fun cashFlowRangesAndAccountBalanceHistoryIncludeTransfers() = runTest {
        val checking = accountService.createAccount(
            name = "Checking",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.FREEDOM,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 10_000_000L, // 100,000 KZT
        )
        val savings = accountService.createAccount(
            name = "Reserve",
            type = AccountType.DEPOSIT,
            bankProvider = BankProvider.KASPI,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 0L,
        )

        val today = LocalDate.of(2026, 12, 15)

        // Salary 2 months ago: +500,000 KZT
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.INCOME,
                accountId = checking.id,
                categoryId = SystemCategoryIds.SALARY,
                amountMinor = 50_000_000L,
                currencyCode = CurrencyCode.KZT,
                occurredAtIso = "2026-10-10T10:00:00Z",
            )
        )
        // Expense 1 month ago: -120,000 KZT
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = checking.id,
                categoryId = SystemCategoryIds.GROCERIES,
                amountMinor = 12_000_000L,
                currencyCode = CurrencyCode.KZT,
                occurredAtIso = "2026-11-12T10:00:00Z",
            )
        )
        // Transfer this month from Checking -> Reserve: 200,000 KZT
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.TRANSFER,
                accountId = checking.id,
                counterAccountId = savings.id,
                amountMinor = 20_000_000L,
                currencyCode = CurrencyCode.KZT,
                counterAmountMinor = 20_000_000L,
                counterCurrencyCode = CurrencyCode.KZT,
                occurredAtIso = "2026-12-05T10:00:00Z",
            )
        )

        // Check Cash Flow 3M points and netMinor
        val cashFlow3M = analyticsService.computeCashFlow(
            range = ReportTimeRange.MONTH_3,
            referenceDate = today,
            baseCurrencyCode = CurrencyCode.KZT,
        )
        assertEquals(3, cashFlow3M.size)
        assertEquals(50_000_000L, cashFlow3M[0].netMinor) // Oct: +500k
        assertEquals(-12_000_000L, cashFlow3M[1].netMinor) // Nov: -120k
        assertEquals(0L, cashFlow3M[2].netMinor) // Dec: transfer doesn't count as income/expense

        // Check Checking account balance history: 100k + 500k - 120k - 200k = 280,000 KZT
        val checkingHistory = analyticsService.computeAccountBalanceHistory(
            accountId = checking.id,
            range = ReportTimeRange.MONTH_3,
            referenceDate = today,
        )
        assertNotNull(checkingHistory)
        assertEquals(28_000_000L, checkingHistory!!.currentBalanceMinor)
        assertEquals(28_000_000L, checkingHistory.points.last().balanceMinor)
        assertTrue(checkingHistory.points.size >= 4)

        // Check Reserve account balance history (incoming transfer): 0 -> 200,000 KZT
        val savingsHistory = analyticsService.computeAccountBalanceHistory(
            accountId = savings.id,
            range = ReportTimeRange.MONTH_1,
            referenceDate = today,
        )
        assertNotNull(savingsHistory)
        assertEquals(20_000_000L, savingsHistory!!.currentBalanceMinor)
        assertEquals(20_000_000L, savingsHistory.points.last().balanceMinor)
        assertEquals(0L, savingsHistory.points.first().balanceMinor)
    }

    @Test
    fun customDateRangeAdaptsXAxisDaysMonthsYearsAndHistoricalBalances() = runTest {
        // Granularity thresholds
        assertEquals(
            ChartGranularity.DAYS,
            ChartGranularity.forDateRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 15)),
        )
        assertEquals(
            ChartGranularity.MONTHS,
            ChartGranularity.forDateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 15)),
        )
        assertEquals(
            ChartGranularity.YEARS,
            ChartGranularity.forDateRange(LocalDate.of(2024, 1, 1), LocalDate.of(2026, 12, 15)),
        )

        val acc = accountService.createAccount(
            name = "Main",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.KASPI,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 10_000_000L, // 100,000 KZT
        )

        // 2024: +200,000 KZT
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.INCOME,
                accountId = acc.id,
                categoryId = SystemCategoryIds.SALARY,
                amountMinor = 20_000_000L,
                currencyCode = CurrencyCode.KZT,
                occurredAtIso = "2024-06-15T10:00:00Z",
            )
        )
        // 2025: -50,000 KZT
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.EXPENSE,
                accountId = acc.id,
                categoryId = SystemCategoryIds.GROCERIES,
                amountMinor = 5_000_000L,
                currencyCode = CurrencyCode.KZT,
                occurredAtIso = "2025-05-10T10:00:00Z",
            )
        )
        // 2026-12-05: +100,000 KZT
        txService.createTransaction(
            CreateTransactionRequest(
                type = TransactionType.INCOME,
                accountId = acc.id,
                categoryId = SystemCategoryIds.SALARY,
                amountMinor = 10_000_000L,
                currencyCode = CurrencyCode.KZT,
                occurredAtIso = "2026-12-05T10:00:00Z",
            )
        )

        val today = LocalDate.of(2026, 12, 15)

        // 1. Short custom range (10 days) -> DAYS granularity (10 daily buckets)
        val dailyCashFlow = analyticsService.computeCashFlow(
            range = ReportTimeRange.CUSTOM,
            referenceDate = today,
            baseCurrencyCode = CurrencyCode.KZT,
            customRange = DateRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 10)),
        )
        assertEquals(10, dailyCashFlow.size)
        assertEquals(10_000_000L, dailyCashFlow[4].incomeMinor) // Dec 5

        // 2. Multi-year custom range (2024-01-01..2026-12-15) -> YEARS granularity
        val yearlyCashFlow = analyticsService.computeCashFlow(
            range = ReportTimeRange.CUSTOM,
            referenceDate = today,
            baseCurrencyCode = CurrencyCode.KZT,
            customRange = DateRange(LocalDate.of(2024, 1, 1), LocalDate.of(2026, 12, 15)),
        )
        assertEquals(listOf("2024", "2025", "2026"), yearlyCashFlow.map { it.label })
        assertEquals(20_000_000L, yearlyCashFlow[0].incomeMinor)
        assertEquals(5_000_000L, yearlyCashFlow[1].expenseMinor)
        assertEquals(10_000_000L, yearlyCashFlow[2].incomeMinor)

        // 3. Historical custom range ending in 2025 (2025-01-01..2025-12-31):
        // Ending balance at 2025-12-31 must be 100k + 200k - 50k = 250,000 KZT (excluding 2026's +100k)
        val histRange = DateRange(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31))
        val histNw = analyticsService.computeNetWorthHistory(
            range = ReportTimeRange.CUSTOM,
            referenceDate = today,
            baseCurrencyCode = CurrencyCode.KZT,
            customRange = histRange,
        )
        assertEquals(12, histNw.size)
        assertEquals(25_000_000L, histNw.last().netWorthMinor)

        val histAcc = analyticsService.computeAccountBalanceHistory(
            accountId = acc.id,
            range = ReportTimeRange.CUSTOM,
            referenceDate = today,
            customRange = histRange,
        )
        assertNotNull(histAcc)
        assertEquals(12, histAcc!!.points.size)
        assertEquals(25_000_000L, histAcc.currentBalanceMinor)
        assertEquals(25_000_000L, histAcc.points.last().balanceMinor)
    }
}
