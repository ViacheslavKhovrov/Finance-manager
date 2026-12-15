package com.moneymanager.core.services

import com.moneymanager.core.domain.AccountAssetMetadata
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.BudgetPeriodType
import com.moneymanager.core.domain.BudgetProgress
import com.moneymanager.core.domain.ChartGranularity
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.DateRange
import com.moneymanager.core.domain.DebtDirection
import com.moneymanager.core.domain.DebtKind
import com.moneymanager.core.domain.DebtStatus
import com.moneymanager.core.domain.ReportTimeRange
import com.moneymanager.core.domain.SpendingPeriodMode
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.WidgetAccountSummary
import com.moneymanager.core.persistence.WidgetSnapshot
import com.moneymanager.core.persistence.WidgetUpcomingBill
import com.moneymanager.core.persistence.toDomain
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

data class CategoryBreakdownItem(
    val categoryId: String?,
    val categoryName: String,
    val colorHex: String,
    val amountMinor: Long,
    val sharePct: Int,
)

data class MonthlyCashFlowPoint(
    val label: String,
    val startDate: LocalDate,
    val incomeMinor: Long,
    val expenseMinor: Long,
) {
    val netMinor: Long
        get() = Math.subtractExact(incomeMinor, expenseMinor)
}

data class NetWorthPoint(
    val label: String,
    val date: LocalDate,
    val netWorthMinor: Long,
)

data class AccountBalancePoint(
    val label: String,
    val date: LocalDate,
    val balanceMinor: Long,
)

data class AccountBalanceHistory(
    val accountId: String,
    val accountName: String,
    val currencyCode: String,
    val currentBalanceMinor: Long,
    val periodChangeMinor: Long,
    val points: List<AccountBalancePoint>,
)

data class SpendingAnomaly(
    val categoryId: String,
    val categoryName: String,
    val currentMinor: Long,
    val threeMonthAvgMinor: Long,
    val increasePct: Int,
)

data class UpcomingBillItem(
    val id: String,
    val title: String,
    val amountMinor: Long,
    val currencyCode: String,
    val dueDate: LocalDate,
    val daysUntilDue: Long,
    val isCreditCard: Boolean,
    val isInstallment: Boolean,
)

data class PeriodFinancialSummary(
    val range: DateRange,
    val baseCurrencyCode: String,
    val incomeMinor: Long,
    val expenseMinor: Long,
    val netMinor: Long,
    val categoryBreakdown: List<CategoryBreakdownItem>,
)

data class AnalyticsSnapshot(
    val baseCurrencyCode: String,
    val firstDayOfMonth: Int,
    val netWorthMinor: Long,
    val accountsTotalMinor: Long,
    val debtsIOweMinor: Long,
    val debtsOwedToMeMinor: Long,
    val installmentsTotalRemainingMinor: Long,
    val installmentsMonthlyLoadMinor: Long,
    val currentPeriod: PeriodFinancialSummary,
    val cashFlow6Months: List<MonthlyCashFlowPoint>,
    val netWorthHistory6Months: List<NetWorthPoint>,
    val budgets: List<BudgetProgress>,
    val anomalies: List<SpendingAnomaly>,
    val upcomingBills14Days: List<UpcomingBillItem>,
    val pendingInboxCount: Int,
    val liquidCapitalMinor: Long = netWorthMinor,
    val assetLoansMinor: Long = 0L,
    val accountConvertedBalances: Map<String, Long> = emptyMap(),
    val accountLoanConverted: Map<String, Long> = emptyMap(),
)

/**
 * Read-Only deterministic analytics engine.
 * All financial totals, percentages, budgets, and AI numbers come exclusively from here —
 * NEVER computed by an LLM.
 */
