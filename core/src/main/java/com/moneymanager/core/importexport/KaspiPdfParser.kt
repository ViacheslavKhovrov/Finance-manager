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
 * Parses Kaspi Bank PDF statements (Kaspi Gold / Kaspi Red):
 * Format: `Дата | Сумма | Операция | Детали`
 * - Normalizes Unicode spaces (\u00A0, \u202F, \u2009) and Unicode dashes/pluses.
 * - Handles multi-line detail continuations across PDF page headers/footers.
 * - Handles signed and unsigned amounts (`- 4 500,00 ₸`, `+ 50 000,00 ₸`, `12 340,50 ₸`).
 * - Accurately distinguishes incoming vs. outgoing `Перевод` and `Разное` rows using explicit
 *   signs, Russian/Kazakh/English operation keywords, detail cues, and statement-level sign
 *   inference (when a statement marks outgoing rows with `-` and leaves incoming rows unsigned).
 * - Uses RuleEngine KZ brand classifier while strictly preserving Income vs Expense category kinds.
 */
class KaspiPdfParser(
    private val ruleEngine: RuleEngine = RuleEngine(),
) {
    private data class RawMatchedRow(
        val date: LocalDate,
        val sign: String,
        val amountMinor: Long,
        val currency: String,
        val operation: String,
        val detailsRaw: String,
    )

    private val dateRegex = Regex("^(\\d{2}\\.\\d{2}\\.\\d{2,4})\\b(.*)$")
    private val rowRegex = Regex(
        """^(\d{2}\.\d{2}\.\d{2,4})\s+([+\-]?)\s*([\d ]+[.,]\d{1,2}|\d[\d ]*)\s*(₸|KZT|USD|\$|EUR|€|RUB|₽)?\s+(Покупки|Покупка|Переводы|Перевод|Пополнения|Пополнение|Снятия|Снятие|Разное|Комиссия|Зачисление|Поступление|Возврат|Начисление|Кэшбэк|Бонус|Платежи|Платеж|Платёж|Оплата|Толықтыру|Аударым|Сатып алу|Шешіп алу|Басқа|Replenishment|Transfers|Transfer|Purchases|Purchase|Withdrawal|Refund|Cashback|Payment|Other|Fee)(?:\s+(.*)|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val cardLast4Regex = Regex("""(?:\*{1,4}|XXXX)\s*(\d{4})""")
    private val foreignInParensRegex = Regex("""\(([\d\s.,]+)\s*(USD|EUR|RUB|TRY|AED|CNY|\$|€|₽)\)""", RegexOption.IGNORE_CASE)

    suspend fun parseText(text: String): BankStatementParseResult {
        val normalizedText = normalizeUnicodeFormatting(text)
        val rawLines = normalizedText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val cardLast4 = cardLast4Regex.find(normalizedText)?.groupValues?.get(1)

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

        // Pass 1: Match all rows and inspect whether this statement uses explicit minus signs
        val matchedRows = mutableListOf<RawMatchedRow>()
        var skipped = 0

        for (row in mergedRows) {
            val match = rowRegex.find(row)
            if (match == null) {
                skipped++
                continue
            }
            val dateStr = match.groupValues[1]
            val signStr = match.groupValues[2].trim()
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

            matchedRows.add(
                RawMatchedRow(
                    date = date,
                    sign = signStr,
                    amountMinor = amountMinor,
                    currency = currency,
                    operation = operation,
                    detailsRaw = detailsRaw,
                ),
            )
        }

        val hasExplicitMinusInStatement = matchedRows.any { it.sign == "-" }

        // Pass 2: Classify transaction type and merchant cleanly
        val transactions = mutableListOf<ParsedStatementTransaction>()
        for (row in matchedRows) {
            val type = resolveTransactionType(
                sign = row.sign,
                operation = row.operation,
                detailsRaw = row.detailsRaw,
                hasExplicitMinusInStatement = hasExplicitMinusInStatement,
            )

            val foreignNote = foreignInParensRegex.find(row.detailsRaw)?.value
            val cleanedDetails = row.detailsRaw
                .replace(foreignInParensRegex, "")
                .replace(Regex("\\s+"), " ")
                .trim()
                .ifBlank { row.operation }

            val classification = ruleEngine.classify(cleanedDetails)
            val suggestedCategoryId = resolveSuggestedCategoryId(
                type = type,
                operation = row.operation,
                cleanedDetails = cleanedDetails,
                ruleCategoryId = classification.categoryId,
            )

            transactions.add(
                ParsedStatementTransaction(
                    occurredDate = row.date,
                    occurredAtIso = DateFormatting.middayUtcIso(row.date),
                    type = type,
                    amountMinor = row.amountMinor,
                    currencyCode = row.currency,
                    rawMerchant = cleanedDetails,
                    normalizedMerchant = classification.normalizedMerchant ?: cleanedDetails,
                    suggestedCategoryId = suggestedCategoryId,
                    note = listOfNotNull(row.operation, foreignNote).joinToString(" · ").ifBlank { null },
                    cardLastFour = cardLast4,
                    source = ImportSource.KASPI_PDF,
                ),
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

    private fun resolveTransactionType(
        sign: String,
        operation: String,
        detailsRaw: String,
        hasExplicitMinusInStatement: Boolean,
    ): TransactionType {
        if (sign == "+") return TransactionType.INCOME
        if (sign == "-") return TransactionType.EXPENSE

        val opLower = operation.lowercase()
        val detailsLower = detailsRaw.lowercase()

        if (opLower in EXPLICIT_INCOME_OPERATIONS) {
            return TransactionType.INCOME
        }
        if (opLower in EXPLICIT_EXPENSE_OPERATIONS) {
            return TransactionType.EXPENSE
        }

        // Bidirectional operations (Перевод / Разное / Аударым / Transfer / Other)
        if (hasIncomingCue(detailsLower)) {
            return TransactionType.INCOME
        }
        if (hasOutgoingCue(detailsLower)) {
            return TransactionType.EXPENSE
        }

        // In Kaspi PDFs where expenses and outgoing transfers carry `-`, unsigned transfers are incoming
        if (hasExplicitMinusInStatement) {
            return TransactionType.INCOME
        }

        return TransactionType.EXPENSE
    }

    private fun resolveSuggestedCategoryId(
        type: TransactionType,
        operation: String,
        cleanedDetails: String,
        ruleCategoryId: String?,
    ): String? {
        if (type == TransactionType.INCOME) {
            if (ruleCategoryId != null && ruleCategoryId in SystemCategoryIds.INCOME_IDS) {
                return ruleCategoryId
            }
            val combined = "${operation.lowercase()} ${cleanedDetails.lowercase()}"
            return when {
                combined.contains("кэшбэк") || combined.contains("кешбэк") || combined.contains("бонус") || combined.contains("cashback") ->
                    SystemCategoryIds.CASHBACK
                combined.contains("зарплат") || combined.contains("аванс") || combined.contains("salary") || combined.contains("payroll") ->
                    SystemCategoryIds.SALARY
                combined.contains("вознагражден") || combined.contains("дивиденд") || combined.contains("процент") || combined.contains("interest") ->
                    SystemCategoryIds.INVESTMENTS
                else -> null
            }
        }
        // For EXPENSE rows, never assign an income category
        return ruleCategoryId?.takeIf { it !in SystemCategoryIds.INCOME_IDS }
    }

    private fun hasIncomingCue(detailsLower: String): Boolean =
        INCOMING_DETAIL_CUES.any { cue -> detailsLower.contains(cue) }

    private fun hasOutgoingCue(detailsLower: String): Boolean =
        OUTGOING_DETAIL_CUES.any { cue -> detailsLower.contains(cue) }

    private fun normalizeUnicodeFormatting(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                '\u00A0', '\u202F', '\u2009', '\u2007', '\u2002', '\u2003', '\u200A', '\t' -> sb.append(' ')
                '\u2212', '\u2013', '\u2014', '\u2010', '\u2011', '\uFE63', '\uFF0D' -> sb.append('-')
                '\uFF0B', '\uFE62' -> sb.append('+')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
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

    companion object {
        private val EXPLICIT_INCOME_OPERATIONS = setOf(
            "пополнение",
            "пополнения",
            "зачисление",
            "поступление",
            "возврат",
            "начисление",
            "кэшбэк",
            "бонус",
            "толықтыру",
            "replenishment",
            "refund",
            "cashback",
        )

        private val EXPLICIT_EXPENSE_OPERATIONS = setOf(
            "покупка",
            "покупки",
            "снятие",
            "снятия",
            "комиссия",
            "платеж",
            "платёж",
            "платежи",
            "оплата",
            "сатып алу",
            "шешіп алу",
            "purchase",
            "purchases",
            "withdrawal",
            "payment",
            "fee",
        )

        private val INCOMING_DETAIL_CUES = listOf(
            "от ",
            "поступлен",
            "пополн",
            "зачислен",
            "начислен",
            "возврат",
            "кэшбэк",
            "кешбэк",
            "бонус",
            "зарплат",
            "аванс",
            "дивиденд",
            "вознагражден",
            "входящ",
            "с kaspi депозит",
            "с депозит",
            "со счета",
            "со счёта",
            "с карты",
            "из другого банка",
            "от клиента",
            "от физ",
            "from ",
            "incoming",
            "refund",
            "salary",
            "cashback",
            "кіріс",
            "депозиттен",
        )

        private val OUTGOING_DETAIL_CUES = listOf(
            "на kaspi депозит",
            "на депозит",
            "на карту",
            "на счет",
            "на счёт",
            "клиенту kaspi",
            "в другой банк",
            "исходящ",
            "кому ",
            "по номеру",
            "погашение",
            "кредит",
            "рассрочк",
            "to ",
            "outgoing",
            "депозитке",
            "шығыс",
        )
    }
}
