package com.moneymanager.core.ai

import com.moneymanager.core.services.AnalyticsSnapshot
import kotlinx.serialization.Serializable

enum class AiLanguage {
    EN,
    RU,
}

enum class AiEngineMode(val dbValue: String) {
    BUILTIN_GEMINI("builtin_gemini"),
    DETERMINISTIC("deterministic"),
    ON_DEVICE_NANO("gemini_nano"),
    CLOUD_BYOK("cloud_byok");

    companion object {
        fun fromDb(value: String?): AiEngineMode =
            entries.firstOrNull { it.dbValue == value } ?: BUILTIN_GEMINI
    }
}

enum class GeminiModelOption(
    val modelId: String,
    val displayName: String,
    val shortName: String,
) {
    HYDROGEN(
        modelId = "gemini-4-hydrogen",
        displayName = "Gemini 4 Hydrogen",
        shortName = "4 Hydrogen",
    ),
    HELIUM(
        modelId = "gemini-4-helium",
        displayName = "Gemini 4 Helium",
        shortName = "4 Helium",
    ),
    NEON(
        modelId = "gemini-4-neon",
        displayName = "Gemini 4 Neon",
        shortName = "4 Neon",
    ),
    ARGON(
        modelId = "gemini-4-argon",
        displayName = "Gemini 4 Argon",
        shortName = "4 Argon",
    );

    companion object {
        fun fromDb(value: String?): GeminiModelOption =
            entries.firstOrNull { it.modelId == value } ?: HYDROGEN
    }
}

enum class GeminiThinkingEffort(val dbValue: String) {
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high");

    companion object {
        fun fromDb(value: String?): GeminiThinkingEffort =
            entries.firstOrNull { it.dbValue == value } ?: LOW
    }
}

@Serializable
data class AiChartBar(
    val label: String,
    val amountMinor: Long,
    val sharePct: Int,
    val colorHex: String,
)

@Serializable
data class AiMiniChart(
    val title: String,
    val currencyCode: String,
    val bars: List<AiChartBar>,
)

data class AiInsightItem(
    val id: String,
    val title: String,
    val body: String,
    val severity: InsightSeverity,
    val metricBadge: String? = null,
)

enum class InsightSeverity {
    INFO,
    WARNING,
    POSITIVE,
}

@Serializable
data class SavedAiReport(
    val id: String,
    val title: String,
    val periodLabel: String,
    val summary: String,
    val bodyMarkdown: String,
    val highlights: List<String> = emptyList(),
    val chart: AiMiniChart? = null,
    val createdAtIso: String,
    val providerLabel: String,
)

@Serializable
data class AiBudgetDraft(
    val name: String,
    val categoryId: String? = null,
    val categoryName: String? = null,
    val limitMinor: Long,
    val currencyCode: String,
    val periodType: String = "monthly",
    val rolloverEnabled: Boolean = false,
    val rationale: String = "",
)

data class AiResponse(
    val text: String,
    val chart: AiMiniChart? = null,
    val providerLabel: String,
    val isPrivateOnDevice: Boolean = true,
    val savedReportDraft: SavedAiReport? = null,
    val budgetDrafts: List<AiBudgetDraft> = emptyList(),
)

interface FinanceAiProvider {
    val providerId: String
    val displayName: String

    suspend fun isAvailable(): Boolean

    suspend fun answer(
        question: String,
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
    ): AiResponse

    suspend fun generateInsights(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
    ): List<AiInsightItem>
}
