package com.moneymanager.core.services

import androidx.room.withTransaction
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.RecurringFrequency
import com.moneymanager.core.domain.RecurringRuleRecord
import com.moneymanager.core.domain.TransactionRecord
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.TransactionEntity
import com.moneymanager.core.persistence.toDomain
import com.moneymanager.core.persistence.toEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

data class SubscriptionCostSummary(
    val monthlyTotalBaseMinor: Long,
    val yearlyTotalBaseMinor: Long,
    val baseCurrencyCode: String,
    val activeCount: Int,
)

class RecurringService(
    private val db: MoneyManagerDatabase,
    private val fxConverter: FxConverter = FxConverter(db),
) {
    fun observeAll(): Flow<List<RecurringRuleRecord>> {
        return db.recurringRuleDao().observeAll().map { list -> list.map { it.toDomain() } }
    }

    fun observeSubscriptions(): Flow<List<RecurringRuleRecord>> {
        return db.recurringRuleDao().observeAll().map { list ->
            list.filter { it.isSubscription == 1 && it.debtId == null }.map { it.toDomain() }
        }
    }

    suspend fun createRule(
        title: String,
        type: TransactionType,
        accountId: String,
        amountMinor: Long,
        currencyCode: String,
        frequency: RecurringFrequency = RecurringFrequency.MONTHLY,
        intervalCount: Int = 1,
        nextDueDate: LocalDate = DateFormatting.todayUtc(),
        categoryId: String? = null,
        counterAccountId: String? = null,
        dayOfMonth: Int? = nextDueDate.dayOfMonth,
        notifyDaysBefore: Int = 1,
        isSubscription: Boolean = true,
        autoPost: Boolean = false,
    ): RecurringRuleRecord {
        require(title.isNotBlank()) { "Title cannot be blank" }
        require(amountMinor > 0L) { "Amount must be positive" }
        val nowIso = DateFormatting.nowUtcIso()
        val record = RecurringRuleRecord(
            id = UUID.randomUUID().toString(),
            title = title.trim(),
            type = type,
            accountId = accountId,
            counterAccountId = counterAccountId,
            categoryId = categoryId,
            debtId = null,
            amountMinor = amountMinor,
            currencyCode = currencyCode,
            frequency = frequency,
            intervalCount = intervalCount.coerceAtLeast(1),
            dayOfMonth = dayOfMonth?.coerceIn(1, 31),
            startDate = DateFormatting.formatLocalDate(nextDueDate),
            endDate = null,
            nextDueDate = DateFormatting.formatLocalDate(nextDueDate),
            remainingOccurrences = null,
            autoPost = autoPost,
            notifyDaysBefore = notifyDaysBefore.coerceAtLeast(0),
            isSubscription = isSubscription,
            isActive = true,
            createdAt = nowIso,
            updatedAt = nowIso,
        )
        db.recurringRuleDao().insert(record.toEntity())
        return record
    }

    suspend fun updateRule(rule: RecurringRuleRecord) {
        db.recurringRuleDao().update(rule.copy(updatedAt = DateFormatting.nowUtcIso()).toEntity())
    }

    suspend fun deleteRule(ruleId: String) {
        db.recurringRuleDao().deleteById(ruleId)
    }

    /**
     * Logs a payment for the recurring rule / subscription and advances `nextDueDate`
     * using end-of-month clamping.
     */
    suspend fun logPayment(
        ruleId: String,
        paymentDate: LocalDate = DateFormatting.todayUtc(),
    ): TransactionRecord {
        val nowIso = DateFormatting.nowUtcIso()
        return db.withTransaction {
            val rule = db.recurringRuleDao().getById(ruleId)
                ?: throw IllegalArgumentException("Recurring rule not found: $ruleId")
            val baseCurrency = db.appSettingDao().getValue(AppSettingKeys.BASE_CURRENCY) ?: CurrencyCode.KZT
            val fx = fxConverter.convert(rule.amountMinor, rule.currencyCode, baseCurrency)

            val tx = TransactionEntity(
                id = UUID.randomUUID().toString(),
                type = rule.type,
                status = TransactionStatus.POSTED.dbValue,
                accountId = rule.accountId,
                amountMinor = rule.amountMinor,
                currencyCode = rule.currencyCode,
                counterAccountId = rule.counterAccountId,
                counterAmountMinor = if (rule.type == TransactionType.TRANSFER.dbValue) rule.amountMinor else null,
                counterCurrencyCode = if (rule.type == TransactionType.TRANSFER.dbValue) rule.currencyCode else null,
                baseCurrencyCode = baseCurrency,
                baseAmountMinor = fx.convertedMinor,
                fxRateMicros = fx.rateMicros,
                categoryId = rule.categoryId,
                merchant = rule.title,
                rawMerchant = rule.title,
                note = if (rule.isSubscription == 1) "Subscription payment" else "Recurring payment",
                occurredAt = DateFormatting.middayUtcIso(paymentDate),
                debtId = rule.debtId,
                recurringRuleId = rule.id,
                source = ImportSource.RECURRING.dbValue,
                createdAt = nowIso,
                updatedAt = nowIso,
            )
            db.transactionDao().insert(tx)

            val nextDate = DateFormatting.advanceRecurringDate(
                currentDueDate = DateFormatting.parseLocalDate(rule.nextDueDate),
                frequency = RecurringFrequency.fromDb(rule.frequency),
                intervalCount = rule.intervalCount,
                preferredDayOfMonth = rule.dayOfMonth,
            )
            val remaining = rule.remainingOccurrences?.let { (it - 1).coerceAtLeast(0) }
            val stillActive = remaining == null || remaining > 0

            db.recurringRuleDao().update(
                rule.copy(
                    nextDueDate = DateFormatting.formatLocalDate(nextDate),
                    remainingOccurrences = remaining,
                    isActive = if (stillActive) 1 else 0,
                    updatedAt = nowIso,
                )
            )

            tx.toDomain()
        }
    }

    suspend fun computeSubscriptionCostSummary(baseCurrencyCode: String? = null): SubscriptionCostSummary {
        val base = baseCurrencyCode ?: db.appSettingDao().getValue(AppSettingKeys.BASE_CURRENCY) ?: CurrencyCode.KZT
        val subs = db.recurringRuleDao().getAll()
            .filter { it.isActive == 1 && it.isSubscription == 1 && it.debtId == null }

        var monthlyTotal = 0L
        for (sub in subs) {
            val amountInBase = fxConverter.convert(sub.amountMinor, sub.currencyCode, base).convertedMinor
            val interval = BigDecimal(sub.intervalCount.coerceAtLeast(1))
            val monthlyEquivalent = when (RecurringFrequency.fromDb(sub.frequency)) {
                RecurringFrequency.DAILY -> BigDecimal(amountInBase).multiply(BigDecimal(30)).divide(interval, 0, RoundingMode.HALF_EVEN).longValueExact()
                RecurringFrequency.WEEKLY -> BigDecimal(amountInBase).multiply(BigDecimal("4.333333")).divide(interval, 0, RoundingMode.HALF_EVEN).longValueExact()
                RecurringFrequency.MONTHLY -> BigDecimal(amountInBase).divide(interval, 0, RoundingMode.HALF_EVEN).longValueExact()
                RecurringFrequency.YEARLY -> BigDecimal(amountInBase).divide(interval.multiply(BigDecimal(12)), 0, RoundingMode.HALF_EVEN).longValueExact()
                RecurringFrequency.CUSTOM_DAYS -> BigDecimal(amountInBase).multiply(BigDecimal(30)).divide(interval, 0, RoundingMode.HALF_EVEN).longValueExact()
            }
            monthlyTotal = Math.addExact(monthlyTotal, monthlyEquivalent)
        }

        val yearlyTotal = Math.multiplyExact(monthlyTotal, 12L)
        return SubscriptionCostSummary(
            monthlyTotalBaseMinor = monthlyTotal,
            yearlyTotalBaseMinor = yearlyTotal,
            baseCurrencyCode = base,
            activeCount = subs.size,
        )
    }
}
