package com.moneymanager.core.ai

import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.services.AnalyticsSnapshot
import com.moneymanager.core.services.CategoryBreakdownItem
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Tier 1 Offline Financial AI Engine.
 * Works 100% locally with zero network requests, answers RU & EN questions strictly using
 * deterministic AnalyticsSnapshot figures, and attaches native mini-charts.
 */
class DeterministicFinanceAiProvider : FinanceAiProvider {
    override val providerId: String = "deterministic"
    override val displayName: String = "On-Device Insights"

    override suspend fun isAvailable(): Boolean = true

    override suspend fun answer(
        question: String,
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
    ): AiResponse {
        val q = question.lowercase().trim()
        val label = if (language == AiLanguage.RU) "Локальный анализ" else "On-Device AI"

        val matchedCategory = findMentionedCategory(q, snapshot)

        return when {
            matchesAny(q, listOf("рассроч", "долг", "кредит", "займ", "installment", "debt", "loan", "kaspi red", "0-0-12")) ->
                answerInstallmentsAndDebts(language, snapshot, label)

            matchesAny(q, listOf("спишет", "предстоящ", "подписк", "регулярн", "платеж", "платёж", "к оплате", "upcoming", "bill", "due", "subscription", "recurring")) ->
                answerUpcomingBills(language, snapshot, label)

            matchesAny(q, listOf("переплач", "аномал", "вырос", "бюджет", "лимит", "перерасход", "overspend", "anomal", "budget", "spike", "limit")) ->
                answerAnomaliesAndBudgets(language, snapshot, label)

            matchesAny(q, listOf("доход", "заработ", "зарплат", "поступлен", "прибыл", "сальдо", "сбереж", "отлож", "накоп", "сэконом", "экономи", "совет", "income", "earn", "salary", "cash flow", "cashflow", "saving", "save", "tip", "advice")) ->
                answerIncomeAndCashFlow(language, snapshot, label)

            matchesAny(q, listOf("капитал", "баланс", "счёт", "счет", "кошел", "карт", "net worth", "wealth", "balance", "account", "актив", "сколько у меня", "сколько денег")) ->
                answerNetWorth(language, snapshot, label)

            matchedCategory != null ->
                answerSpecificCategory(language, snapshot, matchedCategory, label)

            matchesAny(q, listOf("трат", "расход", "потрат", "ушли", "категор", "spend", "expense", "money go", "where did", "category")) ->
                answerSpendingBreakdown(language, snapshot, label)

            else -> answerGeneralSummary(language, snapshot, label)
        }
    }

