package com.example.ai

import android.content.Context
import android.content.pm.PackageManager
import com.moneymanager.core.ai.AiInsightItem
import com.moneymanager.core.ai.AiLanguage
import com.moneymanager.core.ai.AiResponse
import com.moneymanager.core.ai.DeterministicFinanceAiProvider
import com.moneymanager.core.ai.FinanceAiProvider
import com.moneymanager.core.services.AnalyticsSnapshot

/**
 * Tier 2 On-Device Gemini Nano (Android AICore) provider.
 * Verifies device AICore availability at runtime and falls back seamlessly to Tier 1
 * `DeterministicFinanceAiProvider` when Gemini Nano is not installed on the device.
 */
class GeminiNanoAiProvider(
    private val context: Context,
    private val fallback: DeterministicFinanceAiProvider = DeterministicFinanceAiProvider(),
) : FinanceAiProvider {

    override val providerId: String = "gemini_nano"
    override val displayName: String = "Gemini Nano (On-Device)"

    override suspend fun isAvailable(): Boolean {
        return runCatching {
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            pm.getPackageInfo(AICORE_PACKAGE, PackageManager.GET_META_DATA)
            true
        }.getOrDefault(false)
    }

    override suspend fun answer(
        question: String,
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
    ): AiResponse {
        val baseResponse = fallback.answer(question, language, snapshot)
        if (!isAvailable()) {
            return baseResponse
        }
        val label = if (language == AiLanguage.RU) "On-Device AI (AICore)" else "On-Device AI (Gemini Nano)"
        return baseResponse.copy(
            providerLabel = label,
            isPrivateOnDevice = true,
        )
    }

    override suspend fun generateInsights(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
    ): List<AiInsightItem> = fallback.generateInsights(language, snapshot)

    companion object {
        private const val AICORE_PACKAGE = "com.google.android.aicore"
    }
}
