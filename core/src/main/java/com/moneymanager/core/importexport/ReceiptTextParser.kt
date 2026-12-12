package com.moneymanager.core.importexport

import com.moneymanager.core.automation.RuleEngine
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.MoneyFormatting
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class ParsedReceipt(
    val merchant: String?,
    val totalAmountMinor: Long?,
    val detectedCurrency: String,
    val receiptDate: LocalDate?,
    val suggestedCategoryId: String?,
    val currencyMismatchWithAccount: Boolean,
    val rawText: String,
)

/**
 * Parses on-device OCR text from Kazakhstan fiscal receipts (ОФД, Казахтелеком, Транстелеком,
 * Kaspi POS, Magnum, Small, cafes) and flags any currency mismatch against the selected account.
 */
class ReceiptTextParser(
    private val ruleEngine: RuleEngine = RuleEngine(),
) {
    private val totalPatterns = listOf(
        Regex("""(?:ИТОГО\s*К\s*ОПЛАТЕ|ИТОГО|БАРЛЫҒЫ|БАРЛЫГЫ|К\s*ОПЛАТЕ|TOTAL|ВСЕГО)[:\s=]*([0-9][0-9\s\u00A0]*[.,]\d{2}|[0-9][0-9\s\u00A0]*)""", RegexOption.IGNORE_CASE),
        Regex("""(?:БАНКОВСКОЙ\s*КАРТОЙ|КАРТОЙ|НАЛИЧНЫМИ|CARD|CASH)[:\s=]*([0-9][0-9\s\u00A0]*[.,]\d{2})""", RegexOption.IGNORE_CASE),
    )
    private val dateRegex = Regex("""(\d{2}\.\d{2}\.\d{4}|\d{4}-\d{2}-\d{2})""")
    private val skipHeaderKeywords = listOf(
        "фискальный чек", "чек №", "ооо", "бин", "иин", "рнм", "знм", "касса",
        "офд", "казахтелеком", "транстелеком", "ккм", "смена", "документ",
    )

    suspend fun parse(
        ocrText: String,
        targetAccountCurrency: String = CurrencyCode.KZT,
    ): ParsedReceipt {
        val lines = ocrText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val detectedCurrency = detectCurrency(ocrText)
        val exponent = CurrencyCode.exponentFor(detectedCurrency)

        var totalMinor: Long? = null
        for (pattern in totalPatterns) {
            val match = pattern.findAll(ocrText).lastOrNull()
            if (match != null) {
                val parsed = MoneyFormatting.parseMajorToMinor(match.groupValues[1], exponent)
                if (parsed != null && parsed > 0L) {
                    totalMinor = parsed
                    break
                }
            }
        }

        val receiptDate = dateRegex.find(ocrText)?.groupValues?.get(1)?.let { parseDate(it) }
        val merchantLine = extractMerchant(lines)
        val classification = ruleEngine.classify(merchantLine ?: ocrText.take(200))

        return ParsedReceipt(
            merchant = classification.normalizedMerchant ?: merchantLine,
            totalAmountMinor = totalMinor,
            detectedCurrency = detectedCurrency,
            receiptDate = receiptDate,
            suggestedCategoryId = classification.categoryId,
            currencyMismatchWithAccount = !detectedCurrency.equals(targetAccountCurrency, ignoreCase = true),
            rawText = ocrText,
        )
    }

    private fun extractMerchant(lines: List<String>): String? {
        for (line in lines.take(8)) {
            val lower = line.lowercase()
            if (line.length < 3) continue
            if (line.all { it.isDigit() || it == '-' || it == '.' || it == ':' || it == ' ' }) continue
            if (skipHeaderKeywords.any { lower.contains(it) }) continue
            return line
                .replace(Regex("""^(ТОО|ИП|АО)\s*""", RegexOption.IGNORE_CASE), "")
                .replace("\"", "")
                .replace("«", "")
                .replace("»", "")
                .trim()
                .ifBlank { line }
        }
        return lines.firstOrNull()
    }

    private fun detectCurrency(text: String): String {
        val upper = text.uppercase()
        return when {
            upper.contains("USD") || text.contains("$") -> CurrencyCode.USD
            upper.contains("EUR") || text.contains("€") -> CurrencyCode.EUR
            upper.contains("RUB") || text.contains("₽") -> CurrencyCode.RUB
            upper.contains("TRY") || text.contains("₺") -> CurrencyCode.TRY
            upper.contains("AED") -> CurrencyCode.AED
            upper.contains("CNY") || text.contains("¥") -> CurrencyCode.CNY
            else -> CurrencyCode.KZT
        }
    }

    private fun parseDate(raw: String): LocalDate? {
        return runCatching {
            if (raw.contains('.')) {
                LocalDate.parse(raw, DateTimeFormatter.ofPattern("dd.MM.yyyy"))
            } else {
                LocalDate.parse(raw, DateTimeFormatter.ISO_LOCAL_DATE)
            }
        }.getOrNull()
    }
}