    override suspend fun generateInsights(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
    ): List<AiInsightItem> {
        val insights = mutableListOf<AiInsightItem>()
        val base = snapshot.baseCurrencyCode

        // 1. Anomalies (+30% vs 3-month average)
        snapshot.anomalies.take(2).forEach { anomaly ->
            val currentFmt = MoneyFormatting.format(anomaly.currentMinor, base, stripZeroDecimals = true)
            val avgFmt = MoneyFormatting.format(anomaly.threeMonthAvgMinor, base, stripZeroDecimals = true)
            insights.add(
                AiInsightItem(
                    id = "anomaly_${anomaly.categoryId}",
                    title = if (language == AiLanguage.RU) {
                        "Рост в «${anomaly.categoryName}»"
                    } else {
                        "Spike in ${anomaly.categoryName}"
                    },
                    body = if (language == AiLanguage.RU) {
                        "Траты $currentFmt на +${anomaly.increasePct}% выше среднего за 3 мес. ($avgFmt)."
                    } else {
                        "Spending of $currentFmt is +${anomaly.increasePct}% above your 3-month average ($avgFmt)."
                    },
                    severity = InsightSeverity.WARNING,
                    metricBadge = "+${anomaly.increasePct}%",
                )
            )
        }

        // 2. Budget alerts
        snapshot.budgets.filter { it.isExceeded || it.isWarning }.take(2).forEach { bp ->
            val remFmt = MoneyFormatting.format(kotlin.math.abs(bp.remainingMinor), bp.budget.currencyCode, stripZeroDecimals = true)
            insights.add(
                AiInsightItem(
                    id = "budget_${bp.budget.id}",
                    title = if (language == AiLanguage.RU) {
                        if (bp.isExceeded) "Превышен бюджет «${bp.budget.name}»" else "Бюджет «${bp.budget.name}» почти исчерпан"
                    } else {
                        if (bp.isExceeded) "${bp.budget.name} budget exceeded" else "${bp.budget.name} nearing limit"
                    },
                    body = if (language == AiLanguage.RU) {
                        if (bp.isExceeded) "Перерасход $remFmt (${bp.spentPct}% от лимита)." else "Израсходовано ${bp.spentPct}%, остаток $remFmt."
                    } else {
                        if (bp.isExceeded) "Over limit by $remFmt (${bp.spentPct}% spent)." else "${bp.spentPct}% used with $remFmt remaining."
                    },
                    severity = InsightSeverity.WARNING,
                    metricBadge = "${bp.spentPct}%",
                )
            )
        }

        // 3. Savings rate / Cash flow summary
        if (snapshot.currentPeriod.incomeMinor > 0L) {
            val net = snapshot.currentPeriod.netMinor
            val savingsPct = BigDecimal(net).multiply(BigDecimal(100))
                .divide(BigDecimal(snapshot.currentPeriod.incomeMinor), 0, RoundingMode.HALF_EVEN)
                .toInt()
            val netFmt = MoneyFormatting.format(net, base, showPlusSign = true, stripZeroDecimals = true)
            insights.add(
                AiInsightItem(
                    id = "cashflow_summary",
                    title = if (language == AiLanguage.RU) "Баланс месяца" else "Monthly Cash Flow",
                    body = if (language == AiLanguage.RU) {
                        "Сальдо за период: $netFmt (норма сбережений $savingsPct%)."
                    } else {
                        "Net cash flow this period: $netFmt ($savingsPct% savings rate)."
                    },
                    severity = if (net >= 0L) InsightSeverity.POSITIVE else InsightSeverity.WARNING,
                    metricBadge = "$savingsPct%",
                )
            )
        }

        // 4. Upcoming bills reminder
        if (snapshot.upcomingBills14Days.isNotEmpty()) {
            val next = snapshot.upcomingBills14Days.first()
            val amtFmt = MoneyFormatting.format(next.amountMinor, next.currencyCode, stripZeroDecimals = true)
            insights.add(
                AiInsightItem(
                    id = "upcoming_next",
                    title = if (language == AiLanguage.RU) "Ближайшее списание" else "Next Upcoming Bill",
                    body = if (language == AiLanguage.RU) {
                        "${next.title}: $amtFmt (${DateFormatting.formatLocalDate(next.dueDate)}). Всего за 14 дней: ${snapshot.upcomingBills14Days.size}."
                    } else {
                        "${next.title}: $amtFmt on ${DateFormatting.formatLocalDate(next.dueDate)} (${snapshot.upcomingBills14Days.size} bills in next 14 days)."
                    },
                    severity = InsightSeverity.INFO,
                    metricBadge = "${snapshot.upcomingBills14Days.size}",
                )
            )
        }

        if (insights.isEmpty()) {
            insights.add(
                AiInsightItem(
                    id = "getting_started",
                    title = if (language == AiLanguage.RU) "Финансы под контролем" else "Finances On Track",
                    body = if (language == AiLanguage.RU) {
                        "Добавьте операции или импортируйте выписку Kaspi / Freedom / Halyk, чтобы увидеть тренды и аномалии."
                    } else {
                        "Add transactions or import a Kaspi / Freedom / Halyk statement to unlock spending trends and anomaly alerts."
                    },
                    severity = InsightSeverity.INFO,
                )
            )
        }

        return insights
    }

    private fun answerSpendingBreakdown(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
        label: String,
    ): AiResponse {
        val base = snapshot.baseCurrencyCode
        val totalFmt = MoneyFormatting.format(snapshot.currentPeriod.expenseMinor, base, stripZeroDecimals = true)
        val top = snapshot.currentPeriod.categoryBreakdown.take(5)

        val text = if (top.isEmpty()) {
            if (language == AiLanguage.RU) {
                "За текущий финансовый месяц пока нет учтённых расходов."
            } else {
                "There are no recorded expenses in the current financial month yet."
            }
        } else {
            val header = if (language == AiLanguage.RU) {
                "За текущий период вы потратили $totalFmt. Главные категории:"
            } else {
                "You spent $totalFmt in the current period. Top categories:"
            }
            val lines = top.joinToString("\n") { item ->
                val amt = MoneyFormatting.format(item.amountMinor, base, stripZeroDecimals = true)
                "• ${item.categoryName}: $amt (${item.sharePct}%)"
            }
            "$header\n$lines"
        }

        val chart = if (top.isNotEmpty()) {
            AiMiniChart(
                title = if (language == AiLanguage.RU) "Расходы по категориям" else "Spending by Category",
                currencyCode = base,
                bars = top.map { AiChartBar(it.categoryName, it.amountMinor, it.sharePct, it.colorHex) },
            )
        } else null

        return AiResponse(text = text, chart = chart, providerLabel = label, isPrivateOnDevice = true)
    }

