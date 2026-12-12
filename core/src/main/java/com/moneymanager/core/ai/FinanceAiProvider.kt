package com.moneymanager.core.ai

import com.moneymanager.core.services.AnalyticsSnapshot

enum class AiLanguage {
    EN,
    RU,
}

enum class AiEngineMode(val dbValue: String) {
    DETERMINISTIC("deterministic"),
    ON_DEVICE_NANO("gemini_nano"),
    CLOUD_BYOK("cloud_byok");

    companion object {
        fun fromDb(value: String?): AiEngineMode =
            entries.firstOrNull { it.dbValue == value } ?: DETERMINISTIC
    }
}

data class AiChartBar(
    val label: String,
    val amountMinor: Long,
    val sharePct: Int,
    val colorHex: String,
)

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

data class AiResponse(
    val text: String,
    val chart: AiMiniChart? = null,
    val providerLabel: String,
    val isPrivateOnDevice: Boolean = true,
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
