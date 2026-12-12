package com.moneymanager.core.importexport

import com.moneymanager.core.automation.RuleEngine
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.persistence.SystemCategoryIds
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Parses Freedom Bank PDF statements (SuperCard, Deposit Card, multi-currency KZT/USD/EUR/RUB/TRY/AED/CNY):
 * - Supports dd.MM.yyyy, yyyy-MM-dd, and dd/MM/yyyy date formats.
 * - Detects cashback credits and assigns SystemCategoryIds.CASHBACK automatically.
 */
class FreedomPdfParser(
    private val ruleEngine: RuleEngine = RuleEngine(),
) {
    private val lineRegex = Regex(
        """^(\d{2}[./]\d{2}[./]\d{4}|\d{4}-\d{2}-\d{2})\s+(?:\d{2}:\d{2}(?::\d{2})?\s+)?(.+?)\s+([+\-−]?)\s*([\d\s\u00A0]+[.,]\d{2}|\d[\d\s\u00A0]*)\s*(KZT|USD|EUR|RUB|TRY|AED|CNY|₸|\$|€|₽|₺|¥)\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val cardLast4Regex = Regex("""(?:\*{1,4}|XXXX)\s*(\d{4})""")

    suspend fun parseText(text: String): BankStatementParseResult {
        val cardLast4 = cardLast4Regex.find(text)?.groupValues?.get(1)
        val transactions = mutableListOf<ParsedStatementTransaction>()
        var skipped = 0

        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty() || isHeader(line)) continue
            val match = lineRegex.find(line)
            if (match == null) {
                skipped++
                continue
            }

            val date = parseFlexibleDate(match.groupValues[1]) ?: run {
                skipped++
                continue
            }
            val details = match.groupValues[2].trim()
            val sign = match.groupValues[3]
            val amountStr = match.groupValues[4]
            val currency = mapCurrency(match.groupValues[5])
            val amountMinor = MoneyFormatting.parseMajorToMinor(amountStr, CurrencyCode.exponentFor(currency))
            if (amountMinor == null || amountMinor <= 0L) {
                skipped++
                continue
            }

            val lowerDetails = details.lowercase()
            val isCashback = lowerDetails.contains("cashback") ||
                lowerDetails.contains("кэшбэк") ||
                lowerDetails.contains("кешбэк") ||
                lowerDetails.contains("freedom валюта")

            val type = when {
                isCashback -> TransactionType.INCOME
                sign == "+" -> TransactionType.INCOME
                sign == "-" || sign == "−" -> TransactionType.EXPENSE
                lowerDetails.contains("пополнение") || lowerDetails.contains("зачисление") -> TransactionType.INCOME
                else -> TransactionType.EXPENSE
            }

            val classification = if (isCashback) {
                null
            } else {
                ruleEngine.classify(details)
            }

            transactions.add(
                ParsedStatementTransaction(
                    occurredDate = date,
                    occurredAtIso = DateFormatting.middayUtcIso(date),
                    type = type,
                    amountMinor = amountMinor,
                    currencyCode = currency,
                    rawMerchant = details,
                    normalizedMerchant = if (isCashback) "Freedom Cashback" else (classification?.normalizedMerchant ?: details),
                    suggestedCategoryId = if (isCashback) SystemCategoryIds.CASHBACK else classification?.categoryId,
                    note = "Freedom Bank",
                    cardLastFour = cardLast4,
                    source = ImportSource.FREEDOM_PDF,
                )
            )
        }

        return BankStatementParseResult(
            source = ImportSource.FREEDOM_PDF,
            detectedCardLastFour = cardLast4,
            detectedCurrency = transactions.firstOrNull()?.currencyCode ?: CurrencyCode.KZT,
            transactions = transactions,
            skippedLines = skipped,
        )
    }

    private fun isHeader(line: String): Boolean {
        val l = line.lowercase()
        return l.contains("freedom bank") ||
            l.contains("выписка по счету") ||
            l.startsWith("дата ") && l.contains("сумма") ||
            l.startsWith("итого") ||
            l.startsWith("входящий остаток") ||
            l.startsWith("исходящий остаток")
    }

    private fun parseFlexibleDate(raw: String): LocalDate? {
        val formats = listOf("dd.MM.yyyy", "yyyy-MM-dd", "dd/MM/yyyy")
        for (fmt in formats) {
            val parsed = runCatching { LocalDate.parse(raw, DateTimeFormatter.ofPattern(fmt)) }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun mapCurrency(token: String): String = when (token.uppercase()) {
        "USD", "$" -> CurrencyCode.USD
        "EUR", "€" -> CurrencyCode.EUR
        "RUB", "₽" -> CurrencyCode.RUB
        "TRY", "₺" -> CurrencyCode.TRY
        "AED" -> CurrencyCode.AED
        "CNY", "¥" -> CurrencyCode.CNY
        else -> CurrencyCode.KZT
    }
}