    private fun answerUpcomingBills(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
        label: String,
    ): AiResponse {
        val bills = snapshot.upcomingBills14Days
        if (bills.isEmpty()) {
            val text = if (language == AiLanguage.RU) {
                "На ближайшие 14 дней запланированных подписок, рассрочек и платежей по кредиткам нет."
            } else {
                "You have no scheduled subscriptions, installments, or credit card payments due in the next 14 days."
            }
            return AiResponse(text = text, providerLabel = label, isPrivateOnDevice = true)
        }

        val header = if (language == AiLanguage.RU) {
            "Предстоящие списания за ближайшие 14 дней (${bills.size}):"
        } else {
            "Upcoming bills over the next 14 days (${bills.size}):"
        }
        val lines = bills.take(6).joinToString("\n") { bill ->
            val amt = MoneyFormatting.format(bill.amountMinor, bill.currencyCode, stripZeroDecimals = true)
            "• ${bill.title}: $amt (${DateFormatting.formatLocalDate(bill.dueDate)})"
        }
        val totalSameCur = bills.filter { it.currencyCode == snapshot.baseCurrencyCode }
            .fold(0L) { acc, item -> Math.addExact(acc, item.amountMinor) }
        val footer = if (totalSameCur > 0L) {
            val totalFmt = MoneyFormatting.format(totalSameCur, snapshot.baseCurrencyCode, stripZeroDecimals = true)
            if (language == AiLanguage.RU) "\nИтого в ${snapshot.baseCurrencyCode}: $totalFmt" else "\nTotal in ${snapshot.baseCurrencyCode}: $totalFmt"
        } else ""

        return AiResponse(text = "$header\n$lines$footer", providerLabel = label, isPrivateOnDevice = true)
    }

    private fun answerInstallmentsAndDebts(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
        label: String,
    ): AiResponse {
        val base = snapshot.baseCurrencyCode
        val instRemFmt = MoneyFormatting.format(snapshot.installmentsTotalRemainingMinor, base, stripZeroDecimals = true)
        val instMonthlyFmt = MoneyFormatting.format(snapshot.installmentsMonthlyLoadMinor, base, stripZeroDecimals = true)
        val iOweFmt = MoneyFormatting.format(snapshot.debtsIOweMinor, base, stripZeroDecimals = true)
        val owedFmt = MoneyFormatting.format(snapshot.debtsOwedToMeMinor, base, stripZeroDecimals = true)

        val loadPct = if (snapshot.currentPeriod.incomeMinor > 0L && snapshot.installmentsMonthlyLoadMinor > 0L) {
            BigDecimal(snapshot.installmentsMonthlyLoadMinor).multiply(BigDecimal(100))
                .divide(BigDecimal(snapshot.currentPeriod.incomeMinor), 0, RoundingMode.HALF_EVEN)
                .toInt()
        } else 0

        val text = if (language == AiLanguage.RU) {
            buildString {
                appendLine("Нагрузка по рассрочкам и долгам:")
                appendLine("• Остаток по рассрочкам: $instRemFmt")
                appendLine("• Ежемесячный платёж по рассрочкам: $instMonthlyFmt" + if (loadPct > 0) " ($loadPct% от дохода)" else "")
                appendLine("• Всего я должен: $iOweFmt")
                append("• Мне должны: $owedFmt")
            }
        } else {
            buildString {
                appendLine("Installments & Debt Overview:")
                appendLine("• Remaining installments: $instRemFmt")
                appendLine("• Monthly installment load: $instMonthlyFmt" + if (loadPct > 0) " ($loadPct% of income)" else "")
                appendLine("• Total I owe: $iOweFmt")
                append("• Owed to me: $owedFmt")
            }
        }
        return AiResponse(text = text, providerLabel = label, isPrivateOnDevice = true)
    }

