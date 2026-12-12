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
 * Parses Kaspi Bank PDF statements (Kaspi Gold / Kaspi Red):
 * Format: `Дата | Сумма | Операция | Детали`
 * - Handles multi-line detail continuations across PDF page headers/footers.
 * - Handles signed and unsigned amounts (`- 4 500,00 ₸`, `+ 50 000,00 ₸`, `12 340,50 ₸`).
 * - Supports operations: Покупка, Перевод, Пополнение, Снятие, Разное.
 * - Uses RuleEngine KZ brand classifier; unknown expenses stay categoryId = null (Uncategorized),
 *   NEVER defaulted to Groceries.
 */
class KaspiPdfParser(
    private val ruleEngine: RuleEngine = RuleEngine(),
) {
    private val dateRegex = Regex("^(\\d{2}\\.\\d{2}\\.\\d{2,4})\\b(.*)$")
    private val rowRegex = Regex(
        """^(\d{2}\.\d{2}\.\d{2,4})\s+([+\-−]?)\s*([\d\s\u00A0]+[.,]\d{2}|\d[\d\s\u00A0]*)\s*(₸|KZT|USD|\$|EUR|€|RUB|₽)?\s+(Покупка|Перевод|Пополнение|Снятие|Разное|Комиссия)\s*(.*)$""",
        RegexOption.IGNORE_CASE,
    )
    private val cardLast4Regex = Regex("""(?:\*{1,4}|XXXX)\s*(\d{4})""")
    private val foreignInParensRegex = Regex("""\(([\d\s.,]+)\s*(USD|EUR|RUB|TRY|AED|CNY|\$|€|₽)\)""", RegexOption.IGNORE_CASE)

    suspend fun parseText(text: String): BankStatementParseResult {
        val rawLines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val cardLast4 = cardLast4Regex.find(text)?.groupValues?.get(1)

        // Merge wrapped lines belonging to the previous dated row, skipping PDF page headers/footers
        val mergedRows = mutableListOf<String>()
        for (line in rawLines) {
            if (isPageHeaderOrFooter(line)) continue
            if (dateRegex.matches(line)) {
                mergedRows.add(line)
            } else if (mergedRows.isNotEmpty()) {
                mergedRows[mergedRows.lastIndex] = "${mergedRows.last()} $line"
            }
        }

        val transactions = mutableListOf<ParsedStatementTransaction>()
        var skipped = 0

        for (row in mergedRows) {
            val match = rowRegex.find(row)
            if (match == null) {
                skipped++
                continue
            }
            val dateStr = match.groupValues[1]
            val signStr = match.groupValues[2]
            val amountStr = match.groupValues[3]
            val symbolStr = match.groupValues[4]
            val operation = match.groupValues[5].trim()
            val detailsRaw = match.groupValues[6].trim()

            val date = parseKaspiDate(dateStr) ?: run {
                skipped++
                continue
            }
            val currency = mapCurrencySymbol(symbolStr)
            val amountMinor = MoneyFormatting.parseMajorToMinor(amountStr, CurrencyCode.exponentFor(currency))
            if (amountMinor == null || amountMinor <= 0L) {
                skipped++
                continue
            }

            val opLower = operation.lowercase()
            val type = when {
                signStr == "+" -> TransactionType.INCOME
                signStr == "-" || signStr == "−" -> TransactionType.EXPENSE
                opLower == "пополнение" -> TransactionType.INCOME
                opLower == "покупка" || opLower == "снятие" || opLower == "комиссия" -> TransactionType.EXPENSE
                opLower == "перевод" -> {
                    if (detailsRaw.lowercase().contains("от ") || detailsRaw.lowercase().contains("поступление")) {
                        TransactionType.INCOME
                    } else {
                        TransactionType.EXPENSE
                    }
                }
                else -> TransactionType.EXPENSE
            }

            val foreignNote = foreignInParensRegex.find(detailsRaw)?.value
            val cleanedDetails = detailsRaw
                .replace(foreignInParensRegex, "")
                .replace(Regex("\\s+"), " ")
                .trim()
                .ifBlank { operation }

            val classification = ruleEngine.classify(cleanedDetails)
            transactions.add(
                ParsedStatementTransaction(
                    occurredDate = date,
                    occurredAtIso = DateFormatting.middayUtcIso(date),
                    type = type,
                    amountMinor = amountMinor,
                    currencyCode = currency,
                    rawMerchant = cleanedDetails,
                    normalizedMerchant = classification.normalizedMerchant ?: cleanedDetails,
                    suggestedCategoryId = classification.categoryId,
                    note = listOfNotNull(operation, foreignNote).joinToString(" · ").ifBlank { null },
                    cardLastFour = cardLast4,
                    source = ImportSource.KASPI_PDF,
                )
            )
        }

        return BankStatementParseResult(
            source = ImportSource.KASPI_PDF,
            detectedCardLastFour = cardLast4,
            detectedCurrency = transactions.firstOrNull()?.currencyCode ?: CurrencyCode.KZT,
            transactions = transactions,
            skippedLines = skipped,
        )
    }

    private fun isPageHeaderOrFooter(line: String): Boolean {
        val lower = line.lowercase()
        return lower.startsWith("дата сумма операция детали") ||
            lower.startsWith("дата | сумма") ||
            lower.contains("выписка по kaspi") ||
            lower.contains("ао «kaspi bank»") ||
            lower.contains("ao \"kaspi bank\"") ||
            lower.startsWith("страница ") ||
            lower.matches(Regex("^\\d+\\s*/\\s*\\d+$")) ||
            lower.startsWith("доступно на ") ||
            lower.startsWith("итого по операциям") ||
            lower.startsWith("краткое содержание")
    }

    private fun parseKaspiDate(raw: String): LocalDate? {
        return runCatching {
            if (raw.length == 8) {
                LocalDate.parse(raw, DateTimeFormatter.ofPattern("dd.MM.yy"))
            } else {
                LocalDate.parse(raw, DateTimeFormatter.ofPattern("dd.MM.yyyy"))
            }
        }.getOrNull()
    }

    private fun mapCurrencySymbol(sym: String): String = when (sym.uppercase()) {
        "USD", "$" -> CurrencyCode.USD
        "EUR", "€" -> CurrencyCode.EUR
        "RUB", "₽" -> CurrencyCode.RUB
        else -> CurrencyCode.KZT
    }
}
