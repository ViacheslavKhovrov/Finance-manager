package com.moneymanager.core.ai

import com.moneymanager.core.domain.CategoryKind
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

/**
 * Parses structured action payloads embedded by the AI assistant (for saving reports and creating
 * budgets) and handles clean streaming holdback so raw delimiter tags never flicker in the UI.
 */
object AiActionParser {

    const val ACTION_BLOCK_START = "<<<MONEY_MANAGER_ACTION>>>"
    const val ACTION_BLOCK_END = "<<<END_ACTION>>>"

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Serializable
    internal data class ChatActionEnvelope(
        val saveReport: ReportActionPayload? = null,
        val createBudgets: List<BudgetActionPayload> = emptyList(),
    )

    @Serializable
    internal data class ReportActionPayload(
        val title: String = "",
        val periodLabel: String = "",
        val summary: String = "",
        val bodyMarkdown: String = "",
        val highlights: List<String> = emptyList(),
    )

    @Serializable
    data class BudgetActionPayload(
        val name: String = "",
        val categoryId: String? = null,
        val categoryName: String? = null,
        val limitMajor: JsonPrimitive? = null,
        val periodType: String = "monthly",
        val rolloverEnabled: Boolean = false,
        val rationale: String = "",
    )

    data class ParsedAiChatActions(
        val visibleText: String,
        val reportDraft: SavedAiReport?,
        val budgetDrafts: List<AiBudgetDraft>,
    )

    /**
     * Strips any complete or in-progress `<<<MONEY_MANAGER_ACTION>>>` block while streaming chunks
     * so users only ever see clean readable Markdown.
     */
    fun stripActionBlockForStreaming(raw: String): String {
        val startIdx = raw.indexOf(ACTION_BLOCK_START)
        if (startIdx >= 0) {
            return raw.substring(0, startIdx).trimEnd()
        }
        // Hold back a trailing partial prefix of ACTION_BLOCK_START (e.g. "<<<MONEY_MAN")
        val maxCheck = minOf(raw.length, ACTION_BLOCK_START.length - 1)
        for (len in maxCheck downTo 3) {
            val suffix = raw.substring(raw.length - len)
            if (ACTION_BLOCK_START.startsWith(suffix)) {
                return raw.substring(0, raw.length - len).trimEnd()
            }
        }
        return raw
    }

    /**
     * Extracts optional saveReport / createBudgets actions from a finished chat response and returns
     * the clean visible chat Markdown alongside validated domain drafts.
     */
    fun extractActions(
        raw: String,
        currencyCode: String,
        categories: List<CategoryRecord>,
        providerLabel: String,
        fallbackPeriodLabel: String,
        fallbackChart: AiMiniChart? = null,
    ): ParsedAiChatActions {
        val startIdx = raw.indexOf(ACTION_BLOCK_START)
        if (startIdx < 0) {
            return ParsedAiChatActions(
                visibleText = raw.trim(),
                reportDraft = null,
                budgetDrafts = emptyList(),
            )
        }

        val visibleBefore = raw.substring(0, startIdx).trim()
        val afterStart = startIdx + ACTION_BLOCK_START.length
        val endIdx = raw.indexOf(ACTION_BLOCK_END, startIndex = afterStart)
        val rawPayload = if (endIdx >= 0) {
            raw.substring(afterStart, endIdx)
        } else {
            raw.substring(afterStart)
        }
        val visibleAfter = if (endIdx >= 0) {
            raw.substring(endIdx + ACTION_BLOCK_END.length).trim()
        } else {
            ""
        }
        val cleanVisible = listOf(visibleBefore, visibleAfter)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
            .trim()

        val cleanedJson = stripCodeFence(rawPayload)
        val envelope = runCatching {
            lenientJson.decodeFromString<ChatActionEnvelope>(cleanedJson)
        }.getOrNull() ?: return ParsedAiChatActions(
            visibleText = cleanVisible.ifBlank { raw.substring(0, startIdx).trim() },
            reportDraft = null,
            budgetDrafts = emptyList(),
        )

        val reportDraft = envelope.saveReport?.let { rp ->
            val title = rp.title.trim().takeIf { it.isNotBlank() }
            val body = rp.bodyMarkdown.trim().ifBlank { cleanVisible }
            if (title != null && body.isNotBlank()) {
                SavedAiReport(
                    id = UUID.randomUUID().toString(),
                    title = title.take(120),
                    periodLabel = rp.periodLabel.trim().ifBlank { fallbackPeriodLabel }.take(60),
                    summary = rp.summary.trim().ifBlank { extractFirstSummarySentence(body) }.take(280),
                    bodyMarkdown = body,
                    highlights = rp.highlights.map { it.trim() }.filter { it.isNotBlank() }.take(6),
                    chart = fallbackChart,
                    createdAtIso = DateFormatting.nowUtcIso(),
                    providerLabel = providerLabel,
                )
            } else null
        }

        val budgetDrafts = envelope.createBudgets.mapNotNull { bp ->
            toBudgetDraft(bp, currencyCode, categories)
        }

        return ParsedAiChatActions(
            visibleText = cleanVisible,
            reportDraft = reportDraft,
            budgetDrafts = budgetDrafts,
        )
    }