class AnalyticsService(
    private val db: MoneyManagerDatabase,
    private val fxConverter: FxConverter = FxConverter(db),
) {
    private val metadataJson = Json { ignoreUnknownKeys = true }

    suspend fun baseCurrency(): String {
        return db.appSettingDao().getValue(AppSettingKeys.BASE_CURRENCY) ?: CurrencyCode.KZT
    }

    suspend fun firstDayOfMonth(): Int {
        return db.appSettingDao().getValue(AppSettingKeys.FIRST_DAY_OF_MONTH)
            ?.toIntOrNull()?.coerceIn(1, 28) ?: 1
    }

    private suspend fun loadAssetMetadataMap(): Map<String, AccountAssetMetadata> {
        val raw = db.appSettingDao().getValue(AppSettingKeys.ACCOUNT_ASSET_METADATA_JSON)
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            metadataJson.decodeFromString<Map<String, AccountAssetMetadata>>(raw)
        }.getOrDefault(emptyMap())
    }

    private fun isLiquidAccount(type: AccountType, currencyCode: String, meta: AccountAssetMetadata?): Boolean {
        if (currencyCode.uppercase(Locale.ROOT) in AccountType.CRYPTO_CURRENCIES) return false
        return when (type) {
            AccountType.CASH, AccountType.DEBIT_CARD, AccountType.CREDIT_CARD -> true
            AccountType.SAVINGS, AccountType.DEPOSIT -> meta?.isNonWithdrawable != true
            AccountType.INVESTMENT, AccountType.CRYPTO, AccountType.REAL_ESTATE, AccountType.VEHICLE -> false
        }
    }

    suspend fun computeNetWorth(baseCurrencyCode: String? = null): Long {
        val base = baseCurrencyCode ?: baseCurrency()
        val accounts = db.accountDao().getAll().filter { it.isArchived == 0 && it.includeInNetWorth == 1 }
        val balances = db.accountDao().getAllBalances().associateBy { it.accountId }
        val metadataMap = loadAssetMetadataMap()

        var total = 0L
        for (acc in accounts) {
            val bal = balances[acc.id]?.currentBalanceMinor ?: acc.openingBalanceMinor
            val converted = fxConverter.convert(bal, acc.currencyCode, base).convertedMinor
            total = Math.addExact(total, converted)

            val meta = metadataMap[acc.id]
            val accType = AccountType.fromDb(acc.type)
            if ((accType == AccountType.REAL_ESTATE || accType == AccountType.VEHICLE) &&
                meta?.hasLoan == true && meta.loanRemainingMinor > 0L
            ) {
                val loanBase = fxConverter.convert(meta.loanRemainingMinor, acc.currencyCode, base).convertedMinor
                total = Math.subtractExact(total, loanBase)
            }
        }

        val activeDebts = db.debtDao().getAll().filter { it.status == DebtStatus.ACTIVE.dbValue }
        val debtBalances = db.debtDao().getAllBalances().associateBy { it.debtId }
        for (debt in activeDebts) {
            val rem = (debtBalances[debt.id]?.remainingMinor ?: debt.principalMinor).coerceAtLeast(0L)
            if (rem == 0L) continue
            val converted = fxConverter.convert(rem, debt.currencyCode, base).convertedMinor
            total = if (debt.direction == DebtDirection.OWED_TO_ME.dbValue) {
                Math.addExact(total, converted)
            } else {
                Math.subtractExact(total, converted)
            }
        }
        return total
    }

    suspend fun computeLiquidCapital(baseCurrencyCode: String? = null): Long {
        val base = baseCurrencyCode ?: baseCurrency()
        val accounts = db.accountDao().getAll().filter { it.isArchived == 0 && it.includeInNetWorth == 1 }
        val balances = db.accountDao().getAllBalances().associateBy { it.accountId }
        val metadataMap = loadAssetMetadataMap()

        var liquid = 0L
        for (acc in accounts) {
            val accType = AccountType.fromDb(acc.type)
            if (!isLiquidAccount(accType, acc.currencyCode, metadataMap[acc.id])) continue
            val bal = balances[acc.id]?.currentBalanceMinor ?: acc.openingBalanceMinor
            val converted = fxConverter.convert(bal, acc.currencyCode, base).convertedMinor
            liquid = Math.addExact(liquid, converted)
        }
        return liquid
    }

    suspend fun computePeriodSummary(
        range: DateRange,
        baseCurrencyCode: String? = null,
    ): PeriodFinancialSummary {
        val base = baseCurrencyCode ?: baseCurrency()
        val txs = db.transactionDao().getInDateRange(range.startIsoUtc, range.endIsoUtcExclusive)
        val categoriesById = db.categoryDao().getAll().associateBy { it.id }
        val txIds = txs.map { it.id }
        val splitsByTx = if (txIds.isNotEmpty()) {
            txIds.chunked(500)
                .flatMap { chunk -> db.transactionDao().getSplitsForTransactions(chunk) }
                .groupBy { it.transactionId }
        } else {
            emptyMap()
        }

        var income = 0L
        var expense = 0L
        val categoryTotals = LinkedHashMap<String?, Long>()

        for (tx in txs) {
            val txType = TransactionType.fromDb(tx.type)
            // Exclude adjustments and transfers from income/expense analytics!
            if (txType == TransactionType.TRANSFER ||
                txType == TransactionType.ADJUSTMENT_IN ||
                txType == TransactionType.ADJUSTMENT_OUT
            ) {
                continue
            }
            val amountInBase = if (tx.baseCurrencyCode == base) {
                tx.baseAmountMinor
            } else {
                fxConverter.convert(tx.amountMinor, tx.currencyCode, base).convertedMinor
            }

            if (txType == TransactionType.INCOME) {
                income = Math.addExact(income, amountInBase)
            } else if (txType == TransactionType.EXPENSE) {
                expense = Math.addExact(expense, amountInBase)
                val txSplits = splitsByTx[tx.id]
                if (!txSplits.isNullOrEmpty()) {
                    for (split in txSplits) {
                        val splitBase = if (tx.currencyCode == base) {
                            split.amountMinor
                        } else {
                            fxConverter.convert(split.amountMinor, tx.currencyCode, base).convertedMinor
                        }
                        categoryTotals[split.categoryId] = Math.addExact(
                            categoryTotals[split.categoryId] ?: 0L,
                            splitBase,
                        )
                    }
                } else {
                    categoryTotals[tx.categoryId] = Math.addExact(
                        categoryTotals[tx.categoryId] ?: 0L,
                        amountInBase,
                    )
                }
            }
        }

        val breakdown = categoryTotals.entries
            .sortedByDescending { it.value }
            .map { (catId, amount) ->
                val cat = catId?.let { categoriesById[it] }
                val pct = if (expense > 0L) {
                    BigDecimal(amount)
                        .multiply(BigDecimal(100))
                        .divide(BigDecimal(expense), 0, RoundingMode.HALF_EVEN)
                        .toInt()
                } else {
                    0
                }
                CategoryBreakdownItem(
                    categoryId = catId,
                    categoryName = cat?.name ?: "Uncategorized",
                    colorHex = cat?.colorHex ?: "#8E8E93",
                    amountMinor = amount,
                    sharePct = pct,
                )
            }

        return PeriodFinancialSummary(
            range = range,
            baseCurrencyCode = base,
            incomeMinor = income,
            expenseMinor = expense,
            netMinor = Math.subtractExact(income, expense),
            categoryBreakdown = breakdown,
        )
    }

    suspend fun computeSpendingSummary(
        mode: SpendingPeriodMode,
        anchorDate: LocalDate = DateFormatting.todayUtc(),
        baseCurrencyCode: String? = null,
    ): PeriodFinancialSummary {
        val range = DateFormatting.spendingPeriodRange(anchorDate, mode)
        return computePeriodSummary(range, baseCurrencyCode)
    }

    suspend fun computeCashFlow6Months(
        referenceDate: LocalDate = DateFormatting.todayUtc(),
        baseCurrencyCode: String? = null,
    ): List<MonthlyCashFlowPoint> = computeCashFlow(ReportTimeRange.MONTH_6, referenceDate, baseCurrencyCode)

    suspend fun computeCashFlow(
        range: ReportTimeRange,
        referenceDate: LocalDate = DateFormatting.todayUtc(),
        baseCurrencyCode: String? = null,
        customRange: DateRange? = null,
    ): List<MonthlyCashFlowPoint> {
        val base = baseCurrencyCode ?: baseCurrency()
        if (range == ReportTimeRange.CUSTOM && customRange != null) {
            return computeCashFlowForDateRange(customRange.startDate, customRange.endDate, base)
        }

        val firstDay = firstDayOfMonth()
        val currentRange = DateFormatting.financialMonthRange(referenceDate, firstDay)

        if (range == ReportTimeRange.ALL_TIME) {
            val earliestIso = db.transactionDao().getEarliestOccurredAt()
            val earliestDate = earliestIso?.let {
                runCatching { DateFormatting.parseLocalDate(it.take(10)) }.getOrNull()
            }
            val start = if (earliestDate != null && earliestDate.isBefore(referenceDate.minusMonths(2))) {
                earliestDate
            } else {
                referenceDate.minusMonths(5).withDayOfMonth(1)
            }
            return computeCashFlowForDateRange(start, referenceDate, base)
        }

        val monthCount = when (range) {
            ReportTimeRange.MONTH_1 -> 1
            ReportTimeRange.MONTH_3 -> 3
            ReportTimeRange.MONTH_6 -> 6
            ReportTimeRange.YEAR_1 -> 12
            ReportTimeRange.ALL_TIME, ReportTimeRange.CUSTOM -> 6
        }

        val ranges = mutableListOf<DateRange>()
        var cursor = currentRange
        repeat(monthCount) {
            ranges.add(0, cursor)
            cursor = DateFormatting.previousFinancialMonthRange(cursor, firstDay)
        }

        val showYear = monthCount > 10
        val monthFormatter = DateTimeFormatter.ofPattern(if (showYear) "MMM yy" else "MMM", Locale.getDefault())

        return ranges.map { r ->
            val summary = computePeriodSummary(r, base)
            val label = monthFormatter.format(r.startDate).replaceFirstChar { it.uppercase() }
            MonthlyCashFlowPoint(
                label = label,
                startDate = r.startDate,
                incomeMinor = summary.incomeMinor,
                expenseMinor = summary.expenseMinor,
            )
        }
    }

    suspend fun computeCashFlowForDateRange(
        startDate: LocalDate,
        endDate: LocalDate,
        baseCurrencyCode: String? = null,
    ): List<MonthlyCashFlowPoint> {
        val base = baseCurrencyCode ?: baseCurrency()
        val start = if (startDate.isAfter(endDate)) endDate else startDate
        val end = if (startDate.isAfter(endDate)) startDate else endDate
        val fullRange = DateRange(start, end)
        val granularity = ChartGranularity.forDateRange(start, end)
        val txs = db.transactionDao().getInDateRange(fullRange.startIsoUtc, fullRange.endIsoUtcExclusive)

        data class BucketAcc(
            val label: String,
            val startDate: LocalDate,
            var income: Long = 0L,
            var expense: Long = 0L,
        )

        val buckets = LinkedHashMap<String, BucketAcc>()
        val crossYear = start.year != end.year

        when (granularity) {
            ChartGranularity.DAYS -> {
                val fmt = DateTimeFormatter.ofPattern(if (crossYear) "d MMM yy" else "d MMM", Locale.getDefault())
                var d = start
                while (!d.isAfter(end)) {
                    val key = d.toString()
                    buckets[key] = BucketAcc(
                        label = fmt.format(d).replaceFirstChar { it.uppercase() },
                        startDate = d,
                    )
                    d = d.plusDays(1)
                }
            }

            ChartGranularity.MONTHS -> {
                val fmt = DateTimeFormatter.ofPattern(if (crossYear) "MMM yy" else "MMM", Locale.getDefault())
                var ym = YearMonth.from(start)
                val endYm = YearMonth.from(end)
                while (!ym.isAfter(endYm)) {
                    val bucketStart = if (ym == YearMonth.from(start)) start else ym.atDay(1)
                    buckets[ym.toString()] = BucketAcc(
                        label = fmt.format(bucketStart).replaceFirstChar { it.uppercase() },
                        startDate = bucketStart,
                    )
                    ym = ym.plusMonths(1)
                }
            }

            ChartGranularity.YEARS -> {
                for (year in start.year..end.year) {
                    val bucketStart = if (year == start.year) start else LocalDate.of(year, 1, 1)
                    buckets[year.toString()] = BucketAcc(
                        label = year.toString(),
                        startDate = bucketStart,
                    )
                }
            }
        }

        for (tx in txs) {
            val txType = TransactionType.fromDb(tx.type)
            if (txType != TransactionType.INCOME && txType != TransactionType.EXPENSE) continue
            val txDate = runCatching { DateFormatting.parseLocalDate(tx.occurredAt.take(10)) }.getOrNull() ?: continue
            if (txDate.isBefore(start) || txDate.isAfter(end)) continue

            val key = when (granularity) {
                ChartGranularity.DAYS -> txDate.toString()
                ChartGranularity.MONTHS -> YearMonth.from(txDate).toString()
                ChartGranularity.YEARS -> txDate.year.toString()
            }
            val acc = buckets[key] ?: continue
            val amountInBase = if (tx.baseCurrencyCode == base) {
                tx.baseAmountMinor
            } else {
                fxConverter.convert(tx.amountMinor, tx.currencyCode, base).convertedMinor
            }
            if (txType == TransactionType.INCOME) {
                acc.income = Math.addExact(acc.income, amountInBase)
            } else {
                acc.expense = Math.addExact(acc.expense, amountInBase)
            }
        }

        return buckets.values.map { acc ->
            MonthlyCashFlowPoint(
                label = acc.label,
                startDate = acc.startDate,
                incomeMinor = acc.income,
                expenseMinor = acc.expense,
            )
        }
    }

    suspend fun computeNetWorthHistory6Months(
        referenceDate: LocalDate = DateFormatting.todayUtc(),
        baseCurrencyCode: String? = null,
    ): List<NetWorthPoint> = computeNetWorthHistory(ReportTimeRange.MONTH_6, referenceDate, baseCurrencyCode)

    suspend fun computeNetWorthHistory(
        range: ReportTimeRange,
        referenceDate: LocalDate = DateFormatting.todayUtc(),
        baseCurrencyCode: String? = null,
        customRange: DateRange? = null,
    ): List<NetWorthPoint> {
        val base = baseCurrencyCode ?: baseCurrency()
        val currentNw = computeNetWorth(base)
        val cashFlows = computeCashFlow(range, referenceDate, base, customRange)
        if (cashFlows.isEmpty()) return emptyList()

        // If custom range ends strictly in the past, unwind cashflows after endDate so historical values are accurate
        var runningNw = currentNw
        if (range == ReportTimeRange.CUSTOM && customRange != null) {
            val end = if (customRange.startDate.isAfter(customRange.endDate)) customRange.startDate else customRange.endDate
            if (end.isBefore(referenceDate)) {
                val afterSummary = computePeriodSummary(DateRange(end.plusDays(1), referenceDate), base)
                val afterDelta = Math.subtractExact(afterSummary.incomeMinor, afterSummary.expenseMinor)
                runningNw = Math.subtractExact(runningNw, afterDelta)
            }
        }

        if (cashFlows.size == 1) {
            val only = cashFlows[0]
            val delta = Math.subtractExact(only.incomeMinor, only.expenseMinor)
            val startOfDayNw = Math.subtractExact(runningNw, delta)
            return listOf(
                NetWorthPoint(only.label, only.startDate, startOfDayNw),
                NetWorthPoint(only.label, only.startDate, runningNw),
            )
        }

        val points = MutableList(cashFlows.size) { index ->
            NetWorthPoint(cashFlows[index].label, cashFlows[index].startDate, runningNw)
        }
        for (i in cashFlows.lastIndex downTo 0) {
            points[i] = NetWorthPoint(cashFlows[i].label, cashFlows[i].startDate, runningNw)
            val netDelta = Math.subtractExact(cashFlows[i].incomeMinor, cashFlows[i].expenseMinor)
            runningNw = Math.subtractExact(runningNw, netDelta)
        }
        return points
    }

    suspend fun computeAccountBalanceHistory(
        accountId: String,
        range: ReportTimeRange,
        referenceDate: LocalDate = DateFormatting.todayUtc(),
        customRange: DateRange? = null,
    ): AccountBalanceHistory? {
        val acc = db.accountDao().getById(accountId) ?: return null
        val txs = db.transactionDao().getForAccountChronological(accountId)
        val currentBal = db.accountDao().getBalanceByAccountId(accountId)?.currentBalanceMinor
            ?: acc.openingBalanceMinor

        // Compute dated events with exact balance after each transaction
        val datedBalances = mutableListOf<Pair<LocalDate, Long>>()
        var running = acc.openingBalanceMinor
        for (tx in txs) {
            val txType = TransactionType.fromDb(tx.type)
            var delta = 0L
            if (tx.accountId == accountId) {
                delta += when (txType) {
                    TransactionType.INCOME, TransactionType.ADJUSTMENT_IN -> tx.amountMinor
                    TransactionType.EXPENSE, TransactionType.ADJUSTMENT_OUT -> -tx.amountMinor
                    TransactionType.TRANSFER -> -(tx.amountMinor + tx.feeMinor)
                }
            }
            if (tx.counterAccountId == accountId && txType == TransactionType.TRANSFER) {
                delta += (tx.counterAmountMinor ?: tx.amountMinor)
            }
            running = Math.addExact(running, delta)
            val txDate = runCatching { DateFormatting.parseLocalDate(tx.occurredAt.take(10)) }
                .getOrDefault(referenceDate)
            datedBalances.add(txDate to running)
        }

        val earliestTxDate = datedBalances.firstOrNull()?.first ?: referenceDate.minusMonths(1)
        val (startDate, endDate) = if (range == ReportTimeRange.CUSTOM && customRange != null) {
            val s = if (customRange.startDate.isAfter(customRange.endDate)) customRange.endDate else customRange.startDate
            val e = if (customRange.startDate.isAfter(customRange.endDate)) customRange.startDate else customRange.endDate
            s to e
        } else {
            val s = when (range) {
                ReportTimeRange.MONTH_1 -> referenceDate.minusDays(29)
                ReportTimeRange.MONTH_3 -> referenceDate.minusMonths(3)
                ReportTimeRange.MONTH_6 -> referenceDate.minusMonths(6)
                ReportTimeRange.YEAR_1 -> referenceDate.minusMonths(12)
                ReportTimeRange.ALL_TIME -> if (earliestTxDate.isBefore(referenceDate.minusDays(7))) {
                    earliestTxDate
                } else {
                    referenceDate.minusMonths(1)
                }
                ReportTimeRange.CUSTOM -> referenceDate.minusMonths(3)
            }
            s to referenceDate
        }

        val granularity = ChartGranularity.forDateRange(startDate, endDate)
        val crossYear = startDate.year != endDate.year

        val sampleDates: List<LocalDate> = when (granularity) {
            ChartGranularity.DAYS -> buildList {
                var d = startDate
                while (!d.isAfter(endDate)) {
                    add(d)
                    d = d.plusDays(1)
                }
            }

            ChartGranularity.MONTHS -> buildList {
                var ym = YearMonth.from(startDate)
                val endYm = YearMonth.from(endDate)
                while (!ym.isAfter(endYm)) {
                    val sample = ym.atEndOfMonth().let { if (it.isAfter(endDate)) endDate else it }
                    val clamped = if (sample.isBefore(startDate)) startDate else sample
                    if (lastOrNull() != clamped) add(clamped)
                    ym = ym.plusMonths(1)
                }
                if (lastOrNull() != endDate) add(endDate)
            }

            ChartGranularity.YEARS -> buildList {
                for (year in startDate.year..endDate.year) {
                    val yearEnd = LocalDate.of(year, 12, 31).let { if (it.isAfter(endDate)) endDate else it }
                    val clamped = if (yearEnd.isBefore(startDate)) startDate else yearEnd
                    if (lastOrNull() != clamped) add(clamped)
                }
                if (size < 2 && firstOrNull() != startDate) {
                    add(0, startDate)
                }
            }
        }

        val labelPattern = when (granularity) {
            ChartGranularity.DAYS -> if (crossYear) "d MMM yy" else "d MMM"
            ChartGranularity.MONTHS -> if (crossYear) "MMM yy" else "MMM"
            ChartGranularity.YEARS -> "yyyy"
        }
        val formatter = DateTimeFormatter.ofPattern(labelPattern, Locale.getDefault())

        fun balanceOnOrBefore(date: LocalDate): Long {
            var bal = acc.openingBalanceMinor
            for ((d, b) in datedBalances) {
                if (!d.isAfter(date)) bal = b else break
            }
            return bal
        }

        val points = if (sampleDates.size == 1) {
            val d = sampleDates[0]
            val startBal = balanceOnOrBefore(d.minusDays(1))
            val endBal = if (!d.isBefore(referenceDate)) currentBal else balanceOnOrBefore(d)
            val lbl = formatter.format(d).replaceFirstChar { it.uppercase() }
            listOf(
                AccountBalancePoint(label = lbl, date = d, balanceMinor = startBal),
                AccountBalancePoint(label = lbl, date = d, balanceMinor = endBal),
            )
        } else {
            sampleDates.mapIndexed { index, date ->
                val bal = if (index == sampleDates.lastIndex && !date.isBefore(referenceDate)) {
                    currentBal
                } else {
                    balanceOnOrBefore(date)
                }
                AccountBalancePoint(
                    label = formatter.format(date).replaceFirstChar { it.uppercase() },
                    date = date,
                    balanceMinor = bal,
                )
            }
        }
        val endDisplayBalance = points.lastOrNull()?.balanceMinor ?: currentBal
        val firstBal = points.firstOrNull()?.balanceMinor ?: endDisplayBalance
        return AccountBalanceHistory(
            accountId = acc.id,
            accountName = acc.name,
            currencyCode = acc.currencyCode,
            currentBalanceMinor = endDisplayBalance,
            periodChangeMinor = Math.subtractExact(endDisplayBalance, firstBal),
            points = points,
        )
    }

    suspend fun computeBudgetsProgress(
        referenceDate: LocalDate = DateFormatting.todayUtc(),
    ): List<BudgetProgress> {
        val firstDay = firstDayOfMonth()
        val activeBudgets = db.budgetDao().getAll().filter { it.isActive == 1 }.map { it.toDomain() }
        if (activeBudgets.isEmpty()) return emptyList()

        return activeBudgets.map { budget ->
            val currentRange = when (budget.periodType) {
                BudgetPeriodType.WEEKLY -> {
                    val dow = referenceDate.dayOfWeek.value - 1
                    val start = referenceDate.minusDays(dow.toLong())
                    DateRange(start, start.plusDays(6))
                }
                BudgetPeriodType.MONTHLY -> DateFormatting.financialMonthRange(referenceDate, firstDay)
                BudgetPeriodType.CUSTOM -> {
                    val start = DateFormatting.parseLocalDate(budget.startDate)
                    val end = budget.endDate?.let { DateFormatting.parseLocalDate(it) } ?: start.plusMonths(1).minusDays(1)
                    DateRange(start, end)
                }
            }

            val spent = computeBudgetSpentInRange(budget.categoryId, budget.currencyCode, currentRange)
            val rollover = if (budget.rolloverEnabled && budget.periodType == BudgetPeriodType.MONTHLY) {
                val prevRange = DateFormatting.previousFinancialMonthRange(currentRange, firstDay)
                val prevSpent = computeBudgetSpentInRange(budget.categoryId, budget.currencyCode, prevRange)
                (budget.limitMinor - prevSpent).coerceAtLeast(0L)
            } else {
                0L
            }

            val effectiveLimit = Math.addExact(budget.limitMinor, rollover)
            val remaining = Math.subtractExact(effectiveLimit, spent)
            val spentPct = if (effectiveLimit > 0L) {
                BigDecimal(spent).multiply(BigDecimal(100))
                    .divide(BigDecimal(effectiveLimit), 0, RoundingMode.HALF_EVEN)
                    .toInt()
            } else 0

            val elapsedDays = (ChronoUnit.DAYS.between(currentRange.startDate, referenceDate) + 1L)
                .coerceIn(1L, currentRange.totalDays)
            val pacePct = BigDecimal(elapsedDays).multiply(BigDecimal(100))
                .divide(BigDecimal(currentRange.totalDays.coerceAtLeast(1L)), 0, RoundingMode.HALF_EVEN)
                .toInt()
                .coerceIn(0, 100)

            BudgetProgress(
                budget = budget,
                effectiveLimitMinor = effectiveLimit,
                rolloverMinor = rollover,
                spentMinor = spent,
                remainingMinor = remaining,
                spentPct = spentPct,
                pacePct = pacePct,
                isWarning = spentPct >= budget.alertThresholdPct && spentPct < 100,
                isExceeded = spentPct >= 100,
                periodKey = "${currentRange.startDate}_${currentRange.endDate}",
            )
        }
    }

    private suspend fun computeBudgetSpentInRange(
        categoryId: String?,
        budgetCurrency: String,
        range: DateRange,
    ): Long {
        val summary = computePeriodSummary(range, budgetCurrency)
        return if (categoryId == null) {
            summary.expenseMinor
        } else {
            summary.categoryBreakdown.firstOrNull { it.categoryId == categoryId }?.amountMinor ?: 0L
        }
    }

    suspend fun detectAnomalies(
        referenceDate: LocalDate = DateFormatting.todayUtc(),
        baseCurrencyCode: String? = null,
    ): List<SpendingAnomaly> {
        val base = baseCurrencyCode ?: baseCurrency()
        val firstDay = firstDayOfMonth()
        val currentRange = DateFormatting.financialMonthRange(referenceDate, firstDay)
        val currentSummary = computePeriodSummary(currentRange, base)

        val priorTotals = mutableMapOf<String, Long>()
        var cursor = currentRange
        repeat(3) {
            cursor = DateFormatting.previousFinancialMonthRange(cursor, firstDay)
            val s = computePeriodSummary(cursor, base)
            for (item in s.categoryBreakdown) {
                val cid = item.categoryId ?: continue
                priorTotals[cid] = Math.addExact(priorTotals[cid] ?: 0L, item.amountMinor)
            }
        }

        val anomalies = mutableListOf<SpendingAnomaly>()
        for (item in currentSummary.categoryBreakdown) {
            val cid = item.categoryId ?: continue
            val threeMonthSum = priorTotals[cid] ?: 0L
            if (threeMonthSum <= 0L) continue
            val avg = BigDecimal(threeMonthSum).divide(BigDecimal(3), 0, RoundingMode.HALF_EVEN).longValueExact()
            if (avg <= 0L) continue
            val diff = item.amountMinor - avg
            if (diff <= 0L) continue
            val increasePct = BigDecimal(diff).multiply(BigDecimal(100))
                .divide(BigDecimal(avg), 0, RoundingMode.HALF_EVEN)
                .toInt()
            if (increasePct >= 30) {
                anomalies.add(
                    SpendingAnomaly(
                        categoryId = cid,
                        categoryName = item.categoryName,
                        currentMinor = item.amountMinor,
                        threeMonthAvgMinor = avg,
                        increasePct = increasePct,
                    )
                )
            }
        }
        return anomalies.sortedByDescending { it.increasePct }
    }

    suspend fun computeUpcomingBills(
        referenceDate: LocalDate = DateFormatting.todayUtc(),
        horizonDays: Long = 14L,
    ): List<UpcomingBillItem> {
        val horizonEnd = referenceDate.plusDays(horizonDays)
        val items = mutableListOf<UpcomingBillItem>()

        val activeRules = db.recurringRuleDao().getAll().filter { it.isActive == 1 }
        for (rule in activeRules) {
            val due = DateFormatting.parseLocalDate(rule.nextDueDate)
            if (!due.isAfter(horizonEnd)) {
                val days = ChronoUnit.DAYS.between(referenceDate, due)
                items.add(
                    UpcomingBillItem(
                        id = rule.id,
                        title = rule.title,
                        amountMinor = rule.amountMinor,
                        currencyCode = rule.currencyCode,
                        dueDate = due,
                        daysUntilDue = days,
                        isCreditCard = false,
                        isInstallment = rule.debtId != null,
                    )
                )
            }
        }

        // Credit card payment due reminders
        val accounts = db.accountDao().getAll().filter { it.isArchived == 0 && it.type == AccountType.CREDIT_CARD.dbValue }
        val balances = db.accountDao().getAllBalances().associateBy { it.accountId }
        val ccDetails = db.accountDao().getAllCreditCardDetails().associateBy { it.accountId }
        for (acc in accounts) {
            val cc = ccDetails[acc.id] ?: continue
            val balance = balances[acc.id]?.currentBalanceMinor ?: acc.openingBalanceMinor
            if (balance >= 0L) continue // No debt owed on card
            val due = DateFormatting.nextOccurrenceOfDayOfMonth(referenceDate, cc.paymentDueDay)
            if (!due.isAfter(horizonEnd)) {
                val days = ChronoUnit.DAYS.between(referenceDate, due)
                items.add(
                    UpcomingBillItem(
                        id = "cc_${acc.id}",
                        title = "${acc.name} Payment",
                        amountMinor = kotlin.math.abs(balance),
                        currencyCode = acc.currencyCode,
                        dueDate = due,
                        daysUntilDue = days,
                        isCreditCard = true,
                        isInstallment = false,
                    )
                )
            }
        }

        return items.sortedBy { it.dueDate }
    }

    suspend fun buildFullSnapshot(referenceDate: LocalDate = DateFormatting.todayUtc()): AnalyticsSnapshot {
        val base = baseCurrency()
        val firstDay = firstDayOfMonth()
        val currentRange = DateFormatting.financialMonthRange(referenceDate, firstDay)

        val allActiveAccounts = db.accountDao().getAll().filter { it.isArchived == 0 }
        val balances = db.accountDao().getAllBalances().associateBy { it.accountId }
        val metadataMap = loadAssetMetadataMap()

        var accountsTotal = 0L
        var liquidCapital = 0L
        var assetLoansTotal = 0L
        val convertedBalances = LinkedHashMap<String, Long>()
        val convertedLoans = LinkedHashMap<String, Long>()

        for (acc in allActiveAccounts) {
            val bal = balances[acc.id]?.currentBalanceMinor ?: acc.openingBalanceMinor
            val converted = fxConverter.convert(bal, acc.currencyCode, base).convertedMinor
            convertedBalances[acc.id] = converted

            val accType = AccountType.fromDb(acc.type)
            val meta = metadataMap[acc.id]
            if (acc.includeInNetWorth == 1) {
                accountsTotal = Math.addExact(accountsTotal, converted)
                if (isLiquidAccount(accType, acc.currencyCode, meta)) {
                    liquidCapital = Math.addExact(liquidCapital, converted)
                }
                if ((accType == AccountType.REAL_ESTATE || accType == AccountType.VEHICLE) &&
                    meta?.hasLoan == true && meta.loanRemainingMinor > 0L
                ) {
                    val loanBase = fxConverter.convert(meta.loanRemainingMinor, acc.currencyCode, base).convertedMinor
                    convertedLoans[acc.id] = loanBase
                    assetLoansTotal = Math.addExact(assetLoansTotal, loanBase)
                }
            }
        }

        val activeDebts = db.debtDao().getAll().filter { it.status == DebtStatus.ACTIVE.dbValue }
        val debtBalances = db.debtDao().getAllBalances().associateBy { it.debtId }
        var debtsIOwe = 0L
        var debtsOwedToMe = 0L
        var installmentsRemaining = 0L
        var installmentsMonthlyLoad = 0L

        for (debt in activeDebts) {
            val rem = (debtBalances[debt.id]?.remainingMinor ?: debt.principalMinor).coerceAtLeast(0L)
            val remBase = fxConverter.convert(rem, debt.currencyCode, base).convertedMinor
            if (debt.direction == DebtDirection.I_OWE.dbValue) {
                debtsIOwe = Math.addExact(debtsIOwe, remBase)
                if (debt.kind == DebtKind.INSTALLMENT.dbValue) {
                    installmentsRemaining = Math.addExact(installmentsRemaining, remBase)
                    val monthly = debt.monthlyPaymentMinor ?: 0L
                    if (monthly > 0L) {
                        installmentsMonthlyLoad = Math.addExact(
                            installmentsMonthlyLoad,
                            fxConverter.convert(monthly, debt.currencyCode, base).convertedMinor,
                        )
                    }
                }
            } else {
                debtsOwedToMe = Math.addExact(debtsOwedToMe, remBase)
            }
        }

        val netWorth = Math.subtractExact(
            Math.subtractExact(Math.addExact(accountsTotal, debtsOwedToMe), debtsIOwe),
            assetLoansTotal,
        )
        val currentPeriod = computePeriodSummary(currentRange, base)
        val cashFlow = computeCashFlow6Months(referenceDate, base)
        val nwHistory = computeNetWorthHistory6Months(referenceDate, base)
        val budgets = computeBudgetsProgress(referenceDate)
        val anomalies = detectAnomalies(referenceDate, base)
        val upcoming = computeUpcomingBills(referenceDate, 14L)
        val inboxCount = db.transactionDao().countPendingReview()

        return AnalyticsSnapshot(
            baseCurrencyCode = base,
            firstDayOfMonth = firstDay,
            netWorthMinor = netWorth,
            accountsTotalMinor = accountsTotal,
            debtsIOweMinor = debtsIOwe,
            debtsOwedToMeMinor = debtsOwedToMe,
            installmentsTotalRemainingMinor = installmentsRemaining,
            installmentsMonthlyLoadMinor = installmentsMonthlyLoad,
            currentPeriod = currentPeriod,
            cashFlow6Months = cashFlow,
            netWorthHistory6Months = nwHistory,
            budgets = budgets,
            anomalies = anomalies,
            upcomingBills14Days = upcoming,
            pendingInboxCount = inboxCount,
            liquidCapitalMinor = liquidCapital,
            assetLoansMinor = assetLoansTotal,
            accountConvertedBalances = convertedBalances,
            accountLoanConverted = convertedLoans,
        )
    }

    suspend fun buildWidgetSnapshot(referenceDate: LocalDate = DateFormatting.todayUtc()): WidgetSnapshot {
        val snap = buildFullSnapshot(referenceDate)
        val isMasked = db.appSettingDao().getValue(AppSettingKeys.MASK_AMOUNTS)?.toBooleanStrictOrNull() ?: false
        val activeAccounts = db.accountDao().getAll().filter { it.isArchived == 0 }.take(3)
        val balances = db.accountDao().getAllBalances().associateBy { it.accountId }

        return WidgetSnapshot(
            netWorthMinor = snap.netWorthMinor,
            baseCurrencyCode = snap.baseCurrencyCode,
            monthIncomeMinor = snap.currentPeriod.incomeMinor,
            monthExpenseMinor = snap.currentPeriod.expenseMinor,
            pendingInboxCount = snap.pendingInboxCount,
            isMasked = isMasked,
            topAccounts = activeAccounts.map { acc ->
                WidgetAccountSummary(
                    id = acc.id,
                    name = acc.name,
                    bankProvider = acc.bankProvider,
                    balanceMinor = balances[acc.id]?.currentBalanceMinor ?: acc.openingBalanceMinor,
                    currencyCode = acc.currencyCode,
                )
            },
            upcomingBills = snap.upcomingBills14Days.take(3).map { bill ->
                WidgetUpcomingBill(
                    title = bill.title,
                    amountMinor = bill.amountMinor,
                    currencyCode = bill.currencyCode,
                    dueDate = DateFormatting.formatLocalDate(bill.dueDate),
                )
            },
            updatedAtIso = DateFormatting.nowUtcIso(),
        )
    }
}
