package com.moneymanager.core.importexport

import com.moneymanager.core.automation.RuleEngine
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.TransactionType
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class CsvColumnMapping(
    val dateColumn: Int,
    val amountColumn: Int,
    val merchantColumn: Int,
    val currencyColumn: Int? = null,
    val typeColumn: Int? = null,
    val noteColumn: Int? = null,
    val hasHeaderRow: Boolean = true,
    val defaultCurrency: String = CurrencyCode.KZT,
)

data class CsvPreview(
    val detectedCharset: String,
    val detectedDelimiter: Char,
    val headers: List<String>,
    val sampleRows: List<List<String>>,
    val suggestedMapping: CsvColumnMapping,
)

/**
 * Universal CSV importer with automatic UTF-8 / Windows-1251 detection, delimiter detection,
 * and interactive column mapping (no hardcoded competitor presets).
 */
class UniversalCsvImporter(
    private val ruleEngine: RuleEngine = RuleEngine(),
) {
    fun decodeBytes(bytes: ByteArray): Pair<String, String> {
        // Strip UTF-8 BOM if present
        val hasUtf8Bom = bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        if (hasUtf8Bom) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8) to "UTF-8"
        }

        // Strict UTF-8 validation; fall back to Windows-1251 on invalid byte sequences
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            val decoded = decoder.decode(ByteBuffer.wrap(bytes)).toString()
            decoded to "UTF-8"
        } catch (_: CharacterCodingException) {
            val cp1251 = Charset.forName("windows-1251")
            String(bytes, cp1251) to "windows-1251"
        }
    }

    fun inspect(bytes: ByteArray, defaultCurrency: String = CurrencyCode.KZT): CsvPreview {
        val (text, charset) = decodeBytes(bytes)
        val delimiter = detectDelimiter(text)
        val rows = parseCsvRows(text, delimiter)
        val headers = rows.firstOrNull().orEmpty()
        val samples = rows.drop(1).take(5)
        val mapping = suggestMapping(headers, defaultCurrency)
        return CsvPreview(
            detectedCharset = charset,
            detectedDelimiter = delimiter,
            headers = headers,
            sampleRows = samples,
            suggestedMapping = mapping,
        )
    }

    suspend fun parse(
        bytes: ByteArray,
        mapping: CsvColumnMapping,
    ): BankStatementParseResult {
        val (text, _) = decodeBytes(bytes)
        val delimiter = detectDelimiter(text)
        val allRows = parseCsvRows(text, delimiter)
        val dataRows = if (mapping.hasHeaderRow) allRows.drop(1) else allRows

        // Pre-scan to see if this CSV uses negative amounts for expenses
        val hasNegativeAmountsInFile = dataRows.any { row ->
            if (row.size <= mapping.amountColumn) return@any false
            val norm = normalizeAmountCell(row[mapping.amountColumn])
            norm.startsWith("-")
        }

        val transactions = mutableListOf<ParsedStatementTransaction>()
        var skipped = 0

        for (row in dataRows) {
            if (row.size <= maxOf(mapping.dateColumn, mapping.amountColumn, mapping.merchantColumn)) {
                skipped++
                continue
            }
            val date = parseFlexibleDate(row[mapping.dateColumn].trim()) ?: run {
                skipped++
                continue
            }
            val rawAmount = normalizeAmountCell(row[mapping.amountColumn])
            val currency = mapping.currencyColumn
                ?.let { col -> row.getOrNull(col)?.trim()?.uppercase()?.ifBlank { null } }
                ?: mapping.defaultCurrency
            val exponent = CurrencyCode.exponentFor(currency)
            val signedMinor = MoneyFormatting.parseMajorToMinor(
                rawAmount.replace("+", ""),
                exponent,
            )
            if (signedMinor == null || signedMinor == 0L) {
                skipped++
                continue
            }

            val rawMerchant = row[mapping.merchantColumn].trim()
            val explicitType = mapping.typeColumn?.let { col -> row.getOrNull(col)?.trim()?.lowercase() }
            val merchantLower = rawMerchant.lowercase()
            val type = when {
                rawAmount.startsWith("+") -> TransactionType.INCOME
                signedMinor < 0L -> TransactionType.EXPENSE
                explicitType != null && (
                    explicitType.contains("income") ||
                        explicitType.contains("доход") ||
                        explicitType.contains("credit") ||
                        explicitType.contains("приход") ||
                        explicitType.contains("пополн") ||
                        explicitType.contains("зачисл") ||
                        explicitType.contains("поступл") ||
                        explicitType.contains("возврат") ||
                        explicitType.contains("кэшбэк") ||
                        explicitType.contains("бонус") ||
                        explicitType.contains("refund") ||
                        explicitType.contains("replenishment")
                    ) -> TransactionType.INCOME
                explicitType != null && (
                    explicitType.contains("expense") ||
                        explicitType.contains("расход") ||
                        explicitType.contains("debit") ||
                        explicitType.contains("покупк") ||
                        explicitType.contains("снят") ||
                        explicitType.contains("комисс") ||
                        explicitType.contains("оплат") ||
                        explicitType.contains("платеж") ||
                        explicitType.contains("платёж") ||
                        explicitType.contains("списан") ||
                        explicitType.contains("purchase") ||
                        explicitType.contains("withdrawal")
                    ) -> TransactionType.EXPENSE
                explicitType != null && (explicitType.contains("перевод") || explicitType.contains("transfer")) -> {
                    when {
                        merchantLower.contains("от ") ||
                            merchantLower.contains("поступлен") ||
                            merchantLower.contains("пополн") ||
                            merchantLower.contains("с депозит") ||
                            merchantLower.contains("с kaspi депозит") ||
                            merchantLower.contains("входящ") ||
                            merchantLower.contains("from ") -> TransactionType.INCOME
                        hasNegativeAmountsInFile -> TransactionType.INCOME
                        else -> TransactionType.EXPENSE
                    }
                }
                hasNegativeAmountsInFile -> TransactionType.INCOME
                else -> TransactionType.EXPENSE
            }
            val absAmount = kotlin.math.abs(signedMinor)
            val note = mapping.noteColumn?.let { col -> row.getOrNull(col)?.trim()?.ifBlank { null } }
            val classification = ruleEngine.classify(rawMerchant)
            val suggestedCategoryId = if (type == TransactionType.INCOME) {
                classification.categoryId?.takeIf { it in com.moneymanager.core.persistence.SystemCategoryIds.INCOME_IDS }
            } else {
                classification.categoryId?.takeIf { it !in com.moneymanager.core.persistence.SystemCategoryIds.INCOME_IDS }
            }

            transactions.add(
                ParsedStatementTransaction(
                    occurredDate = date,
                    occurredAtIso = DateFormatting.middayUtcIso(date),
                    type = type,
                    amountMinor = absAmount,
                    currencyCode = currency,
                    rawMerchant = rawMerchant,
                    normalizedMerchant = classification.normalizedMerchant ?: rawMerchant,
                    suggestedCategoryId = suggestedCategoryId,
                    note = note,
                    source = ImportSource.GENERIC_CSV,
                )
            )
        }

        return BankStatementParseResult(
            source = ImportSource.GENERIC_CSV,
            detectedCurrency = mapping.defaultCurrency,
            transactions = transactions,
            skippedLines = skipped,
        )
    }

    fun detectDelimiter(text: String): Char {
        val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() } ?: return ','
        val candidates = listOf(';', ',', '\t')
        return candidates.maxByOrNull { sep -> firstLine.count { it == sep } } ?: ','
    }

    fun parseCsvRows(text: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < text.length && text[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == delimiter && !inQuotes -> {
                    currentRow.add(cell.toString())
                    cell.clear()
                }
                (ch == '\n' || ch == '\r') && !inQuotes -> {
                    if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') {
                        i++
                    }
                    currentRow.add(cell.toString())
                    cell.clear()
                    if (currentRow.any { it.isNotBlank() }) {
                        rows.add(currentRow.toList())
                    }
                    currentRow.clear()
                }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(cell.toString())
            if (currentRow.any { it.isNotBlank() }) {
                rows.add(currentRow.toList())
            }
        }
        return rows
    }

    private fun suggestMapping(headers: List<String>, defaultCurrency: String): CsvColumnMapping {
        val lower = headers.map { it.lowercase().trim() }
        val dateCol = lower.indexOfFirst { it.contains("date") || it.contains("дата") }.takeIf { it >= 0 } ?: 0
        val amountCol = lower.indexOfFirst { it.contains("amount") || it.contains("sum") || it.contains("сумм") }.takeIf { it >= 0 } ?: 1.coerceAtMost((headers.size - 1).coerceAtLeast(0))
        val merchantCol = lower.indexOfFirst {
            it.contains("merchant") || it.contains("desc") || it.contains("детал") || it.contains("описан") || it.contains("получат") || it.contains("title")
        }.takeIf { it >= 0 } ?: 2.coerceAtMost((headers.size - 1).coerceAtLeast(0))
        val currencyCol = lower.indexOfFirst { it.contains("curr") || it.contains("валют") }.takeIf { it >= 0 }
        val typeCol = lower.indexOfFirst { it.contains("type") || it.contains("тип") || it.contains("операц") }.takeIf { it >= 0 }
        val noteCol = lower.indexOfFirst { it.contains("note") || it.contains("коммент") || it.contains("заметк") }.takeIf { it >= 0 }
        return CsvColumnMapping(
            dateColumn = dateCol,
            amountColumn = amountCol,
            merchantColumn = merchantCol,
            currencyColumn = currencyCol,
            typeColumn = typeCol,
            noteColumn = noteCol,
            hasHeaderRow = true,
            defaultCurrency = defaultCurrency,
        )
    }

    private fun normalizeAmountCell(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.trim()) {
            when (ch) {
                '\u00A0', '\u202F', '\u2009', '\u2007', '\u2002', '\u2003', '\t' -> sb.append(' ')
                '\u2212', '\u2013', '\u2014', '\u2010', '\u2011', '\uFE63', '\uFF0D' -> sb.append('-')
                '\uFF0B', '\uFE62' -> sb.append('+')
                else -> sb.append(ch)
            }
        }
        return sb.toString().trim()
    }

    private fun parseFlexibleDate(raw: String): LocalDate? {
        val trimmed = raw.trim().take(10)
        val formats = listOf("yyyy-MM-dd", "dd.MM.yyyy", "dd/MM/yyyy", "MM/dd/yyyy")
        for (fmt in formats) {
            val parsed = runCatching { LocalDate.parse(trimmed, DateTimeFormatter.ofPattern(fmt)) }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }
}
