package com.moneymanager.core.automation

import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.TransactionRecord
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.toDomain
import java.security.MessageDigest
import java.time.temporal.ChronoUnit

sealed class DeduplicationDecision {
    data class ExactDuplicate(val existingTransactionId: String, val importHash: String) : DeduplicationDecision()
    data class FuzzyReconcile(
        val existing: TransactionRecord,
        val importHash: String,
    ) : DeduplicationDecision()
    data class InsertNew(val importHash: String) : DeduplicationDecision()
}

/**
 * 2-tier transaction deduplication:
 * 1) Exact SHA-256 `import_hash` check (prevents re-importing the same bank statement).
 * 2) Fuzzy reconciliation within +/-3 days (72h) on same `(accountId, amountMinor)` against
 *    existing un-reconciled capture/manual transactions — preserving user-edited merchant,
 *    category, and note!
 */
class Deduplicator(private val db: MoneyManagerDatabase) {

    fun computeImportHash(
        accountId: String,
        occurredDateIso: String,
        amountMinor: Long,
        currencyCode: String,
        rawMerchant: String?,
        occurrenceIndex: Int = 0,
    ): String {
        val dateOnly = occurredDateIso.take(10)
        val normMerchant = RuleEngine.normalizeText(rawMerchant)
        val payload = "$accountId|$dateOnly|$amountMinor|${currencyCode.uppercase()}|$normMerchant|$occurrenceIndex"
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    suspend fun evaluate(
        accountId: String,
        occurredAtIso: String,
        amountMinor: Long,
        currencyCode: String,
        rawMerchant: String?,
        occurrenceIndex: Int = 0,
        fuzzyWindowDays: Long = 3L,
    ): DeduplicationDecision {
        val hash = computeImportHash(
            accountId = accountId,
            occurredDateIso = occurredAtIso,
            amountMinor = amountMinor,
            currencyCode = currencyCode,
            rawMerchant = rawMerchant,
            occurrenceIndex = occurrenceIndex,
        )

        val exact = db.transactionDao().getByImportHash(hash)
        if (exact != null) {
            return DeduplicationDecision.ExactDuplicate(exact.id, hash)
        }

        val targetInstant = DateFormatting.parseUtcIso(occurredAtIso)
        val windowStart = DateFormatting.formatInstantUtc(targetInstant.minus(fuzzyWindowDays, ChronoUnit.DAYS))
        val windowEnd = DateFormatting.formatInstantUtc(targetInstant.plus(fuzzyWindowDays, ChronoUnit.DAYS))

        val candidates = db.transactionDao().findFuzzyCandidates(
            accountId = accountId,
            amountMinor = amountMinor,
            windowStartIso = windowStart,
            windowEndIso = windowEnd,
        )

        val fuzzySources = setOf(
            ImportSource.MANUAL.dbValue,
            ImportSource.NOTIFICATION_CAPTURE.dbValue,
            ImportSource.APPLE_PAY.dbValue,
            ImportSource.SMS_SHORTCUT.dbValue,
            ImportSource.OCR.dbValue,
        )
        val match = candidates.firstOrNull { candidate ->
            candidate.currencyCode.equals(currencyCode, ignoreCase = true) &&
                candidate.source in fuzzySources
        }

        if (match != null) {
            return DeduplicationDecision.FuzzyReconcile(match.toDomain(), hash)
        }

        return DeduplicationDecision.InsertNew(hash)
    }

    /**
     * Reconciles an existing transaction with statement metadata while strictly preserving
     * user-edited merchant, category, and note.
     */
    suspend fun reconcilePreservingUserEdits(
        existing: TransactionRecord,
        importHash: String,
        statementRawMerchant: String?,
        importBatchId: String?,
    ): TransactionRecord {
        val updated = existing.copy(
            isReconciled = true,
            importHash = existing.importHash ?: importHash,
            rawMerchant = existing.rawMerchant ?: statementRawMerchant,
            importBatchId = existing.importBatchId ?: importBatchId,
            // Preserve existing.merchant, existing.categoryId, existing.note untouched!
            updatedAt = DateFormatting.nowUtcIso(),
        )
        db.transactionDao().update(
            com.moneymanager.core.persistence.TransactionEntity(
                id = updated.id,
                type = updated.type.dbValue,
                status = updated.status.dbValue,
                accountId = updated.accountId,
                amountMinor = updated.amountMinor,
                currencyCode = updated.currencyCode,
                counterAccountId = updated.counterAccountId,
                counterAmountMinor = updated.counterAmountMinor,
                counterCurrencyCode = updated.counterCurrencyCode,
                feeMinor = updated.feeMinor,
                baseCurrencyCode = updated.baseCurrencyCode,
                baseAmountMinor = updated.baseAmountMinor,
                fxRateMicros = updated.fxRateMicros,
                categoryId = updated.categoryId,
                merchant = updated.merchant,
                rawMerchant = updated.rawMerchant,
                note = updated.note,
                occurredAt = updated.occurredAt,
                debtId = updated.debtId,
                debtEffect = updated.debtEffect?.dbValue,
                recurringRuleId = updated.recurringRuleId,
                importBatchId = updated.importBatchId,
                source = updated.source.dbValue,
                isReconciled = 1,
                importHash = updated.importHash,
                createdAt = updated.createdAt,
                updatedAt = updated.updatedAt,
            )
        )
        return updated
    }
}
