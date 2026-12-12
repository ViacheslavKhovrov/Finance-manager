package com.moneymanager.core

import com.moneymanager.core.ai.AiLanguage
import com.moneymanager.core.ai.ByokCloudAiProvider
import com.moneymanager.core.ai.DeterministicFinanceAiProvider
import com.moneymanager.core.ai.PrivacyScrubber
import com.moneymanager.core.domain.BudgetPeriodType
import com.moneymanager.core.domain.BudgetProgress
import com.moneymanager.core.domain.BudgetRecord
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateRange
import com.moneymanager.core.persistence.SystemCategoryIds
import com.moneymanager.core.services.AnalyticsSnapshot
import com.moneymanager.core.services.CategoryBreakdownItem
import com.moneymanager.core.services.PeriodFinancialSummary
import com.moneymanager.core.services.SpendingAnomaly
import com.moneymanager.core.services.UpcomingBillItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AiEngineTest {

    private fun sampleSnapshot(): AnalyticsSnapshot = AnalyticsSnapshot(
        baseCurrencyCode = CurrencyCode.KZT,
        firstDayOfMonth = 1,
        netWorthMinor = 1_250_000_00L,
        accountsTotalMinor = 1_650_000_00L,
        debtsIOweMinor = 500_000_00L,
        debtsOwedToMeMinor = 100_000_00L,
        installmentsTotalRemainingMinor = 450_000_00L,
        installmentsMonthlyLoadMinor = 50_000_00L,
        currentPeriod = PeriodFinancialSummary(
            range = DateRange(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 31)),
            baseCurrencyCode = CurrencyCode.KZT,
            incomeMinor = 850_000_00L,
            expenseMinor = 320_000_00L,
            netMinor = 530_000_00L,
            categoryBreakdown = listOf(
                CategoryBreakdownItem(SystemCategoryIds.GROCERIES, "Groceries", "#34C759", 120_000_00L, 38),
                CategoryBreakdownItem(SystemCategoryIds.DINING, "Dining & Cafes", "#FF9500", 80_000_00L, 25),
            ),
        ),
        cashFlow6Months = emptyList(),
        netWorthHistory6Months = emptyList(),
        budgets = listOf(
            BudgetProgress(
                budget = BudgetRecord("b1", "Dining", SystemCategoryIds.DINING, CurrencyCode.KZT, 70_000_00L, BudgetPeriodType.MONTHLY, "2026-05-01", createdAt = "", updatedAt = ""),
                effectiveLimitMinor = 70_000_00L,
                rolloverMinor = 0L,
                spentMinor = 80_000_00L,
                remainingMinor = -10_000_00L,
                spentPct = 114,
                pacePct = 50,
                isWarning = false,
                isExceeded = true,
                periodKey = "2026-05-01_2026-05-31",
            )
        ),
        anomalies = listOf(
            SpendingAnomaly(SystemCategoryIds.DINING, "Dining & Cafes", 80_000_00L, 45_000_00L, 78)
        ),
        upcomingBills14Days = listOf(
            UpcomingBillItem("r1", "Kaspi 0-0-12 MacBook", 50_000_00L, CurrencyCode.KZT, LocalDate.of(2026, 5, 18), 3, isCreditCard = false, isInstallment = true)
        ),
        pendingInboxCount = 1,
    )

    @Test
    fun privacyScrubberRemovesSensitiveFinancialPii() {
        val raw = "Card 4405 6301 2234 4821 (*4821) IIN 950412301234 phone +7 701 555 12 34 email user@example.kz IBAN KZ86125KZT5004100100"
        val scrubbed = PrivacyScrubber.scrub(raw)

        assertFalse(scrubbed.contains("4405"))
        assertFalse(scrubbed.contains("4821"))
        assertFalse(scrubbed.contains("950412301234"))
        assertFalse(scrubbed.contains("701"))
        assertFalse(scrubbed.contains("user@example.kz"))
        assertFalse(scrubbed.contains("KZ86125KZT5004100100"))
        assertTrue(scrubbed.contains("[IBAN]"))
        assertTrue(scrubbed.contains("[EMAIL]"))
        assertTrue(scrubbed.contains("[IIN_BIN]"))
    }

    @Test
    fun deterministicAiAnswersRuAndEnWithInlineCharts() = runTest {
        val ai = DeterministicFinanceAiProvider()
        val snap = sampleSnapshot()

        val ruSpend = ai.answer("Куда ушли деньги?", AiLanguage.RU, snap)
        assertTrue(ruSpend.text.contains("320 000 ₸"))
        assertNotNull(ruSpend.chart)
        assertTrue(ruSpend.isPrivateOnDevice)

        val enBills = ai.answer("What upcoming bills are due?", AiLanguage.EN, snap)
        assertTrue(enBills.text.contains("Kaspi 0-0-12 MacBook"))
        assertTrue(enBills.text.contains("50 000 ₸"))

        val ruInstallments = ai.answer("Какая нагрузка по рассрочкам?", AiLanguage.RU, snap)
        assertTrue(ruInstallments.text.contains("450 000 ₸"))
        assertTrue(ruInstallments.text.contains("50 000 ₸"))

        val enAnomalies = ai.answer("Where am I overspending?", AiLanguage.EN, snap)
        assertTrue(enAnomalies.text.contains("+78%"))
        assertNotNull(enAnomalies.chart)

        val insightsRu = ai.generateInsights(AiLanguage.RU, snap)
        assertTrue(insightsRu.any { it.id.startsWith("anomaly_") })
        assertTrue(insightsRu.any { it.id.startsWith("budget_") })
    }

    @Test
    fun deterministicAiAnswersMultipleSequentialFollowUpQuestions() = runTest {
        val ai = DeterministicFinanceAiProvider()
        val snap = sampleSnapshot()

        val q1 = ai.answer("Куда ушли деньги?", AiLanguage.RU, snap)
        val q2 = ai.answer("Сколько я заработал в этом месяце?", AiLanguage.RU, snap)
        val q3 = ai.answer("Сколько потрачено на Groceries?", AiLanguage.RU, snap)
        val q4 = ai.answer("Привет, что ты умеешь?", AiLanguage.RU, snap)

        assertTrue(q1.text.contains("320 000 ₸"))
        assertTrue(q2.text.contains("850 000 ₸"))
        assertTrue(q2.text.contains("62%"))
        assertTrue(q3.text.contains("120 000 ₸"))
        assertTrue(q3.text.contains("38%"))
        assertTrue(q4.text.contains("1 250 000 ₸"))
        assertTrue(q1.text != q2.text && q2.text != q3.text && q3.text != q4.text)
    }

    @Test
    fun byokEndpointUrlValidatorEnforcesHttpsOrLocalhostOnly() {
        assertTrue(ByokCloudAiProvider.isValidEndpointUrl("https://api.anthropic.com/v1/messages"))
        assertTrue(ByokCloudAiProvider.isValidEndpointUrl("https://api.openai.com/v1/chat/completions"))
        assertTrue(ByokCloudAiProvider.isValidEndpointUrl("http://localhost:11434/v1/chat/completions"))
        assertTrue(ByokCloudAiProvider.isValidEndpointUrl("http://127.0.0.1:8080/v1/chat/completions"))

        assertFalse(ByokCloudAiProvider.isValidEndpointUrl("http://api.openai.com/v1/chat/completions"))
        assertFalse(ByokCloudAiProvider.isValidEndpointUrl("http://192.168.1.10/v1/chat"))
        assertFalse(ByokCloudAiProvider.isValidEndpointUrl("file:///etc/passwd"))
        assertFalse(ByokCloudAiProvider.isValidEndpointUrl("not a url"))
    }
}
