package com.example.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.moneymanager.core.ai.AiInsightItem
import com.moneymanager.core.ai.AiLanguage
import com.moneymanager.core.ai.AiResponse
import com.moneymanager.core.ai.DeterministicFinanceAiProvider
import com.moneymanager.core.ai.FinanceAiProvider
import com.moneymanager.core.ai.GeminiModelOption
import com.moneymanager.core.ai.GeminiThinkingEffort
import com.moneymanager.core.ai.PrivacyScrubber
import com.moneymanager.core.services.AnalyticsSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "FirebaseAiLogicProvider"
private const val FALLBACK_MODEL_NAME = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class AiChatHistoryTurn(
    val isUser: Boolean,
    val text: String,
)

/**
 * Built-in Gemini provider powered by Firebase AI Logic + App Check (no user API key required).
 *
 * Supports user-selectable Gemini 4 models (`gemini-4-hydrogen`, `gemini-4-neon`, `gemini-4-argon`)
 * with `ThinkingLevel` (`LOW`, `MEDIUM`, `HIGH`) and automatic split-timeout failover on transient
 * availability errors.
 *
 * Privacy guarantee: every outgoing prompt and conversation turn is passed through
 * [PrivacyScrubber] and only aggregate financial totals (never raw bank notes, card numbers,
 * IIN/BIN, phone numbers, emails, or IBANs) are included in the context.
 */
class FirebaseAiLogicProvider(
    private val deterministicProvider: DeterministicFinanceAiProvider,
) : FinanceAiProvider {

    override val providerId: String = "builtin_gemini"
    override val displayName: String = "Gemini"

    private val modelCache = ConcurrentHashMap<Pair<String, ThinkingLevel>, GenerativeModel>()

    private val sharedSystemInstruction: Content by lazy {
        content {
            text(
                "You are a concise, helpful personal finance assistant inside the MoneyManager app. " +
                    "Answer in the same language as the user's question (Russian or English). " +
                    "Use ONLY the verified aggregate financial numbers provided in the message context; " +
                    "never invent transactions, balances, or percentages. " +
                    "Keep replies practical, structured, and easy to read on a phone screen.",
            )
        }
    }

    private fun getOrCreateModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        modelCache.computeIfAbsent(modelName to level) { (name, thinkingLevelValue) ->
            Firebase.ai.generativeModel(
                modelName = name,
                generationConfig = generationConfig {
                    thinkingConfig = thinkingConfig {
                        thinkingLevel = thinkingLevelValue
                    }
                },
                systemInstruction = sharedSystemInstruction,
            )
        }

    // Lazily initialized automatic failover model for transient timeouts, 429s, or 503 overload.
    private val fallbackModel: GenerativeModel by lazy {
        getOrCreateModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    override suspend fun isAvailable(): Boolean = true

    override suspend fun answer(
        question: String,
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
    ): AiResponse = answerStream(
        question = question,
        history = emptyList(),
        language = language,
        snapshot = snapshot,
        modelOption = GeminiModelOption.HYDROGEN,
        thinkingEffort = GeminiThinkingEffort.LOW,
        onReset = {},
        onChunk = {},
    )

    suspend fun answerStream(
        question: String,
        history: List<AiChatHistoryTurn>,
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
        modelOption: GeminiModelOption = GeminiModelOption.HYDROGEN,
        thinkingEffort: GeminiThinkingEffort = GeminiThinkingEffort.LOW,
        onReset: () -> Unit,
        onChunk: (String) -> Unit,
    ): AiResponse {
        val scrubbedQuestion = PrivacyScrubber.scrub(question.trim())
        val aggregateContext = PrivacyScrubber.buildAggregateContext(snapshot)
        val langHint = if (language == AiLanguage.RU) "Russian" else "English"

        val prompt = buildString {
            appendLine("Respond in $langHint.")
            appendLine("Verified financial summary (scrubbed aggregates only):")
            appendLine(aggregateContext)
            appendLine()
            append("User question: ")
            append(scrubbedQuestion)
        }

        val chatHistory = buildSanitizedChatHistory(history)
        val primary = getOrCreateModel(modelOption.modelId, thinkingEffort.toSdkThinkingLevel())

        var usedFallback = false
        val fullText = runWithFallback(
            primary = primary,
            primaryName = modelOption.modelId,
            onFallback = { usedFallback = true },
        ) { model ->
            onReset()
            val chat = model.startChat(history = chatHistory)
            val accumulated = StringBuilder()
            chat.sendMessageStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            accumulated.toString().trim()
        }

        if (fullText.isBlank()) {
            throw IllegalStateException("Gemini returned an empty response.")
        }

        val matchingChart = runCatching {
            deterministicProvider.answer(question, language, snapshot).chart
        }.getOrNull()

        val label = if (usedFallback) {
            "Gemini (Fallback)"
        } else {
            "Gemini ${modelOption.shortName}"
        }

        return AiResponse(
            text = fullText,
            chart = matchingChart,
            providerLabel = label,
            isPrivateOnDevice = false,
        )
    }

    override suspend fun generateInsights(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
    ): List<AiInsightItem> = deterministicProvider.generateInsights(language, snapshot)

    private fun buildSanitizedChatHistory(history: List<AiChatHistoryTurn>): List<Content> {
        val recent = history
            .filter { it.text.isNotBlank() }
            .takeLast(10)

        val normalized = mutableListOf<Content>()
        var expectUser = true
        for (turn in recent) {
            if (turn.isUser != expectUser) continue
            val scrubbed = PrivacyScrubber.scrub(turn.text.trim())
            if (scrubbed.isEmpty()) continue
            val role = if (turn.isUser) "user" else "model"
            normalized.add(content(role) { text(scrubbed) })
            expectUser = !expectUser
        }
        if (normalized.size % 2 == 1) {
            normalized.removeAt(normalized.lastIndex)
        }
        return normalized
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        primaryName: String,
        onFallback: () -> Unit,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model ($primaryName) timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model ($primaryName) hit transient error; falling back", e)
        }
        onFallback()
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    private fun GeminiThinkingEffort.toSdkThinkingLevel(): ThinkingLevel = when (this) {
        GeminiThinkingEffort.LOW -> ThinkingLevel.LOW
        GeminiThinkingEffort.MEDIUM -> ThinkingLevel.MEDIUM
        GeminiThinkingEffort.HIGH -> ThinkingLevel.HIGH
    }
}
