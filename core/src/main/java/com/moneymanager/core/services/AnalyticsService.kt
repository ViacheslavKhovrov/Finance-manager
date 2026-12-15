package com.moneymanager.core.services

import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.BudgetPeriodType
import com.moneymanager.core.domain.BudgetProgress
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.DateRange
import com.moneymanager.core.domain.DebtDirection
import com.moneymanager.core.domain.DebtKind
import com.moneymanager.core.domain.DebtStatus
import com.moneymanager.core.domain.SpendingPeriodMode
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.WidgetAccountSummary
import com.moneymanager.core.persistence.WidgetSnapshot
import com.moneymanager.core.persistence.WidgetUpcomingBill
import com.moneymanager.core.persistence.toDomain
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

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
)

data class NetWorthPoint(
    val label: String,
    val date: LocalDate,
    val netWorthMinor: Long,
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
    suspend fun baseCurrency(): String {
        return db.appSettingDao().getValue(AppSettingKeys.BASE_CURRENCY) ?: CurrencyCode.KZT
    }

    suspend fun firstDayOfMonth(): Int {
        return db.appSettingDao().getValue(AppSettingKeys.FIRST_DAY_OF_MONTH)
            ?.toIntOrNull()?.coerceIn(1, 28) ?: 1
    }

    suspend fun computeNetWorth(baseCurrencyCode: String? = null): Long {
        val base = baseCurrencyCode ?: baseCurrency()
        val accounts = db.accountDao().getAll().filter { it.isArchived == 0 && it.includeInNetWorth == 1 }
        val balances = db.accountDao().getAllBalances().associateBy { it.accountId }

        var total = 0L
        for (acc in accounts) {
            val bal = balances[acc.id]?.currentBalanceMinor ?: acc.openingBalanceMinor
            val converted = fxConverter.convert(bal, acc.currencyCode, base).convertedMinor
            total = Math.addExact(total, converted)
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
    ): List<MonthlyCashFlowPoint> {
        val base = baseCurrencyCode ?: baseCurrency()
        val firstDay = firstDayOfMonth()
        val currentRange = DateFormatting.financialMonthRange(referenceDate, firstDay)
        val ranges = mutableListOf<DateRange>()
        var cursor = currentRange
        repeat(6) {
            ranges.add(0, cursor)
            cursor = DateFormatting.previousFinancialMonthRange(cursor, firstDay)
        }
        return ranges.map { range ->
            val summary = computePeriodSummary(range, base)
            val label = range.startDate.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }
            MonthlyCashFlowPoint(
                label = label,
                startDate = range.startDate,
                incomeMinor = summary.incomeMinor,
                expenseMinor = summary.expenseMinor,
            )
        }
    }

    suspend fun computeNetWorthHistory6Months(
        referenceDate: LocalDate = DateFormatting.todayUtc(),
        baseCurrencyCode: String? = null,
    ): List<NetWorthPoint> {
        val base = baseCurrencyCode ?: baseCurrency()
        val currentNw = computeNetWorth(base)
        val cashFlows = computeCashFlow6Months(referenceDate, base)
        // Walk backwards from current net worth using monthly net cash flows
        val points = MutableList(cashFlows.size) { index ->
            NetWorthPoint(cashFlows[index].label, cashFlows[index].startDate, currentNw)
        }
        var runningNw = currentNw
        for (i in cashFlows.lastIndex downTo 0) {
            points[i] = NetWorthPoint(cashFlows[i].label, cashFlows[i].startDate, runningNw)
            val netDelta = Math.subtractExact(cashFlows[i].incomeMinor, cashFlows[i].expenseMinor)
            runningNw = Math.subtractExact(runningNw, netDelta)
        }
        return points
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

        val accounts = db.accountDao().getAll().filter { it.isArchived == 0 && it.includeInNetWorth == 1 }
        val balances = db.accountDao().getAllBalances().associateBy { it.accountId }
        var accountsTotal = 0L
        for (acc in accounts) {
            val bal = balances[acc.id]?.currentBalanceMinor ?: acc.openingBalanceMinor
            accountsTotal = Math.addExact(accountsTotal, fxConverter.convert(bal, acc.currencyCode, base).convertedMinor)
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

        val netWorth = Math.subtractExact(Math.addExact(accountsTotal, debtsOwedToMe), debtsIOwe)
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
