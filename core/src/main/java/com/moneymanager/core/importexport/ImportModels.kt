package com.moneymanager.core.importexport

import android.content.Context
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.TransactionType
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.InputStream
import java.time.LocalDate

data class ParsedStatementTransaction(
    val occurredDate: LocalDate,
    val occurredAtIso: String,
    val type: TransactionType,
    val amountMinor: Long,
    val currencyCode: String,
    val rawMerchant: String,
    val normalizedMerchant: String?,
    val suggestedCategoryId: String?,
    val note: String? = null,
    val cardLastFour: String? = null,
    val source: ImportSource,
)

data class BankStatementParseResult(
    val source: ImportSource,
    val detectedCardLastFour: String? = null,
    val detectedCurrency: String = "KZT",
    val transactions: List<ParsedStatementTransaction>,
    val skippedLines: Int = 0,
)

object PdfTextExtractor {
    @Volatile
    private var initialized = false

    fun extractText(context: Context?, inputStream: InputStream): String {
        if (context != null && !initialized) {
            runCatching {
                PDFBoxResourceLoader.init(context.applicationContext)
                initialized = true
            }
        }
        PDDocument.load(inputStream).use { document ->
            val stripper = PDFTextStripper().apply {
                sortByPosition = true
            }
            return stripper.getText(document)
        }
    }
}
