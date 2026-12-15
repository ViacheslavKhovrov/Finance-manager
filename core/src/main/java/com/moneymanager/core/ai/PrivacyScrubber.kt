package com.moneymanager.core.ai

import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.services.AnalyticsSnapshot

/**
 * Strips all personally identifiable & sensitive financial tokens before any optional cloud AI
 * request leaves the device:
 * - 13..19 digit card numbers (spaced, dashed, or contiguous)
 * - Masked card numbers (`*1234`, `XXXX 4821`)
 * - 12-digit Kazakhstan IIN / BIN numbers
 * - Phone numbers (`+7...`, `8 7...`, international formats)
 * - Email addresses
 * - IBAN account numbers (`KZ...`)
 *
 * Cloud prompts are strictly aggregate-only (category totals, budget percentages, upcoming bill
 * titles) and NEVER include transaction notes or raw bank logs.
 */
object PrivacyScrubber {
    private val ibanRegex = Regex("""\b[A-Z]{2}\d{2}[A-Z0-9]{11,30}\b""", RegexOption.IGNORE_CASE)
    private val cardNumberRegex = Regex("""\b(?:\d[ -]?){13,19}\b""")
    private val maskedCardRegex = Regex("""(?:\*{1,4}|[xX]{4})\s*[-]?\s*\d{4}\b""")
    private val emailRegex = Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""")
    private val phoneRegex = Regex("""(?:\+?\d[\d\s\-()]{8,15}\d)""")
    private val kzIinBinRegex = Regex("""(?<!\d)\d{12}(?!\d)""")

    fun scrub(input: String): String {
        var result = input
        result = ibanRegex.replace(result, "[IBAN]")
        result = emailRegex.replace(result, "[EMAIL]")
        result = maskedCardRegex.replace(result, "[CARD]")
        result = cardNumberRegex.replace(result, "[CARD_NUMBER]")
        result = kzIinBinRegex.replace(result, "[IIN_BIN]")
        result = phoneRegex.replace(result, "[PHONE]")
        return result
    }

    /**
     * Builds a strictly scrubbed, aggregate-only financial summary for optional cloud AI providers.
     * Never includes raw merchant logs, personal notes, account numbers, or card identifiers.
     */
    fun buildAggregateContext(
        snapshot: AnalyticsSnapshot,
        categories: List<com.moneymanager.core.domain.CategoryRecord> = emptyList(),
    ): String {
        val base = snapshot.baseCurrencyCode
        val sb = StringBuilder()
        sb.appendLine("Currency: $base")
        sb.appendLine("Period: ${DateFormatting.formatLocalDate(snapshot.currentPeriod.range.startDate)} to ${DateFormatting.formatLocalDate(snapshot.currentPeriod.range.endDate)}")
        sb.appendLine("Net Worth: ${MoneyFormatting.format(snapshot.netWorthMinor, base, stripZeroDecimals = true)}")
        sb.appendLine("Period Income: ${MoneyFormatting.format(snapshot.currentPeriod.incomeMinor, base, stripZeroDecimals = true)}")
        sb.appendLine("Period Expense: ${MoneyFormatting.format(snapshot.currentPeriod.expenseMinor, base, stripZeroDecimals = true)}")
        sb.appendLine("Period Net: ${MoneyFormatting.format(snapshot.currentPeriod.netMinor, base, stripZeroDecimals = true)}")
        sb.appendLine("Active Installments Remaining: ${MoneyFormatting.format(snapshot.installmentsTotalRemainingMinor, base, stripZeroDecimals = true)}")
        sb.appendLine("Installments Monthly Load: ${MoneyFormatting.format(snapshot.installmentsMonthlyLoadMinor, base, stripZeroDecimals = true)}")

        if (snapshot.currentPeriod.categoryBreakdown.isNotEmpty()) {
            sb.appendLine("Top Expense Categories (current period):")
            snapshot.currentPeriod.categoryBreakdown.take(10).forEach { cat ->
                val idTag = cat.categoryId?.let { " [id=$it]" } ?: ""
                sb.appendLine("- ${scrub(cat.categoryName)}$idTag: ${MoneyFormatting.format(cat.amountMinor, base, stripZeroDecimals = true)} (${cat.sharePct}%)")
            }
        }

        val expenseCategories = categories.filter { it.kind == com.moneymanager.core.domain.CategoryKind.EXPENSE }
        if (expenseCategories.isNotEmpty()) {
            sb.appendLine("Available Expense Categories for Budgets (use exact id):")
            expenseCategories.take(25).forEach { cat ->
                sb.appendLine("- id=${cat.id} | name=${scrub(cat.name)}")
            }
        }

        if (snapshot.budgets.isNotEmpty()) {
            sb.appendLine("Existing Budgets:")
            snapshot.budgets.forEach { bp ->
                val limitFmt = MoneyFormatting.format(bp.effectiveLimitMinor, bp.budget.currencyCode, stripZeroDecimals = true)
                val catTag = bp.budget.categoryId?.let { " [categoryId=$it]" } ?: " [all categories]"
                sb.appendLine("- ${scrub(bp.budget.name)}$catTag: limit $limitFmt, ${bp.spentPct}% used (pace ${bp.pacePct}%)")
            }
        }

        if (snapshot.anomalies.isNotEmpty()) {
            sb.appendLine("Spending Spikes (+30% vs 3-mo avg):")
            snapshot.anomalies.forEach { a ->
                sb.appendLine("- ${scrub(a.categoryName)} [id=${a.categoryId}]: +${a.increasePct}% (current ${MoneyFormatting.format(a.currentMinor, base, stripZeroDecimals = true)}, 3-mo avg ${MoneyFormatting.format(a.threeMonthAvgMinor, base, stripZeroDecimals = true)})")
            }
        }

        if (snapshot.cashFlow6Months.isNotEmpty()) {
            sb.appendLine("Recent Cash Flow History:")
            snapshot.cashFlow6Months.forEach { pt ->
                sb.appendLine("- ${pt.label}: income ${MoneyFormatting.format(pt.incomeMinor, base, stripZeroDecimals = true)}, expense ${MoneyFormatting.format(pt.expenseMinor, base, stripZeroDecimals = true)}, net ${MoneyFormatting.format(pt.netMinor, base, showPlusSign = true, stripZeroDecimals = true)}")
            }
        }

        if (snapshot.upcomingBills14Days.isNotEmpty()) {
            sb.appendLine("Upcoming Bills (14 days):")
            snapshot.upcomingBills14Days.take(6).forEach { bill ->
                val safeTitle = scrub(bill.title)
                sb.appendLine("- $safeTitle: ${MoneyFormatting.format(bill.amountMinor, bill.currencyCode, stripZeroDecimals = true)} on ${DateFormatting.formatLocalDate(bill.dueDate)}")
            }
        }

        return scrub(sb.toString()).trim()
    }
}
