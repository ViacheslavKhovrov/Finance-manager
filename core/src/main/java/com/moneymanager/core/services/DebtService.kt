package com.moneymanager.core.services

import androidx.room.withTransaction
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.DebtDirection
import com.moneymanager.core.domain.DebtEffect
import com.moneymanager.core.domain.DebtKind
import com.moneymanager.core.domain.DebtRecord
import com.moneymanager.core.domain.DebtStatus
import com.moneymanager.core.domain.DebtWithBalance
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.TransactionRecord
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.TransactionEntity
import com.moneymanager.core.persistence.toDomain
import com.moneymanager.core.persistence.toEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.LocalDate
import java.util.UUID

class DebtService(
    private val db: MoneyManagerDatabase,
    private val fxConverter: FxConverter = FxConverter(db),
) {
    fun observeDebtsWithBalances(): Flow<List<DebtWithBalance>> {
        return combine(
            db.debtDao().observeAll(),
            db.debtDao().observeBalances(),
            db.recurringRuleDao().observeAll(),
        ) { debts, balances, rules ->
            val balById = balances.associateBy { it.debtId }
            val ruleByDebt = rules.filter { it.debtId != null }.associateBy { it.debtId!! }
            debts.map { d ->
                DebtWithBalance(
                    debt = d.toDomain(),
                    remainingMinor = (balById[d.id]?.remainingMinor ?: d.principalMinor).coerceAtLeast(0L),
                    linkedRule = ruleByDebt[d.id]?.toDomain(),
                )
            }
        }
    }

    suspend fun getDebtsWithBalances(): List<DebtWithBalance> {
        val debts = db.debtDao().getAll()
        val balById = db.debtDao().getAllBalances().associateBy { it.debtId }
        val ruleByDebt = db.recurringRuleDao().getAll().filter { it.debtId != null }.associateBy { it.debtId!! }
        return debts.map { d ->
            DebtWithBalance(
                debt = d.toDomain(),
                remainingMinor = (balById[d.id]?.remainingMinor ?: d.principalMinor).coerceAtLeast(0L),
                linkedRule = ruleByDebt[d.id]?.toDomain(),
            )
        }
    }

    suspend fun createLoan(
        counterpartyName: String,
        direction: DebtDirection,
        principalMinor: Long,
        currencyCode: String,
        startDate: LocalDate = DateFormatting.todayUtc(),
        dueDate: LocalDate? = null,
        interestRateBps: Int = 0,
        note: String? = null,
    ): DebtRecord {
        require(counterpartyName.isNotBlank()) { "Counterparty name cannot be blank" }
        require(principalMinor > 0L) { "Principal must be positive" }
        val nowIso = DateFormatting.nowUtcIso()
        val record = DebtRecord(
            id = UUID.randomUUID().toString(),
            counterpartyName = counterpartyName.trim(),
            kind = DebtKind.LOAN,
            direction = direction,
            currencyCode = currencyCode,
            principalMinor = principalMinor,
            interestRateBps = interestRateBps.coerceAtLeast(0),
            startDate = DateFormatting.formatLocalDate(startDate),
            dueDate = dueDate?.let { DateFormatting.formatLocalDate(it) },
            status = DebtStatus.ACTIVE,
            note = note?.trim()?.ifBlank { null },
            createdAt = nowIso,
            updatedAt = nowIso,
        )
        db.debtDao().insert(record.toEntity())
        return record
    }

    suspend fun recordRepayment(
        debtId: String,
        accountId: String,
        amountMinor: Long,
        occurredAtIso: String = DateFormatting.nowUtcIso(),
        note: String? = null,
    ): TransactionRecord {
        require(amountMinor > 0L) { "Repayment amount must be positive" }
        val nowIso = DateFormatting.nowUtcIso()
        return db.withTransaction {
            val debt = db.debtDao().getById(debtId)
                ?: throw IllegalArgumentException("Debt not found: $debtId")
            val currentRemaining = (db.debtDao().getBalanceById(debtId)?.remainingMinor ?: debt.principalMinor)
                .coerceAtLeast(0L)
            val baseCurrency = db.appSettingDao().getValue(AppSettingKeys.BASE_CURRENCY) ?: CurrencyCode.KZT
            val fx = fxConverter.convert(amountMinor, debt.currencyCode, baseCurrency)

            val txType = if (debt.direction == DebtDirection.I_OWE.dbValue) {
                TransactionType.EXPENSE
            } else {
                TransactionType.INCOME
            }

            val tx = TransactionEntity(
                id = UUID.randomUUID().toString(),
                type = txType.dbValue,
                status = TransactionStatus.POSTED.dbValue,
                accountId = accountId,
                amountMinor = amountMinor,
                currencyCode = debt.currencyCode,
                baseCurrencyCode = baseCurrency,
                baseAmountMinor = fx.convertedMinor,
                fxRateMicros = fx.rateMicros,
                categoryId = debt.categoryId,
                merchant = debt.counterpartyName,
                rawMerchant = debt.counterpartyName,
                note = note?.trim()?.ifBlank { null } ?: "Debt repayment",
                occurredAt = occurredAtIso,
                debtId = debtId,
                debtEffect = DebtEffect.REPAYMENT.dbValue,
                source = ImportSource.MANUAL.dbValue,
                createdAt = nowIso,
                updatedAt = nowIso,
            )
            db.transactionDao().insert(tx)

            if (amountMinor >= currentRemaining) {
                db.debtDao().updateStatus(debtId, DebtStatus.SETTLED.dbValue, nowIso)
            }
            tx.toDomain()
        }
    }

    suspend fun settleDebt(debtId: String) {
        val nowIso = DateFormatting.nowUtcIso()
        db.withTransaction {
            db.debtDao().updateStatus(debtId, DebtStatus.SETTLED.dbValue, nowIso)
            val linkedRule = db.recurringRuleDao().getByDebtId(debtId)
            if (linkedRule != null) {
                db.recurringRuleDao().update(linkedRule.copy(isActive = 0, updatedAt = nowIso))
            }
        }
    }

    suspend fun forgiveDebt(debtId: String) {
        db.debtDao().updateStatus(debtId, DebtStatus.FORGIVEN.dbValue, DateFormatting.nowUtcIso())
    }

    suspend fun deleteDebt(debtId: String) {
        db.debtDao().deleteById(debtId)
    }
}