    private fun answerAnomaliesAndBudgets(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
        label: String,
    ): AiResponse {
        val base = snapshot.baseCurrencyCode
        val parts = mutableListOf<String>()

        if (snapshot.anomalies.isNotEmpty()) {
            val header = if (language == AiLanguage.RU) {
                "Категории с ростом выше +30% к среднему за 3 месяца:"
            } else {
                "Categories up +30% or more vs your 3-month average:"
            }
            val lines = snapshot.anomalies.joinToString("\n") { a ->
                val cur = MoneyFormatting.format(a.currentMinor, base, stripZeroDecimals = true)
                val avg = MoneyFormatting.format(a.threeMonthAvgMinor, base, stripZeroDecimals = true)
                "• ${a.categoryName}: $cur (+${a.increasePct}% vs $avg)"
            }
            parts.add("$header\n$lines")
        }

        val riskyBudgets = snapshot.budgets.filter { it.isWarning || it.isExceeded }
        if (riskyBudgets.isNotEmpty()) {
            val header = if (language == AiLanguage.RU) "Бюджеты под риском:" else "Budgets needing attention:"
            val lines = riskyBudgets.joinToString("\n") { bp ->
                "• ${bp.budget.name}: ${bp.spentPct}% (темп месяца ${bp.pacePct}%)"
            }
            parts.add("$header\n$lines")
        }

        val text = if (parts.isEmpty()) {
            if (language == AiLanguage.RU) {
                "Аномальных переплат (+30% к среднему) и превышений бюджета в этом месяце не обнаружено."
            } else {
                "No spending spikes (+30% vs 3-month average) or exceeded budgets detected this month."
            }
        } else {
            parts.joinToString("\n\n")
        }

        val chart = if (snapshot.anomalies.isNotEmpty()) {
            AiMiniChart(
                title = if (language == AiLanguage.RU) "Аномалии расходов" else "Spending Spikes",
                currencyCode = base,
                bars = snapshot.anomalies.take(4).map { a ->
                    AiChartBar(a.categoryName, a.currentMinor, a.increasePct.coerceAtMost(100), "#FF3B30")
                },
            )
        } else null

        return AiResponse(text = text, chart = chart, providerLabel = label, isPrivateOnDevice = true)
    }

    private fun answerNetWorth(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
        label: String,
    ): AiResponse {
        val base = snapshot.baseCurrencyCode
        val nw = MoneyFormatting.format(snapshot.netWorthMinor, base, stripZeroDecimals = true)
        val accs = MoneyFormatting.format(snapshot.accountsTotalMinor, base, stripZeroDecimals = true)
        val owed = MoneyFormatting.format(snapshot.debtsOwedToMeMinor, base, stripZeroDecimals = true)
        val owe = MoneyFormatting.format(snapshot.debtsIOweMinor, base, stripZeroDecimals = true)

        val text = if (language == AiLanguage.RU) {
            "Чистый капитал (Net Worth): $nw\n• На счетах: $accs\n• Мне должны: +$owed\n• Долги и рассрочки: −$owe"
        } else {
            "Net Worth: $nw\n• Accounts total: $accs\n• Owed to me: +$owed\n• Debts & installments: −$owe"
        }
        return AiResponse(text = text, providerLabel = label, isPrivateOnDevice = true)
    }

    private fun answerIncomeAndCashFlow(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
        label: String,
    ): AiResponse {
        val base = snapshot.baseCurrencyCode
        val incomeFmt = MoneyFormatting.format(snapshot.currentPeriod.incomeMinor, base, stripZeroDecimals = true)
        val expenseFmt = MoneyFormatting.format(snapshot.currentPeriod.expenseMinor, base, stripZeroDecimals = true)
        val netFmt = MoneyFormatting.format(snapshot.currentPeriod.netMinor, base, showPlusSign = true, stripZeroDecimals = true)
        val savingsPct = if (snapshot.currentPeriod.incomeMinor > 0L) {
            BigDecimal(snapshot.currentPeriod.netMinor).multiply(BigDecimal(100))
                .divide(BigDecimal(snapshot.currentPeriod.incomeMinor), 0, RoundingMode.HALF_EVEN)
                .toInt()
        } else 0

        val topCat = snapshot.currentPeriod.categoryBreakdown.firstOrNull()
        val tipLine = if (topCat != null) {
            val topAmt = MoneyFormatting.format(topCat.amountMinor, base, stripZeroDecimals = true)
            if (language == AiLanguage.RU) {
                "• Главная статья расходов: ${topCat.categoryName} ($topAmt, ${topCat.sharePct}%)"
            } else {
                "• Largest expense category: ${topCat.categoryName} ($topAmt, ${topCat.sharePct}%)"
            }
        } else ""

        val text = if (language == AiLanguage.RU) {
            buildString {
                appendLine("Доходы и сбережения за текущий период:")
                appendLine("• Доходы: $incomeFmt")
                appendLine("• Расходы: $expenseFmt")
                append("• Сальдо: $netFmt")
                if (snapshot.currentPeriod.incomeMinor > 0L) {
                    append(" (норма сбережений $savingsPct%)")
                }
                if (tipLine.isNotEmpty()) {
                    appendLine()
                    append(tipLine)
                }
            }
        } else {
            buildString {
                appendLine("Income & Cash Flow for the current period:")
                appendLine("• Income: $incomeFmt")
                appendLine("• Expenses: $expenseFmt")
                append("• Net: $netFmt")
                if (snapshot.currentPeriod.incomeMinor > 0L) {
                    append(" ($savingsPct% savings rate)")
                }
                if (tipLine.isNotEmpty()) {
                    appendLine()
                    append(tipLine)
                }
            }
        }
        return AiResponse(text = text, providerLabel = label, isPrivateOnDevice = true)
    }

