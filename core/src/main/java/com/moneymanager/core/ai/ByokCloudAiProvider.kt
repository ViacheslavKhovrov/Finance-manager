package com.moneymanager.core.ai

import com.moneymanager.core.services.AnalyticsSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.concurrent.TimeUnit

enum class CloudAiVendor(val dbValue: String, val defaultEndpoint: String, val defaultModel: String) {
    OPENAI_COMPATIBLE("openai", "https://api.openai.com/v1/chat/completions", "gpt-4o-mini"),
    CLAUDE("claude", "https://api.anthropic.com/v1/messages", "claude-3-5-haiku-latest"),
    GEMINI("gemini", "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent", "gemini-2.0-flash");

    companion object {
        fun fromDb(value: String?): CloudAiVendor =
            entries.firstOrNull { it.dbValue == value } ?: CLAUDE
    }
}

data class ByokCloudConfig(
    val vendor: CloudAiVendor,
    val endpointUrl: String,
    val modelName: String,
    val apiKeyProvider: () -> String?,
)

/**
 * Tier 3 Optional Cloud AI Provider (BYOK — disabled by default).
 * - API key is retrieved on-demand from Keystore-backed store (never cached in SQLite or logs).
 * - Endpoint URL strictly validated: only `https://` or `http://localhost` / `http://127.0.0.1`.
 * - Every outgoing prompt passes through `PrivacyScrubber` and uses strictly aggregate-only figures.
 */
class ByokCloudAiProvider(
    private val configProvider: suspend () -> ByokCloudConfig?,
    private val fallback: DeterministicFinanceAiProvider = DeterministicFinanceAiProvider(),
    private val httpClient: OkHttpClient = defaultClient(),
) : FinanceAiProvider {

    private val json = Json { ignoreUnknownKeys = true }

    override val providerId: String = "cloud_byok"
    override val displayName: String = "Cloud AI (BYOK)"

    override suspend fun isAvailable(): Boolean {
        val cfg = configProvider() ?: return false
        val key = cfg.apiKeyProvider()?.trim().orEmpty()
        return key.isNotEmpty() && isValidEndpointUrl(cfg.endpointUrl)
    }

    override suspend fun answer(
        question: String,
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
    ): AiResponse {
        val cfg = configProvider()
        val apiKey = cfg?.apiKeyProvider()?.trim().orEmpty()
        if (cfg == null || apiKey.isEmpty() || !isValidEndpointUrl(cfg.endpointUrl)) {
            return fallback.answer(question, language, snapshot)
        }

        val scrubbedQuestion = PrivacyScrubber.scrub(question)
        val aggregateContext = PrivacyScrubber.buildAggregateContext(snapshot)
        val langHint = if (language == AiLanguage.RU) "Answer concisely in Russian." else "Answer concisely in English."
        val systemPrompt = "You are a personal finance assistant. NEVER invent numbers or redo arithmetic; rely strictly on the provided verified aggregates. $langHint"
        val userPrompt = "Verified financial aggregates (anonymized):\n$aggregateContext\n\nUser question: $scrubbedQuestion"

        val fallbackResp = fallback.answer(question, language, snapshot)
        val cloudText = runCatching {
            withContext(Dispatchers.IO) {
                callVendor(cfg, apiKey, systemPrompt, userPrompt)
            }
        }.getOrNull()

        return if (!cloudText.isNullOrBlank()) {
            AiResponse(
                text = cloudText.trim(),
                chart = fallbackResp.chart,
                providerLabel = "${cfg.vendor.name} · Anonymized",
                isPrivateOnDevice = false,
            )
        } else {
            fallbackResp
        }
    }

    override suspend fun generateInsights(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
    ): List<AiInsightItem> {
        // Insights cards always come deterministically from local AnalyticsService
        return fallback.generateInsights(language, snapshot)
    }

    private fun callVendor(
        cfg: ByokCloudConfig,
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
    ): String {
        val mediaType = "application/json; charset=utf-8".toMediaType()
        val request = when (cfg.vendor) {
            CloudAiVendor.CLAUDE -> {
                val body = buildJsonObject {
                    put("model", cfg.modelName)
                    put("max_tokens", 450)
                    put("system", systemPrompt)
                    put("messages", buildJsonArray {
                        add(buildJsonObject {
                            put("role", "user")
                            put("content", userPrompt)
                        })
                    })
                }.toString()
                Request.Builder()
                    .url(cfg.endpointUrl)
                    .addHeader("x-api-key", apiKey)
                    .addHeader("anthropic-version", "2023-06-01")
                    .post(body.toRequestBody(mediaType))
                    .build()
            }
            CloudAiVendor.OPENAI_COMPATIBLE -> {
                val body = buildJsonObject {
                    put("model", cfg.modelName)
                    put("max_tokens", 450)
                    put("messages", buildJsonArray {
                        add(buildJsonObject {
                            put("role", "system")
                            put("content", systemPrompt)
                        })
                        add(buildJsonObject {
                            put("role", "user")
                            put("content", userPrompt)
                        })
                    })
                }.toString()
                Request.Builder()
                    .url(cfg.endpointUrl)
                    .addHeader("Authorization", "Bearer $apiKey")
                    .post(body.toRequestBody(mediaType))
                    .build()
            }
            CloudAiVendor.GEMINI -> {
                val body = buildJsonObject {
                    put("contents", buildJsonArray {
                        add(buildJsonObject {
                            put("parts", buildJsonArray {
                                add(buildJsonObject {
                                    put("text", "$systemPrompt\n\n$userPrompt")
                                })
                            })
                        })
                    })
                }.toString()
                Request.Builder()
                    .url(cfg.endpointUrl)
                    .addHeader("x-goog-api-key", apiKey)
                    .post(body.toRequestBody(mediaType))
                    .build()
            }
        }

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("Cloud AI HTTP ${response.code}")
            }
            val raw = response.body?.string().orEmpty()
            val root = json.parseToJsonElement(raw).jsonObject
            return when (cfg.vendor) {
                CloudAiVendor.CLAUDE ->
                    root["content"]?.jsonArray?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content.orEmpty()
                CloudAiVendor.OPENAI_COMPATIBLE ->
                    root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                        ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content.orEmpty()
                CloudAiVendor.GEMINI ->
                    root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                        ?.get("content")?.jsonObject?.get("parts")?.jsonArray
                        ?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content.orEmpty()
            }
        }
    }

    companion object {
        /**
         * Strict URL validation: allows only `https://` OR local loopback (`http://localhost` / `http://127.0.0.1`).
         */
        fun isValidEndpointUrl(rawUrl: String): Boolean {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return false
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            if (host.isBlank()) return false
            return when (scheme) {
                "https" -> true
                "http" -> host == "localhost" || host == "127.0.0.1"
                else -> false
            }
        }

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }
}
