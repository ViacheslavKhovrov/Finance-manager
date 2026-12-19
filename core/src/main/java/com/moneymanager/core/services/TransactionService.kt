package com.moneymanager.core.services

import androidx.room.withTransaction
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.DebtEffect
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.TransactionRecord
import com.moneymanager.core.domain.TransactionSplitRecord
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.TransactionSplitEntity
import com.moneymanager.core.persistence.toDomain
import com.moneymanager.core.persistence.toEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

data class CreateTransactionRequest(
    val type: TransactionType,
    val accountId: String,
    val amountMinor: Long,
    val currencyCode: String? = null,
    val counterAccountId: String? = null,
    val counterAmountMinor: Long? = null,
    val counterCurrencyCode: String? = null,
    val feeMinor: Long = 0L,
    val categoryId: String? = null,
    val merchant: String? = null,
    val rawMerchant: String? = null,
    val note: String? = null,
    val occurredAtIso: String = DateFormatting.nowUtcIso(),
    val status: TransactionStatus = TransactionStatus.POSTED,
    val debtId: String? = null,
    val debtEffect: DebtEffect? = null,
    val recurringRuleId: String? = null,
    val importBatchId: String? = null,
    val source: ImportSource = ImportSource.MANUAL,
    val importHash: String? = null,
    val splits: List<SplitInput> = emptyList(),
)

data class SplitInput(
    val categoryId: String,
    val amountMinor: Long,
    val note: String? = null,
)

