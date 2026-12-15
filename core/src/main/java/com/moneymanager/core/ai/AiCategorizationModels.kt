package com.moneymanager.core.ai

import com.moneymanager.core.domain.CategoryKind
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.persistence.TransactionEntity

/**
 * A cluster of uncategorized transactions sharing the same [TransactionType] and normalized merchant key,
 * allowing an entire year of bank statements (hundreds or thousands of rows) to be categorized
 * accurately in just a few Gemini 4 Hydrogen requests.
 */
data class MerchantCategorizationGroup(
    val groupKey: String,
    val transactionType: TransactionType,
    val displayMerchant: String,
    val sampleNote: String?,
    val transactionIds: List<String>,
    val totalAmountMinor: Long,
    val currencyCode: String,
)

data class AiCategorizationProgress(
    val isRunning: Boolean = false,
    val processedTransactions: Int = 0,
    val totalTransactions: Int = 0,
    val categorizedTransactions: Int = 0,
    val processedChunks: Int = 0,
    val totalChunks: Int = 0,
    val scopeBatchId: String? = null,
) {
    val fraction: Float
        get() = if (totalTransactions <= 0) 0f
        else (processedTransactions.toFloat() / totalTransactions.toFloat()).coerceIn(0f, 1f)
}

object AiCategorizationGrouper {
    private val whitespaceRegex = Regex("\\s+")
    private val trailingPunctRegex = Regex("[.,;:*#!?\"'()\\[\\]]+$")

    fun normalizeMerchantKey(raw: String): String {
        val cleaned = raw
            .lowercase()
            .replace(whitespaceRegex, " ")
            .trim()
            .replace(trailingPunctRegex, "")
            .trim()
        return cleaned.ifBlank { "__empty__" }
    }

    fun groupTransactions(entities: List<TransactionEntity>): List<MerchantCategorizationGroup> {
        val grouped = linkedMapOf<String, MutableList<TransactionEntity>>()
        for (entity in entities) {
            if (entity.categoryId != null) continue
            val type = TransactionType.fromDb(entity.type)
            if (type != TransactionType.EXPENSE && type != TransactionType.INCOME) continue

            val labelSource = entity.merchant?.takeIf { it.isNotBlank() }
                ?: entity.rawMerchant?.takeIf { it.isNotBlank() }
                ?: entity.note?.takeIf { it.isNotBlank() }
                ?: type.dbValue
            val key = "${type.dbValue}|${normalizeMerchantKey(labelSource)}"
            grouped.getOrPut(key) { mutableListOf() }.add(entity)
        }

        return grouped.entries.map { (key, list) ->
            val first = list.first()
            val type = TransactionType.fromDb(first.type)
            val displayMerchant = first.merchant?.takeIf { it.isNotBlank() }
                ?: first.rawMerchant?.takeIf { it.isNotBlank() }
                ?: first.note?.takeIf { it.isNotBlank() }
                ?: type.dbValue
            val sampleNote = list.firstNotNullOfOrNull { it.note?.takeIf(String::isNotBlank) }
            MerchantCategorizationGroup(
                groupKey = key,
                transactionType = type,
                displayMerchant = displayMerchant.take(80),
                sampleNote = sampleNote?.take(80),
                transactionIds = list.map { it.id },
                totalAmountMinor = list.sumOf { it.amountMinor },
                currencyCode = first.currencyCode,
            )
        }.sortedByDescending { it.transactionIds.size }
    }

    /**
     * Filters raw AI `(groupKey -> categoryId)` outputs so every returned category:
     * 1) exists in [categories] (also tolerating exact case-insensitive category name match), and
     * 2) strictly matches [CategoryKind.EXPENSE] for expenses and [CategoryKind.INCOME] for incomes.
     */
    fun validateAssignments(
        rawAssignments: Map<String, String>,
        groupsByKey: Map<String, MerchantCategorizationGroup>,
        categories: List<CategoryRecord>,
    ): Map<String, String> {
        val byId = categories.associateBy { it.id }
        val byLowerName = categories.groupBy { it.name.trim().lowercase() }

        val valid = linkedMapOf<String, String>()
        for ((groupKey, rawCategoryRef) in rawAssignments) {
            val group = groupsByKey[groupKey] ?: continue
            val expectedKind = when (group.transactionType) {
                TransactionType.EXPENSE -> CategoryKind.EXPENSE
                TransactionType.INCOME -> CategoryKind.INCOME
                else -> continue
            }
            val cleanedRef = rawCategoryRef.trim()
            if (cleanedRef.isBlank()) continue

            val matched = byId[cleanedRef]?.takeIf { it.kind == expectedKind }
                ?: byLowerName[cleanedRef.lowercase()]?.firstOrNull { it.kind == expectedKind }
            if (matched != null) {
                valid[groupKey] = matched.id
            }
        }
        return valid
    }
}
