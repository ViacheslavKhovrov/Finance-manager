package com.moneymanager.core

import com.moneymanager.core.ai.AiActionParser
import com.moneymanager.core.ai.AiChartBar
import com.moneymanager.core.ai.AiMiniChart
import com.moneymanager.core.ai.SavedAiReport
import com.moneymanager.core.domain.CategoryKind
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.CurrencyCode
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class AiReportAndBudgetActionsTest {

    private val sampleCategories = listOf(
        CategoryRecord(
            id = "cat_groceries",
            name = "Продукты",
            kind = CategoryKind.EXPENSE,
            iconName = "shopping_cart",
            colorHex = "#34C759",
            sortOrder = 1,
            createdAt = "2026-01-01T00:00:00Z",
        ),
        CategoryRecord(
            id = "cat_dining",
            name = "Кафе и рестораны",
            kind = CategoryKind.EXPENSE,
            iconName = "restaurant",
            colorHex = "#FF9500",
            sortOrder = 2,
            createdAt = "2026-01-01T00:00:00Z",
        ),
        CategoryRecord(
            id = "cat_transport",
            name = "Транспорт",
            kind = CategoryKind.EXPENSE,
            iconName = "directions_car",
            colorHex = "#0A84FF",
            sortOrder = 3,
            createdAt = "2026-01-01T00:00:00Z",
        ),
        CategoryRecord(
            id = "cat_salary",
            name = "Зарплата",
            kind = CategoryKind.INCOME,
            iconName = "payments",
            colorHex = "#30D158",
            sortOrder = 4,
            createdAt = "2026-01-01T00:00:00Z",
        ),
    )

    @Test
    fun `streaming holdback hides both partial and complete action delimiters`() {
        val partial = "Вот ваш отчёт по расходам.\n\n<<<MONEY_MAN"
        assertEquals("Вот ваш отчёт по расходам.", AiActionParser.stripActionBlockForStreaming(partial))

        val complete = "Готово! Создал бюджеты.\n<<<MONEY_MANAGER_ACTION>>>\n{\"createBudgets\":[]}\n<<<END_ACTION>>>"
        assertEquals("Готово! Создал бюджеты.", AiActionParser.stripActionBlockForStreaming(complete))

        val normal = "Обычный ответ без действий."
        assertEquals(normal, AiActionParser.stripActionBlockForStreaming(normal))
    }

    @Test
    fun `extractActions parses saveReport and createBudgets with exact minor units and category mapping`() {
        val raw = """
            ## Отчёт за декабрь
            Вы потратили 320 000 ₸, больше всего на продукты.

            ${AiActionParser.ACTION_BLOCK_START}
            ```json
            {
              "saveReport": {
                "title": "Итоги декабря",
                "periodLabel": "Декабрь 2026",
                "summary": "Основные траты пришлись на продукты и кафе.",
                "highlights": ["Продукты: 150 000 ₸", "Кафе: 70 000 ₸"]
              },
              "createBudgets": [
                {
                  "name": "Продукты",
                  "categoryId": "cat_groceries",
                  "categoryName": "Продукты",
                  "limitMajor": 150000,
                  "periodType": "monthly",
                  "rolloverEnabled": true,
                  "rationale": "Оптимальный лимит по средним тратам"
                },
                {
                  "name": "Кафе",
                  "categoryId": "",
                  "categoryName": "Кафе и рестораны",
                  "limitMajor": 65000.5,
                  "periodType": "monthly"
                },
                {
                  "name": "Общий бюджет",
                  "categoryId": "",
                  "categoryName": "Все категории",
                  "limitMajor": 400000,
                  "periodType": "weekly"
                }
              ]
            }
            ```
            ${AiActionParser.ACTION_BLOCK_END}
        """.trimIndent()

        val parsed = AiActionParser.extractActions(
            raw = raw,
            currencyCode = CurrencyCode.KZT,
            categories = sampleCategories,
            providerLabel = "Gemini 4 Hydrogen",
            fallbackPeriodLabel = "2026-12-01 – 2026-12-31",
        )

        assertTrue(parsed.visibleText.startsWith("## Отчёт за декабрь"))
        assertTrue(!parsed.visibleText.contains("MONEY_MANAGER_ACTION"))

        val report = parsed.reportDraft
        assertNotNull(report)
        assertEquals("Итоги декабря", report!!.title)
        assertEquals("Декабрь 2026", report.periodLabel)
        assertEquals(2, report.highlights.size)
        assertEquals(parsed.visibleText, report.bodyMarkdown)

        assertEquals(3, parsed.budgetDrafts.size)

        val groceries = parsed.budgetDrafts[0]
        assertEquals("cat_groceries", groceries.categoryId)
        assertEquals(15_000_000L, groceries.limitMinor) // 150000 * 100 tiyn
        assertEquals("monthly", groceries.periodType)
        assertTrue(groceries.rolloverEnabled)

        val dining = parsed.budgetDrafts[1]
        assertEquals("cat_dining", dining.categoryId) // matched by name
        assertEquals(6_500_050L, dining.limitMinor)

        val overall = parsed.budgetDrafts[2]
        assertNull(overall.categoryId) // "Все категории" -> overall budget
        assertEquals(40_000_000L, overall.limitMinor)
        assertEquals("weekly", overall.periodType)
    }

    @Test
    fun `majorToMinor converts precisely without floating point drift`() {
        assertEquals(12345L, AiActionParser.majorToMinor(BigDecimal("123.45"), CurrencyCode.USD))
        assertEquals(50000000L, AiActionParser.majorToMinor(BigDecimal("0.5"), CurrencyCode.BTC))
        assertNull(AiActionParser.majorToMinor(BigDecimal("-10"), CurrencyCode.KZT))
        assertNull(AiActionParser.majorToMinor(BigDecimal.ZERO, CurrencyCode.KZT))
    }

    @Test
    fun `SavedAiReport round-trips cleanly via kotlinx serialization`() {
        val report = SavedAiReport(
            id = "rep-1",
            title = "Monthly Health Check",
            periodLabel = "2026-12-01 – 2026-12-31",
            summary = "Healthy savings rate of 28%.",
            bodyMarkdown = "## Summary\n- Saved 28%",
            highlights = listOf("Savings rate: 28%", "No overdue bills"),
            chart = AiMiniChart(
                title = "Top Categories",
                currencyCode = CurrencyCode.KZT,
                bars = listOf(AiChartBar("Продукты", 10_000_000L, 45, "#34C759")),
            ),
            createdAtIso = "2026-12-15T10:00:00Z",
            providerLabel = "Gemini 4 Hydrogen",
        )
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val encoded = json.encodeToString(listOf(report))
        val decoded = json.decodeFromString<List<SavedAiReport>>(encoded)
        assertEquals(1, decoded.size)
        assertEquals(report, decoded.first())
    }
}