class TransactionService(
    private val db: MoneyManagerDatabase,
    private val fxConverter: FxConverter = FxConverter(db),
) {
    fun observeRecent(limit: Int = 100, accountId: String? = null): Flow<List<TransactionRecord>> {
        return db.transactionDao().observeRecent(limit = limit, accountId = accountId)
            .map { list -> list.map { it.toDomain() } }
    }

    fun observePendingReview(): Flow<List<TransactionRecord>> {
        return db.transactionDao().observePendingReview()
            .map { list -> list.map { it.toDomain() } }
    }

    fun observePendingReviewCount(): Flow<Int> = db.transactionDao().observePendingReviewCount()

    suspend fun getPage(
        limit: Int = 50,
        offset: Int = 0,
        accountId: String? = null,
        categoryId: String? = null,
        status: TransactionStatus? = null,
        type: TransactionType? = null,
        startIso: String? = null,
        endIsoExclusive: String? = null,
    ): List<TransactionRecord> {
        return db.transactionDao().getPage(
            limit = limit.coerceIn(1, 200),
            offset = offset.coerceAtLeast(0),
            accountId = accountId,
            categoryId = categoryId,
            status = status?.dbValue,
            type = type?.dbValue,
            startIso = startIso,
            endIsoExclusive = endIsoExclusive,
        ).map { it.toDomain() }
    }

    suspend fun searchFts(query: String, limit: Int = 50, offset: Int = 0): List<TransactionRecord> {
        val sanitized = sanitizeFtsQuery(query)
        if (sanitized.isBlank()) return emptyList()
        return db.transactionDao().searchFts(sanitized, limit, offset).map { it.toDomain() }
    }

    suspend fun getById(id: String): TransactionRecord? = db.transactionDao().getById(id)?.toDomain()

    suspend fun createTransaction(request: CreateTransactionRequest): TransactionRecord {
        require(request.amountMinor > 0L) { "Transaction amountMinor must be positive" }
        require(request.feeMinor >= 0L) { "feeMinor cannot be negative" }
        if (request.splits.isNotEmpty()) {
            validateSplits(request.amountMinor, request.splits)
        }

        val nowIso = DateFormatting.nowUtcIso()
        val account = db.accountDao().getById(request.accountId)
            ?: throw IllegalArgumentException("Account not found: ${request.accountId}")
        val txCurrency = request.currencyCode ?: account.currencyCode
        val baseCurrency = db.appSettingDao().getValue(AppSettingKeys.BASE_CURRENCY) ?: CurrencyCode.KZT
        val fx = fxConverter.convert(request.amountMinor, txCurrency, baseCurrency)

        var resolvedCounterCurrency = request.counterCurrencyCode
        var resolvedCounterAmount = request.counterAmountMinor
        if (request.type == TransactionType.TRANSFER) {
            val counterId = requireNotNull(request.counterAccountId) { "Transfer requires counterAccountId" }
            require(counterId != request.accountId) { "Transfer cannot use the same account" }
            val counterAccount = db.accountDao().getById(counterId)
                ?: throw IllegalArgumentException("Counter account not found: $counterId")
            resolvedCounterCurrency = resolvedCounterCurrency ?: counterAccount.currencyCode
            if (resolvedCounterAmount == null) {
                resolvedCounterAmount = if (txCurrency == resolvedCounterCurrency) {
                    request.amountMinor
                } else {
                    fxConverter.convert(request.amountMinor, txCurrency, resolvedCounterCurrency).convertedMinor
                }
            }
            require(resolvedCounterAmount > 0L) { "Transfer counterAmountMinor must be positive" }
        }

        val txId = UUID.randomUUID().toString()
        val record = TransactionRecord(
            id = txId,
            type = request.type,
            status = request.status,
            accountId = request.accountId,
            amountMinor = request.amountMinor,
            currencyCode = txCurrency,
            counterAccountId = if (request.type == TransactionType.TRANSFER) request.counterAccountId else null,
            counterAmountMinor = if (request.type == TransactionType.TRANSFER) resolvedCounterAmount else null,
            counterCurrencyCode = if (request.type == TransactionType.TRANSFER) resolvedCounterCurrency else null,
            feeMinor = request.feeMinor,
            baseCurrencyCode = baseCurrency,
            baseAmountMinor = fx.convertedMinor,
            fxRateMicros = fx.rateMicros,
            categoryId = if (request.type == TransactionType.TRANSFER) null else request.categoryId,
            merchant = request.merchant?.trim()?.ifBlank { null },
            rawMerchant = request.rawMerchant?.trim()?.ifBlank { null } ?: request.merchant?.trim()?.ifBlank { null },
            note = request.note?.trim()?.ifBlank { null },
            occurredAt = request.occurredAtIso,
            debtId = request.debtId,
            debtEffect = request.debtEffect,
            recurringRuleId = request.recurringRuleId,
            importBatchId = request.importBatchId,
            source = request.source,
            isReconciled = false,
            importHash = request.importHash,
            createdAt = nowIso,
            updatedAt = nowIso,
        )

        db.withTransaction {
            db.transactionDao().insert(record.toEntity())
            if (request.splits.isNotEmpty()) {
                val splitEntities = request.splits.map {
                    TransactionSplitEntity(
                        id = UUID.randomUUID().toString(),
                        transactionId = txId,
                        categoryId = it.categoryId,
                        amountMinor = it.amountMinor,
                        note = it.note?.trim()?.ifBlank { null },
                    )
                }
                db.transactionDao().insertSplits(splitEntities)
            }
        }
        return record
    }

    suspend fun updateTransaction(updated: TransactionRecord, splits: List<SplitInput>? = null) {
        require(updated.amountMinor > 0L) { "Transaction amountMinor must be positive" }
        if (splits != null && splits.isNotEmpty()) {
            validateSplits(updated.amountMinor, splits)
        }
        val baseCurrency = db.appSettingDao().getValue(AppSettingKeys.BASE_CURRENCY) ?: updated.baseCurrencyCode
        val fx = fxConverter.convert(updated.amountMinor, updated.currencyCode, baseCurrency)
        val stamped = updated.copy(
            baseCurrencyCode = baseCurrency,
            baseAmountMinor = fx.convertedMinor,
            fxRateMicros = fx.rateMicros,
            updatedAt = DateFormatting.nowUtcIso(),
        )
        db.withTransaction {
            db.transactionDao().update(stamped.toEntity())
            if (splits != null) {
                db.transactionDao().deleteSplitsForTransaction(stamped.id)
                if (splits.isNotEmpty()) {
                    db.transactionDao().insertSplits(
                        splits.map {
                            TransactionSplitEntity(
                                id = UUID.randomUUID().toString(),
                                transactionId = stamped.id,
                                categoryId = it.categoryId,
                                amountMinor = it.amountMinor,
                                note = it.note?.trim()?.ifBlank { null },
                            )
                        }
                    )
                }
            }
        }
    }

    suspend fun duplicateTransaction(transactionId: String): TransactionRecord {
        val original = db.transactionDao().getById(transactionId)?.toDomain()
            ?: throw IllegalArgumentException("Transaction not found: $transactionId")
        val splits = fetchSplits(transactionId).map { SplitInput(it.categoryId, it.amountMinor, it.note) }
        return createTransaction(
            CreateTransactionRequest(
                type = original.type,
                accountId = original.accountId,
                amountMinor = original.amountMinor,
                currencyCode = original.currencyCode,
                counterAccountId = original.counterAccountId,
                counterAmountMinor = original.counterAmountMinor,
                counterCurrencyCode = original.counterCurrencyCode,
                feeMinor = original.feeMinor,
                categoryId = original.categoryId,
                merchant = original.merchant,
                rawMerchant = original.rawMerchant,
                note = original.note,
                occurredAtIso = DateFormatting.nowUtcIso(),
                status = TransactionStatus.POSTED,
                source = ImportSource.MANUAL,
                splits = splits,
            )
        )
    }

    suspend fun deleteTransaction(transactionId: String) {
        db.transactionDao().deleteById(transactionId)
    }

    suspend fun approvePendingReview(
        transactionId: String,
        categoryId: String?,
        merchantName: String? = null,
    ): TransactionRecord {
        val existing = db.transactionDao().getById(transactionId)?.toDomain()
            ?: throw IllegalArgumentException("Transaction not found: $transactionId")
        val updated = existing.copy(
            status = TransactionStatus.POSTED,
            categoryId = categoryId ?: existing.categoryId,
            merchant = merchantName?.trim()?.ifBlank { null } ?: existing.merchant,
            updatedAt = DateFormatting.nowUtcIso(),
        )
        db.transactionDao().update(updated.toEntity())
        return updated
    }

    /**
     * Converts an existing expense or income (e.g., an Inbox notification that was actually
     * an internal transfer between the user's own accounts) into a posted TRANSFER between
     * [fromAccountId] and [toAccountId], handling cross-currency conversion automatically.
     */
    suspend fun convertToTransfer(
        transactionId: String,
        fromAccountId: String,
        toAccountId: String,
        merchantName: String? = null,
    ): TransactionRecord {
        require(fromAccountId != toAccountId) { "Transfer source and destination accounts must differ" }
        val existing = db.transactionDao().getById(transactionId)?.toDomain()
            ?: throw IllegalArgumentException("Transaction not found: $transactionId")
        val fromAccount = db.accountDao().getById(fromAccountId)
            ?: throw IllegalArgumentException("Source account not found: $fromAccountId")
        val toAccount = db.accountDao().getById(toAccountId)
            ?: throw IllegalArgumentException("Destination account not found: $toAccountId")

        val fromAmountMinor = if (existing.currencyCode.equals(fromAccount.currencyCode, ignoreCase = true)) {
            existing.amountMinor
        } else {
            fxConverter.convert(existing.amountMinor, existing.currencyCode, fromAccount.currencyCode).convertedMinor
        }
        val toAmountMinor = if (fromAccount.currencyCode.equals(toAccount.currencyCode, ignoreCase = true)) {
            fromAmountMinor
        } else {
            fxConverter.convert(fromAmountMinor, fromAccount.currencyCode, toAccount.currencyCode).convertedMinor
        }
        val baseCurrency = db.appSettingDao().getValue(AppSettingKeys.BASE_CURRENCY) ?: existing.baseCurrencyCode
        val baseFx = fxConverter.convert(fromAmountMinor, fromAccount.currencyCode, baseCurrency)
        val nowIso = DateFormatting.nowUtcIso()

        val updated = existing.copy(
            type = TransactionType.TRANSFER,
            status = TransactionStatus.POSTED,
            accountId = fromAccount.id,
            amountMinor = fromAmountMinor,
            currencyCode = fromAccount.currencyCode,
            counterAccountId = toAccount.id,
            counterAmountMinor = toAmountMinor,
            counterCurrencyCode = toAccount.currencyCode,
            baseCurrencyCode = baseCurrency,
            baseAmountMinor = baseFx.convertedMinor,
            fxRateMicros = baseFx.rateMicros,
            categoryId = null,
            merchant = merchantName?.trim()?.ifBlank { null } ?: existing.merchant,
            updatedAt = nowIso,
        )

        db.withTransaction {
            db.transactionDao().deleteSplitsForTransaction(transactionId)
            db.transactionDao().update(updated.toEntity())
        }
        return updated
    }

    suspend fun fetchSplits(transactionId: String): List<TransactionSplitRecord> {
        return db.transactionDao().getSplitsForTransaction(transactionId).map { it.toDomain() }
    }

    /**
     * Atomically replaces all splits for a transaction.
     * Invariant: when non-empty, must have at least 2 splits, every split > 0, and
     * the exact sum of splits must equal `transaction.amountMinor`.
     */
    suspend fun replaceSplits(
        transactionId: String,
        splits: List<SplitInput>,
    ): List<TransactionSplitRecord> {
        return db.withTransaction {
            val tx = db.transactionDao().getById(transactionId)
                ?: throw IllegalArgumentException("Transaction not found: $transactionId")
            if (splits.isNotEmpty()) {
                validateSplits(tx.amountMinor, splits)
            }
            db.transactionDao().deleteSplitsForTransaction(transactionId)
            if (splits.isEmpty()) return@withTransaction emptyList()

            val entities = splits.map {
                TransactionSplitEntity(
                    id = UUID.randomUUID().toString(),
                    transactionId = transactionId,
                    categoryId = it.categoryId,
                    amountMinor = it.amountMinor,
                    note = it.note?.trim()?.ifBlank { null },
                )
            }
            db.transactionDao().insertSplits(entities)
            entities.map { it.toDomain() }
        }
    }

    fun validateSplits(totalAmountMinor: Long, splits: List<SplitInput>) {
        require(splits.size >= 2) { "Split transaction requires at least 2 parts" }
        require(splits.all { it.amountMinor > 0L }) { "Every split amount must be positive" }
        val sum = splits.fold(0L) { acc, s -> Math.addExact(acc, s.amountMinor) }
        require(sum == totalAmountMinor) {
            "Split sum ($sum) must equal transaction amount ($totalAmountMinor)"
        }
    }

    companion object {
        fun sanitizeFtsQuery(raw: String): String {
            val tokens = raw.trim()
                .split(Regex("\\s+"))
                .map { token -> token.replace(Regex("[^\\p{L}\\p{N}_-]"), "") }
                .filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return ""
            return tokens.joinToString(" ") { "$it*" }
        }
    }
}
