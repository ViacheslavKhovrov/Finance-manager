package com.moneymanager.core.services

import com.moneymanager.core.domain.BudgetPeriodType
import com.moneymanager.core.domain.BudgetRecord
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.toDomain
import com.moneymanager.core.persistence.toEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.util.UUID

class BudgetService(private val db: MoneyManagerDatabase) {
    fun observeActiveBudgets(): Flow<List<BudgetRecord>> {
        return db.budgetDao().observeActive().map { list -> list.map { it.toDomain() } }
    }

    suspend fun createBudget(
        name: String,
        categoryId: String?,
        currencyCode: String,
        limitMinor: Long,
        periodType: BudgetPeriodType = BudgetPeriodType.MONTHLY,
        startDate: LocalDate = DateFormatting.todayUtc().withDayOfMonth(1),
        endDate: LocalDate? = null,
        rolloverEnabled: Boolean = false,
        alertThresholdPct: Int = 80,
    ): BudgetRecord {
        require(name.isNotBlank()) { "Budget name cannot be blank" }
        require(limitMinor > 0L) { "Budget limit must be positive" }
        val nowIso = DateFormatting.nowUtcIso()
        val record = BudgetRecord(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            categoryId = categoryId,
            currencyCode = currencyCode,
            limitMinor = limitMinor,
            periodType = periodType,
            startDate = DateFormatting.formatLocalDate(startDate),
            endDate = endDate?.let { DateFormatting.formatLocalDate(it) },
            rolloverEnabled = rolloverEnabled,
            alertThresholdPct = alertThresholdPct.coerceIn(1, 100),
            isActive = true,
            createdAt = nowIso,
            updatedAt = nowIso,
        )
        db.budgetDao().insert(record.toEntity())
        return record
    }

    suspend fun updateBudget(budget: BudgetRecord) {
        db.budgetDao().update(budget.copy(updatedAt = DateFormatting.nowUtcIso()).toEntity())
    }

    suspend fun deleteBudget(budgetId: String) {
        db.budgetDao().deleteById(budgetId)
    }
}
