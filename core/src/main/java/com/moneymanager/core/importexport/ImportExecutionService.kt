package com.moneymanager.core.importexport

import androidx.room.withTransaction
import com.moneymanager.core.automation.DeduplicationDecision
import com.moneymanager.core.automation.Deduplicator
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportBatchRecord
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.persistence.ImportBatchEntity
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.TransactionEntity
import com.moneymanager.core.persistence.toDomain
import com.moneymanager.core.services.FxConverter
import java.util.UUID

data class ImportExecutionResult(
    val batch: ImportBatchRecord,
    val importedCount: Int,
    val skippedDuplicateCount: Int,
    val reconciledCount: Int,
)

class ImportExecutionService(
    private val db: MoneyManagerDatabase,
    private val deduplicator: Deduplicator = Deduplicator(db),
    private val fxConverter: FxConverter = FxConverter(db),
) {
    suspend fun executeImport(
        targetAccountId: String,
        source: ImportSource,
        fileName: String?,
        parsedTransactions: List<ParsedStatementTransaction>,
    ): ImportExecutionResult {
        val nowIso = DateFormatting.nowUtcIso()
        val batchId = UUID.randomUUID().toString()

        return db.withTransaction {
            val baseCurrency = db.appSettingDao().getValue(AppSettingKeys.BASE_CURRENCY) ?: CurrencyCode.KZT
            val batchPlaceholder = ImportBatchEntity(
                id = batchId,
                source = source.dbValue,
                fileName = fileName,
                importedCount = 0,
                skippedCount = 0,
                reconciledCount = 0,
                createdAt = nowIso,
            )
            db.importBatchDao().insert(batchPlaceholder)

            var imported = 0
            var skipped = 0
            var reconciled = 0
            val seenOccurrenceCounter = mutableMapOf<String, Int>()

            for (row in parsedTransactions) {
                val occKey = "${row.occurredDate}|${row.amountMinor}|${row.currencyCode}|${row.rawMerchant}"
                val occIndex = seenOccurrenceCounter.getOrDefault(occKey, 0)
                seenOccurrenceCounter[occKey] = occIndex + 1

                when (val decision = deduplicator.evaluate(
                    accountId = targetAccountId,
                    occurredAtIso = row.occurredAtIso,
                    amountMinor = row.amountMinor,
                    currencyCode = row.currencyCode,
                    rawMerchant = row.rawMerchant,
                    occurrenceIndex = occIndex,
                )) {
                    is DeduplicationDecision.ExactDuplicate -> {
                        skipped++
                    }
                    is DeduplicationDecision.FuzzyReconcile -> {
                        deduplicator.reconcilePreservingUserEdits(
                            existing = decision.existing,
                            importHash = decision.importHash,
                            statementRawMerchant = row.rawMerchant,
                            importBatchId = batchId,
                        )
                        reconciled++
                    }
                    is DeduplicationDecision.InsertNew -> {
                        val fx = fxConverter.convert(row.amountMinor, row.currencyCode, baseCurrency)
                        // Unknown merchants go to Inbox (pending_review), immediately updating account balance!
                        val status = if (row.suggestedCategoryId == null) {
                            TransactionStatus.PENDING_REVIEW
                        } else {
                            TransactionStatus.POSTED
                        }
                        db.transactionDao().insert(
                            TransactionEntity(
                                id = UUID.randomUUID().toString(),
                                type = row.type.dbValue,
                                status = status.dbValue,
                                accountId = targetAccountId,
                                amountMinor = row.amountMinor,
                                currencyCode = row.currencyCode,
                                baseCurrencyCode = baseCurrency,
                                baseAmountMinor = fx.convertedMinor,
                                fxRateMicros = fx.rateMicros,
                                categoryId = row.suggestedCategoryId,
                                merchant = row.normalizedMerchant ?: row.rawMerchant,
                                rawMerchant = row.rawMerchant,
                                note = row.note,
                                occurredAt = row.occurredAtIso,
                                importBatchId = batchId,
                                source = source.dbValue,
                                isReconciled = 1,
                                importHash = decision.importHash,
                                createdAt = nowIso,
                                updatedAt = nowIso,
                            )
                        )
                        imported++
                    }
                }
            }

            val finalBatch = batchPlaceholder.copy(
                importedCount = imported,
                skippedCount = skipped,
                reconciledCount = reconciled,
            )
            db.importBatchDao().upsert(finalBatch)

            ImportExecutionResult(
                batch = finalBatch.toDomain(),
                importedCount = imported,
                skippedDuplicateCount = skipped,
                reconciledCount = reconciled,
            )
        }
    }

    /**
     * Rolls back an entire imported batch in 1 tap by deleting all transactions linked
     * to `import_batch_id` and removing the batch record.
     */
    suspend fun rollbackImportBatch(batchId: String): Int {
        return db.withTransaction {
            val deletedCount = db.transactionDao().deleteByImportBatchId(batchId)
            db.importBatchDao().deleteById(batchId)
            deletedCount
        }
    }
}
