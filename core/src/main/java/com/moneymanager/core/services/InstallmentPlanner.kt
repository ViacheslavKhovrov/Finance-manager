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
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

data class InstallmentPlanResult(
    val debt: DebtRecord,
    val recurringRule: RecurringRuleRecord,
)

/**
 * Manages Kazakhstan installment plans (e.g., Kaspi Red / 0-0-12).
 * Creating a plan creates a Debt(kind = installment, direction = i_owe) for the full principal
 * (immediately reducing Net Worth) + a linked RecurringRule with remainingOccurrences = N.
 * Monthly spending only counts each recorded payment, and the final payment automatically settles the debt.
 */
class InstallmentPlanner(
    private val db: MoneyManagerDatabase,
    private val fxConverter: FxConverter = FxConverter(db),
) {
    suspend fun createInstallmentPlan(
        title: String,
        totalPrincipalMinor: Long,
        installmentsCount: Int,
        paymentAccountId: String,
        categoryId: String?,
        currencyCode: String,
        startDate: LocalDate = DateFormatting.todayUtc(),
        firstPaymentDate: LocalDate = startDate.plusMonths(1),
        notifyDaysBefore: Int = 2,
        note: String? = null,
    ): InstallmentPlanResult {
        require(title.isNotBlank()) { "Installment title cannot be blank" }
        require(totalPrincipalMinor > 0L) { "Principal must be positive" }
        require(installmentsCount >= 1) { "Installments count must be >= 1" }

        val monthlyPayment = BigDecimal(totalPrincipalMinor)
            .divide(BigDecimal(installmentsCount), 0, RoundingMode.HALF_EVEN)
            .longValueExact()
            .coerceAtLeast(1L)

        val nowIso = DateFormatting.nowUtcIso()
        val debtId = UUID.randomUUID().toString()
        val ruleId = UUID.randomUUID().toString()
        val dueDate = firstPaymentDate.plusMonths((installmentsCount - 1).toLong())

        val debt = DebtRecord(
            id = debtId,
            counterpartyName = title.trim(),
            kind = DebtKind.INSTALLMENT,
            direction = DebtDirection.I_OWE,
            currencyCode = currencyCode,
            principalMinor = totalPrincipalMinor,
            interestRateBps = 0,
            installmentsTotal = installmentsCount,
            monthlyPaymentMinor = monthlyPayment,
            categoryId = categoryId,
            startDate = DateFormatting.formatLocalDate(startDate),
            dueDate = DateFormatting.formatLocalDate(dueDate),
            status = DebtStatus.ACTIVE,
            note = note?.trim()?.ifBlank { null },
            createdAt = nowIso,
            updatedAt = nowIso,
        )

        val rule = RecurringRuleRecord(
            id = ruleId,
            title = title.trim(),
            type = TransactionType.EXPENSE,
            accountId = paymentAccountId,
            counterAccountId = null,
            categoryId = categoryId,
            debtId = debtId,
            amountMinor = monthlyPayment,
            currencyCode = currencyCode,
            frequency = RecurringFrequency.MONTHLY,
            intervalCount = 1,
            dayOfMonth = firstPaymentDate.dayOfMonth,
            startDate = DateFormatting.formatLocalDate(startDate),
            endDate = DateFormatting.formatLocalDate(dueDate),
            nextDueDate = DateFormatting.formatLocalDate(firstPaymentDate),
            remainingOccurrences = installmentsCount,
            autoPost = false,
            notifyDaysBefore = notifyDaysBefore,
            isSubscription = false,
            isActive = true,
            createdAt = nowIso,
            updatedAt = nowIso,
        )

        db.withTransaction {
            db.debtDao().insert(debt.toEntity())
            db.recurringRuleDao().insert(rule.toEntity())
        }
        return InstallmentPlanResult(debt, rule)
    }

    suspend fun recordInstallmentPayment(
        debtId: String,
        overrideAmountMinor: Long? = null,
        paymentDate: LocalDate = DateFormatting.todayUtc(),
    ): TransactionRecord {
        val nowIso = DateFormatting.nowUtcIso()
        return db.withTransaction {
            val debt = db.debtDao().getById(debtId)
                ?: throw IllegalArgumentException("Installment debt not found: $debtId")
            val rule = db.recurringRuleDao().getByDebtId(debtId)
                ?: throw IllegalArgumentException("Recurring rule not found for installment: $debtId")
            val currentRemaining = (db.debtDao().getBalanceById(debtId)?.remainingMinor ?: debt.principalMinor)
                .coerceAtLeast(0L)
            require(currentRemaining > 0L) { "Installment is already paid off" }

            val remainingCount = rule.remainingOccurrences ?: 1
            val paymentAmount = when {
                overrideAmountMinor != null -> overrideAmountMinor
                remainingCount <= 1 -> currentRemaining
                else -> minOf(rule.amountMinor, currentRemaining)
            }
            require(paymentAmount > 0L) { "Payment amount must be positive" }

            val baseCurrency = db.appSettingDao().getValue(AppSettingKeys.BASE_CURRENCY) ?: CurrencyCode.KZT
            val fx = fxConverter.convert(paymentAmount, debt.currencyCode, baseCurrency)

            val tx = TransactionEntity(
                id = UUID.randomUUID().toString(),
                type = TransactionType.EXPENSE.dbValue,
                status = TransactionStatus.POSTED.dbValue,
                accountId = rule.accountId,
                amountMinor = paymentAmount,
                currencyCode = debt.currencyCode,
                baseCurrencyCode = baseCurrency,
                baseAmountMinor = fx.convertedMinor,
                fxRateMicros = fx.rateMicros,
                categoryId = debt.categoryId ?: rule.categoryId,
                merchant = debt.counterpartyName,
                rawMerchant = debt.counterpartyName,
                note = "Installment payment",
                occurredAt = DateFormatting.middayUtcIso(paymentDate),
                debtId = debtId,
                debtEffect = DebtEffect.REPAYMENT.dbValue,
                recurringRuleId = rule.id,
                source = ImportSource.RECURRING.dbValue,
                createdAt = nowIso,
                updatedAt = nowIso,
            )
            db.transactionDao().insert(tx)

            val newRemainingBalance = (currentRemaining - paymentAmount).coerceAtLeast(0L)
            val newOccurrences = (remainingCount - 1).coerceAtLeast(0)
            val isFinished = newRemainingBalance == 0L || newOccurrences == 0

            val nextDue = DateFormatting.advanceRecurringDate(
                currentDueDate = DateFormatting.parseLocalDate(rule.nextDueDate),
                frequency = RecurringFrequency.fromDb(rule.frequency),
                intervalCount = rule.intervalCount,
                preferredDayOfMonth = rule.dayOfMonth,
            )

            db.recurringRuleDao().update(
                rule.copy(
                    nextDueDate = DateFormatting.formatLocalDate(nextDue),
                    remainingOccurrences = newOccurrences,
                    isActive = if (isFinished) 0 else 1,
                    updatedAt = nowIso,
                )
            )

            if (isFinished) {
                db.debtDao().updateStatus(debtId, DebtStatus.SETTLED.dbValue, nowIso)
            }

            tx.toDomain()
        }
    }
}