    fun toBudgetDraft(
        payload: BudgetActionPayload,
        currencyCode: String,
        categories: List<CategoryRecord>,
    ): AiBudgetDraft? {
        val majorDecimal = parseMajorDecimal(payload.limitMajor) ?: return null
        val limitMinor = majorToMinor(majorDecimal, currencyCode) ?: return null
        if (limitMinor <= 0L) return null

        val matchedCategory = resolveExpenseCategory(
            categoryId = payload.categoryId,
            categoryName = payload.categoryName ?: payload.name,
            categories = categories,
        )
        val finalName = payload.name.trim()
            .ifBlank { matchedCategory?.name.orEmpty() }
            .ifBlank { return null }
            .take(80)
        val normalizedPeriod = if (payload.periodType.equals("weekly", ignoreCase = true)) {
            "weekly"
        } else {
            "monthly"
        }

        return AiBudgetDraft(
            name = finalName,
            categoryId = matchedCategory?.id,
            categoryName = matchedCategory?.name ?: payload.categoryName?.trim()?.takeIf { it.isNotBlank() },
            limitMinor = limitMinor,
            currencyCode = currencyCode,
            periodType = normalizedPeriod,
            rolloverEnabled = payload.rolloverEnabled,
            rationale = payload.rationale.trim().take(200),
        )
    }

    fun resolveExpenseCategory(
        categoryId: String?,
        categoryName: String?,
        categories: List<CategoryRecord>,
    ): CategoryRecord? {
        val expenseCategories = categories.filter { it.kind == CategoryKind.EXPENSE }
        val cleanId = categoryId?.trim()?.takeIf {
            it.isNotBlank() && !it.equals("null", ignoreCase = true) && !it.equals("all", ignoreCase = true)
        }
        if (cleanId != null) {
            expenseCategories.firstOrNull { it.id == cleanId }?.let { return it }
            categories.firstOrNull { it.id == cleanId }?.let { return it }
        }

        val cleanName = categoryName?.trim()?.lowercase()?.takeIf {
            it.isNotBlank() &&
                it != "null" &&
                it != "all" &&
                it != "all categories" &&
                it != "все категории" &&
                it != "общий" &&
                it != "overall"
        } ?: return null

        expenseCategories.firstOrNull { it.name.trim().lowercase() == cleanName }?.let { return it }
        expenseCategories.firstOrNull {
            val candidate = it.name.trim().lowercase()
            candidate.contains(cleanName) || cleanName.contains(candidate)
        }?.let { return it }

        val queryTokens = cleanName.split(" ", "/", "&", "-", ",").filter { it.length >= 4 }
        if (queryTokens.isNotEmpty()) {
            expenseCategories.firstOrNull { cat ->
                val catLower = cat.name.trim().lowercase()
                queryTokens.any { token -> catLower.contains(token) }
            }?.let { return it }
        }
        return null
    }

    fun majorToMinor(majorValue: BigDecimal, currencyCode: String): Long? {
        if (majorValue <= BigDecimal.ZERO) return null
        val exponent = CurrencyCode.exponentFor(currencyCode)
        return runCatching {
            majorValue
                .movePointRight(exponent)
                .setScale(0, RoundingMode.HALF_EVEN)
                .longValueExact()
        }.getOrNull()
    }

    fun parseMajorDecimal(primitive: JsonPrimitive?): BigDecimal? {
        if (primitive == null) return null
        val raw = primitive.content.trim()
            .replace(" ", "")
            .replace("\u00A0", "")
            .replace(",", ".")
            .replace(Regex("""[^0-9.\-]"""), "")
        if (raw.isBlank()) return null
        return runCatching { BigDecimal(raw) }.getOrNull()
    }

    fun stripCodeFence(text: String): String {
        val trimmed = text.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        val withoutStart = if (firstNewline >= 0) trimmed.substring(firstNewline + 1) else trimmed.removePrefix("```")
        return withoutStart.trim().removeSuffix("```").trim()
    }

    fun extractFirstSummarySentence(markdown: String): String {
        val plain = markdown
            .replace(Regex("""^#{1,4}\s+""", RegexOption.MULTILINE), "")
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
            .lineSequence()
            .map { it.trim().removePrefix("- ").removePrefix("* ").removePrefix("• ") }
            .filter { it.isNotBlank() && !it.startsWith("|") && !it.startsWith("---") }
            .take(2)
            .joinToString(" ")
        return plain.take(220)
    }
}