    private fun answerSpecificCategory(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
        item: CategoryBreakdownItem,
        label: String,
    ): AiResponse {
        val base = snapshot.baseCurrencyCode
        val amtFmt = MoneyFormatting.format(item.amountMinor, base, stripZeroDecimals = true)
        val totalFmt = MoneyFormatting.format(snapshot.currentPeriod.expenseMinor, base, stripZeroDecimals = true)
        val matchingBudget = snapshot.budgets.firstOrNull { it.budget.categoryId == item.categoryId }

        val text = if (language == AiLanguage.RU) {
            buildString {
                append("В категории «${item.categoryName}» за этот период потрачено $amtFmt — это ${item.sharePct}% от всех расходов ($totalFmt).")
                if (matchingBudget != null) {
                    val limitFmt = MoneyFormatting.format(matchingBudget.effectiveLimitMinor, matchingBudget.budget.currencyCode, stripZeroDecimals = true)
                    append("\nБюджет: ${matchingBudget.spentPct}% от лимита $limitFmt.")
                }
            }
        } else {
            buildString {
                append("You spent $amtFmt on ${item.categoryName} this period — ${item.sharePct}% of total expenses ($totalFmt).")
                if (matchingBudget != null) {
                    val limitFmt = MoneyFormatting.format(matchingBudget.effectiveLimitMinor, matchingBudget.budget.currencyCode, stripZeroDecimals = true)
                    append("\nBudget: ${matchingBudget.spentPct}% of $limitFmt limit.")
                }
            }
        }
        val chart = AiMiniChart(
            title = item.categoryName,
            currencyCode = base,
            bars = listOf(AiChartBar(item.categoryName, item.amountMinor, item.sharePct, item.colorHex)),
        )
        return AiResponse(text = text, chart = chart, providerLabel = label, isPrivateOnDevice = true)
    }

    private fun answerGeneralSummary(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
        label: String,
    ): AiResponse {
        val base = snapshot.baseCurrencyCode
        val nw = MoneyFormatting.format(snapshot.netWorthMinor, base, stripZeroDecimals = true)
        val inc = MoneyFormatting.format(snapshot.currentPeriod.incomeMinor, base, stripZeroDecimals = true)
        val exp = MoneyFormatting.format(snapshot.currentPeriod.expenseMinor, base, stripZeroDecimals = true)
        val billsCount = snapshot.upcomingBills14Days.size

        val text = if (language == AiLanguage.RU) {
            buildString {
                appendLine("Краткая сводка по вашим финансам:")
                appendLine("• Чистый капитал: $nw")
                appendLine("• Доходы за период: $inc")
                appendLine("• Расходы за период: $exp")
                appendLine("• Списаний в ближайшие 14 дней: $billsCount")
                append("Спросите меня про расходы по категориям, доходы, баланс счетов, бюджеты, рассрочки или предстоящие списания.")
            }
        } else {
            buildString {
                appendLine("Quick overview of your finances:")
                appendLine("• Net Worth: $nw")
                appendLine("• Period Income: $inc")
                appendLine("• Period Expenses: $exp")
                appendLine("• Bills due in next 14 days: $billsCount")
                append("Ask me about category spending, income & savings, account balances, budgets, installments, or upcoming bills.")
            }
        }
        return AiResponse(text = text, providerLabel = label, isPrivateOnDevice = true)
    }

    private fun findMentionedCategory(
        normalizedQuestion: String,
        snapshot: AnalyticsSnapshot,
    ): CategoryBreakdownItem? {
        return snapshot.currentPeriod.categoryBreakdown.firstOrNull { item ->
            val name = item.categoryName.lowercase().trim()
            if (name.length >= 3 && normalizedQuestion.contains(name)) return@firstOrNull true
            name.split(" ", "&", "/", "-").any { token ->
                token.length >= 4 && normalizedQuestion.contains(token)
            }
        }
    }

    private fun matchesAny(text: String, keywords: List<String>): Boolean =
        keywords.any { text.contains(it) }
}
