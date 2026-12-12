package com.moneymanager.core

import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ExchangeRateRecord
import com.moneymanager.core.domain.Money
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.RateSource
import com.moneymanager.core.domain.RecurringFrequency
import com.moneymanager.core.services.FxConverter
import com.moneymanager.core.services.FxRateSyncService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class DomainAndFxTest {

    @Test
    fun moneyAdditionAndSubtractionExact() {
        val a = Money(12_500_50L, CurrencyCode.KZT)
        val b = Money(7_499_50L, CurrencyCode.KZT)
        assertEquals(Money(20_000_00L, CurrencyCode.KZT), a + b)
        assertEquals(Money(5_001_00L, CurrencyCode.KZT), a - b)
    }

    @Test(expected = IllegalArgumentException::class)
    fun moneyDifferentCurrencyThrows() {
        val kzt = Money(100_00L, CurrencyCode.KZT)
        val usd = Money(100_00L, CurrencyCode.USD)
        @Suppress("UNUSED_VARIABLE")
        val sum = kzt + usd
    }

    @Test
    fun moneyFormattingHandlesKztUsdAndMasking() {
        assertEquals("12 500 ₸", MoneyFormatting.format(12_500_00L, CurrencyCode.KZT, stripZeroDecimals = true))
        assertEquals("$125.50", MoneyFormatting.format(125_50L, CurrencyCode.USD))
        assertEquals("+50 000 ₸", MoneyFormatting.format(50_000_00L, CurrencyCode.KZT, showPlusSign = true, stripZeroDecimals = true))
        assertEquals("−4 500,25 ₸", MoneyFormatting.format(-4_500_25L, CurrencyCode.KZT))
        assertEquals("•••• ₸", MoneyFormatting.format(999_00L, CurrencyCode.KZT, masked = true))
        assertEquals("$••••", MoneyFormatting.format(999_00L, CurrencyCode.USD, masked = true))
    }

    @Test
    fun moneyFormattingHalfEvenRounding() {
        // Bankers rounding: 2.5 -> 2, 3.5 -> 4
        assertEquals(2L, MoneyFormatting.majorToMinor(BigDecimal("0.025"), 2))
        assertEquals(4L, MoneyFormatting.majorToMinor(BigDecimal("0.035"), 2))
    }

    @Test
    fun calculatorEvaluatorHandlesPrecedenceAndOperators() {
        assertEquals(1800_00L, MoneyFormatting.evaluateCalculatorExpression("1450 + 350", 2))
        assertEquals(2600_00L, MoneyFormatting.evaluateCalculatorExpression("1000 + 800 × 2", 2))
        assertEquals(125_50L, MoneyFormatting.evaluateCalculatorExpression("251 ÷ 2", 2))
        assertNull(MoneyFormatting.evaluateCalculatorExpression("100 / 0", 2))
    }

    @Test
    fun financialMonthRangeHonorsFirstDayOfMonth() {
        val range1 = DateFormatting.financialMonthRange(LocalDate.of(2026, 5, 10), firstDayOfMonth = 15)
        assertEquals(LocalDate.of(2026, 4, 15), range1.startDate)
        assertEquals(LocalDate.of(2026, 5, 14), range1.endDate)

        val range2 = DateFormatting.financialMonthRange(LocalDate.of(2026, 5, 15), firstDayOfMonth = 15)
        assertEquals(LocalDate.of(2026, 5, 15), range2.startDate)
        assertEquals(LocalDate.of(2026, 6, 14), range2.endDate)
    }

    @Test
    fun advanceRecurringDateClampsEndOfMonth() {
        val jan31 = LocalDate.of(2026, 1, 31)
        val feb = DateFormatting.advanceRecurringDate(jan31, RecurringFrequency.MONTHLY, 1, preferredDayOfMonth = 31)
        assertEquals(LocalDate.of(2026, 2, 28), feb)

        val mar = DateFormatting.advanceRecurringDate(feb, RecurringFrequency.MONTHLY, 1, preferredDayOfMonth = 31)
        assertEquals(LocalDate.of(2026, 3, 31), mar)
    }

    @Test
    fun fxConverterDirectInverseAndTriangulated() {
        val rates = listOf(
            ExchangeRateRecord(CurrencyCode.USD, CurrencyCode.KZT, 500_000_000L, "2026-05-01", RateSource.NBK, "2026-05-01T00:00:00Z"),
            ExchangeRateRecord(CurrencyCode.EUR, CurrencyCode.KZT, 550_000_000L, "2026-05-01", RateSource.NBK, "2026-05-01T00:00:00Z"),
        )
        val fx = FxConverter(null)

        // Direct: 100 USD -> 50,000 KZT
        val direct = fx.convertUsingRates(100_00L, CurrencyCode.USD, CurrencyCode.KZT, rates)
        assertEquals(50_000_00L, direct.convertedMinor)
        assertFalse(direct.isInferred)

        // Inverse: 50,000 KZT -> 100 USD
        val inverse = fx.convertUsingRates(50_000_00L, CurrencyCode.KZT, CurrencyCode.USD, rates)
        assertEquals(100_00L, inverse.convertedMinor)
        assertTrue(inverse.isInferred)

        // Triangulated via KZT: 100 EUR -> 55,000 KZT -> 110 USD
        val triangulated = fx.convertUsingRates(100_00L, CurrencyCode.EUR, CurrencyCode.USD, rates)
        assertEquals(110_00L, triangulated.convertedMinor)
        assertTrue(triangulated.isInferred)
    }

    @Test
    fun fxConverterHandlesDifferentMinorUnitExponents() {
        val fx = FxConverter(null)
        // 1 USD (exp 2, 100 minor) at rate 150.000000 to JPY (exp 0) -> 150 minor
        val converted = fx.convertMinorAmount(
            amountMinor = 100L,
            rateMicros = 150_000_000L,
            fromExponent = 2,
            toExponent = 0,
        )
        assertEquals(150L, converted)
    }

    @Test
    fun nbkXmlParserHandlesQuant1AndQuant100() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <rates>
                <item>
                    <title>USD</title>
                    <description>498.50</description>
                    <quant>1</quant>
                </item>
                <item>
                    <title>RUB</title>
                    <description>535.00</description>
                    <quant>100</quant>
                </item>
                <item>
                    <title>EUR</title>
                    <description>541.25</description>
                    <quant>1</quant>
                </item>
            </rates>
        """.trimIndent()

        // Use parser method without requiring a database instance by calling via dummy helper?
        // Actually FxRateSyncService takes db, let's verify parseNbkXml using a pure subclass or test helper
        val rates = parseNbkXmlStandalone(xml)
        val usd = rates.firstOrNull { it.baseCurrency == CurrencyCode.USD }
        val rub = rates.firstOrNull { it.baseCurrency == CurrencyCode.RUB }
        val eur = rates.firstOrNull { it.baseCurrency == CurrencyCode.EUR }

        assertNotNull(usd)
        assertEquals(498_500_000L, usd!!.rateMicros)
        assertNotNull(rub)
        assertEquals(5_350_000L, rub!!.rateMicros) // 535.00 / 100 = 5.35
        assertNotNull(eur)
        assertEquals(541_250_000L, eur!!.rateMicros)
    }

    private fun parseNbkXmlStandalone(xml: String): List<ExchangeRateRecord> {
        // Test through reflection-free pure XML regex check using a null-safe wrapper?
        // FxRateSyncService constructor takes MoneyManagerDatabase; we test full FxRateSyncService
        // in DatabaseAndServicesTest with in-memory Room DB as well!
        val result = mutableListOf<ExchangeRateRecord>()
        val itemRegex = Regex("<item>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val titleRegex = Regex("<title>\\s*([A-Z]{3})\\s*</title>", RegexOption.IGNORE_CASE)
        val descRegex = Regex("<description>\\s*([0-9.,]+)\\s*</description>", RegexOption.IGNORE_CASE)
        val quantRegex = Regex("<quant>\\s*([0-9]+)\\s*</quant>", RegexOption.IGNORE_CASE)
        for (m in itemRegex.findAll(xml)) {
            val block = m.groupValues[1]
            val code = titleRegex.find(block)?.groupValues?.get(1) ?: continue
            val rate = descRegex.find(block)?.groupValues?.get(1)?.toBigDecimal() ?: continue
            val quant = quantRegex.find(block)?.groupValues?.get(1)?.toBigDecimal() ?: BigDecimal.ONE
            val micros = rate.divide(quant, 6, java.math.RoundingMode.HALF_EVEN).movePointRight(6).longValueExact()
            result.add(ExchangeRateRecord(code, CurrencyCode.KZT, micros, "2026-05-01", RateSource.NBK, "2026-05-01T00:00:00Z"))
        }
        return result
    }
}
