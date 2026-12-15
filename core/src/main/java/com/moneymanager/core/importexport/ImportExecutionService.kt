package com.moneymanager.core.importexport

import androidx.room.withTransaction
import com.moneymanager.core.automation.DeduplicationDecision
import com.moneymanager.core.automation.Deduplicator
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportBatchRecord
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.persistence.AccountEntity
import com.moneymanager.core.persistence.AppSettingEntity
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
    /**
     * Imports parsed bank statement rows without deleting or overwriting any existing user data.
     *
     * When [targetAccountId] is [ANALYTICS_ARCHIVE_ACCOUNT_SENTINEL], rows are stored under a hidden
     * archived account (`include_in_net_worth = 0`) so active accounts and Net Worth are completely
     * untouched while full category analytics remain available for any historical year.
     *
     * When [preserveAccountBalance] is `true` for a regular account, the account's `opening_balance_minor`
     * is atomically compensated so its current balance remains 100% unchanged after importing historical
     * statements (and reverted cleanly if the batch is rolled back).
     */
    suspend fun executeImport(
        targetAccountId: String,
        source: ImportSource,
        fileName: String?,
        parsedTransactions: List<ParsedStatementTransaction>,
        preserveAccountBalance: Boolean = false,
    ): ImportExecutionResult {
        val nowIso = DateFormatting.nowUtcIso()
        val batchId = UUID.randomUUID().toString()

        return db.withTransaction {
            val baseCurrency = db.appSettingDao().getValue(AppSettingKeys.BASE_CURRENCY) ?: CurrencyCode.KZT
            val resolvedAccountId = if (targetAccountId == ANALYTICS_ARCHIVE_ACCOUNT_SENTINEL) {
                val archiveCurrency = parsedTransactions.firstOrNull()?.currencyCode ?: baseCurrency
                ensureAnalyticsArchiveAccount(archiveCurrency, nowIso)
            } else {
                targetAccountId
            }

            val accountBefore = db.accountDao().getById(resolvedAccountId)
            val balanceBefore = if (preserveAccountBalance && accountBefore != null) {
                db.accountDao().getBalanceByAccountId(resolvedAccountId)?.currentBalanceMinor
                    ?: accountBefore.openingBalanceMinor
            } else {
                null
            }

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
                    accountId = resolvedAccountId,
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
                                accountId = resolvedAccountId,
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

            if (preserveAccountBalance && accountBefore != null && balanceBefore != null && imported > 0) {
                val balanceAfter = db.accountDao().getBalanceByAccountId(resolvedAccountId)?.currentBalanceMinor
                    ?: accountBefore.openingBalanceMinor
                val delta = Math.subtractExact(balanceBefore, balanceAfter)
                if (delta != 0L) {
                    val compensatedOpening = Math.addExact(accountBefore.openingBalanceMinor, delta)
                    db.accountDao().updateOpeningBalance(resolvedAccountId, compensatedOpening, nowIso)
                    db.appSettingDao().upsert(
                        AppSettingEntity(
                            key = "$BATCH_BALANCE_DELTA_PREFIX$batchId",
                            value = "$resolvedAccountId:$delta",
                            updatedAt = nowIso,
                        ),
                    )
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
     * to `import_batch_id`, reverting any opening-balance compensation applied during
     * balance-preserving import, and removing the batch record.
     */
    suspend fun rollbackImportBatch(batchId: String): Int {
        val nowIso = DateFormatting.nowUtcIso()
        return db.withTransaction {
            val deltaSettingKey = "$BATCH_BALANCE_DELTA_PREFIX$batchId"
            val deltaEntry = db.appSettingDao().getValue(deltaSettingKey)
            val deletedCount = db.transactionDao().deleteByImportBatchId(batchId)
            if (!deltaEntry.isNullOrBlank()) {
                val sep = deltaEntry.lastIndexOf(':')
                if (sep > 0) {
                    val accId = deltaEntry.substring(0, sep)
                    val delta = deltaEntry.substring(sep + 1).toLongOrNull()
                    if (delta != null && delta != 0L) {
                        val acc = db.accountDao().getById(accId)
                        if (acc != null) {
                            val restoredOpening = Math.subtractExact(acc.openingBalanceMinor, delta)
                            db.accountDao().updateOpeningBalance(accId, restoredOpening, nowIso)
                        }
                    }
                }
                db.appSettingDao().upsert(AppSettingEntity(deltaSettingKey, "", nowIso))
            }
            db.importBatchDao().deleteById(batchId)
            deletedCount
        }
    }

    private suspend fun ensureAnalyticsArchiveAccount(currencyCode: String, nowIso: String): String {
        val id = "acc_import_archive_$currencyCode"
        val existing = db.accountDao().getById(id)
        if (existing != null) return existing.id

        db.currencyDao().upsertAll(listOf(CurrencyCode.recordFor(currencyCode)).map {
            com.moneymanager.core.persistence.CurrencyEntity(
                code = it.code,
                symbol = it.symbol,
                name = it.name,
                minorUnitExponent = it.minorUnitExponent,
            )
        })
        db.accountDao().insert(
            AccountEntity(
                id = id,
                name = "Import History ($currencyCode)",
                type = AccountType.DEBIT_CARD.dbValue,
                bankProvider = BankProvider.NONE.dbValue,
                currencyCode = currencyCode,
                openingBalanceMinor = 0L,
                iconName = "account_balance",
                colorHex = "#8E8E93",
                includeInNetWorth = 0,
                isArchived = 1,
                sortOrder = 9999,
                createdAt = nowIso,
                updatedAt = nowIso,
            ),
        )
        return id
    }

    companion object {
        const val ANALYTICS_ARCHIVE_ACCOUNT_SENTINEL = "__analytics_archive__"
        private const val BATCH_BALANCE_DELTA_PREFIX = "import_batch_delta_"
    }
}
