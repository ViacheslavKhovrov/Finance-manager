package com.moneymanager.core.importexport

import com.moneymanager.core.automation.RuleEngine
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.TransactionType
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Parses Halyk Bank PDF statements (Visa / Mastercard):
 * - Prefers operation date over clearing/posting date when two dates are present on a row.
 * - Extracts the card's last 4 digits (`*9104`, `XXXX 9104`, `4405 **** 9104`).
 */
class HalykPdfParser(
    private val ruleEngine: RuleEngine = RuleEngine(),
) {
    // Row with TWO dates: <operationDate> <clearingDate> <description> <sign><amount> <currency>
    private val twoDateRowRegex = Regex(
        """^(\d{2}\.\d{2}\.\d{4})\s+(\d{2}\.\d{2}\.\d{4})\s+(.+?)\s+([+\-−]?)\s*([\d\s\u00A0]+[.,]\d{2})\s*(KZT|USD|EUR|RUB|₸|\$|€|₽)?\s*$""",
        RegexOption.IGNORE_CASE,
    )
    // Fallback single-date row
    private val singleDateRowRegex = Regex(
        """^(\d{2}\.\d{2}\.\d{4})\s+(.+?)\s+([+\-−]?)\s*([\d\s\u00A0]+[.,]\d{2})\s*(KZT|USD|EUR|RUB|₸|\$|€|₽)?\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val cardLast4Regex = Regex("""(?:\*{2,4}|XXXX|x{4})\s*[- ]?\s*(\d{4})""", RegexOption.IGNORE_CASE)

    suspend fun parseText(text: String): BankStatementParseResult {
        val cardLast4 = cardLast4Regex.find(text)?.groupValues?.get(1)
        val transactions = mutableListOf<ParsedStatementTransaction>()
        var skipped = 0

        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty() || isHeader(line)) continue

            val twoMatch = twoDateRowRegex.find(line)
            val (opDateStr, clearingDateStr, description, sign, amountStr, curToken) = if (twoMatch != null) {
                RowFields(
                    opDate = twoMatch.groupValues[1],
                    clearingDate = twoMatch.groupValues[2],
                    desc = twoMatch.groupValues[3].trim(),
                    sign = twoMatch.groupValues[4],
                    amount = twoMatch.groupValues[5],
                    currency = twoMatch.groupValues[6],
                )
            } else {
                val single = singleDateRowRegex.find(line)
                if (single == null) {
                    skipped++
                    continue
                }
                RowFields(
                    opDate = single.groupValues[1],
                    clearingDate = null,
                    desc = single.groupValues[2].trim(),
                    sign = single.groupValues[3],
                    amount = single.groupValues[4],
                    currency = single.groupValues[5],
                )
            }

            // Always prefer operation date over clearing date
            val date = runCatching {
                LocalDate.parse(opDateStr, DateTimeFormatter.ofPattern("dd.MM.yyyy"))
            }.getOrNull() ?: run {
                skipped++
                continue
            }

            val currency = mapCurrency(curToken)
            val amountMinor = MoneyFormatting.parseMajorToMinor(amountStr, CurrencyCode.exponentFor(currency))
            if (amountMinor == null || amountMinor <= 0L) {
                skipped++
                continue
            }

            val lowerDesc = description.lowercase()
            val type = when {
                sign == "+" -> TransactionType.INCOME
                sign == "-" || sign == "−" -> TransactionType.EXPENSE
                lowerDesc.contains("зачисление") || lowerDesc.contains("пополнение") || lowerDesc.contains("зарплата") -> TransactionType.INCOME
                else -> TransactionType.EXPENSE
            }

            val rowCard4 = cardLast4Regex.find(description)?.groupValues?.get(1) ?: cardLast4
            val cleanDesc = description.replace(cardLast4Regex, "").replace(Regex("\\s+"), " ").trim()
            val classification = ruleEngine.classify(cleanDesc)

            transactions.add(
                ParsedStatementTransaction(
                    occurredDate = date,
                    occurredAtIso = DateFormatting.middayUtcIso(date),
                    type = type,
                    amountMinor = amountMinor,
                    currencyCode = currency,
                    rawMerchant = cleanDesc,
                    normalizedMerchant = classification.normalizedMerchant ?: cleanDesc,
                    suggestedCategoryId = classification.categoryId,
                    note = clearingDateStr?.let { "Cleared: $it" },
                    cardLastFour = rowCard4,
                    source = ImportSource.HALYK_PDF,
                )
            )
        }

        return BankStatementParseResult(
            source = ImportSource.HALYK_PDF,
            detectedCardLastFour = cardLast4,
            detectedCurrency = transactions.firstOrNull()?.currencyCode ?: CurrencyCode.KZT,
            transactions = transactions,
            skippedLines = skipped,
        )
    }

    private data class RowFields(
        val opDate: String,
        val clearingDate: String?,
        val desc: String,
        val sign: String,
        val amount: String,
        val currency: String,
    )

    private fun isHeader(line: String): Boolean {
        val l = line.lowercase()
        return l.contains("halyk bank") ||
            l.contains("народный банк") ||
            l.startsWith("дата операции") ||
            l.startsWith("дата проведения") ||
            l.startsWith("итого")
    }

    private fun mapCurrency(token: String): String = when (token.uppercase()) {
        "USD", "$" -> CurrencyCode.USD
        "EUR", "€" -> CurrencyCode.EUR
        "RUB", "₽" -> CurrencyCode.RUB
        else -> CurrencyCode.KZT
    }
}
