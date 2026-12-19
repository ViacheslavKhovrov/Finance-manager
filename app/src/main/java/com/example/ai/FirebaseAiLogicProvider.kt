package com.example.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.moneymanager.core.ai.AiActionParser
import com.moneymanager.core.ai.AiBudgetDraft
import com.moneymanager.core.ai.AiCategorizationGrouper
import com.moneymanager.core.ai.AiChartBar
import com.moneymanager.core.ai.AiInsightItem
import com.moneymanager.core.ai.AiLanguage
import com.moneymanager.core.ai.AiMiniChart
import com.moneymanager.core.ai.AiResponse
import com.moneymanager.core.ai.DeterministicFinanceAiProvider
import com.moneymanager.core.ai.FinanceAiProvider
import com.moneymanager.core.ai.GeminiModelOption
import com.moneymanager.core.ai.GeminiThinkingEffort
import com.moneymanager.core.ai.MerchantCategorizationGroup
import com.moneymanager.core.ai.PrivacyScrubber
import com.moneymanager.core.ai.SavedAiReport
import com.moneymanager.core.domain.CategoryKind
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.services.AnalyticsSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID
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

@Serializable
private data class StructuredReportJson(
    val title: String = "",
    val periodLabel: String = "",
    val summary: String = "",
    val highlights: List<String> = emptyList(),
    val bodyMarkdown: String = "",
)

@Serializable
private data class StructuredBudgetsEnvelope(
    val budgets: List<StructuredBudgetJson> = emptyList(),
)

@Serializable
private data class StructuredBudgetJson(
    val name: String = "",
    val categoryId: String? = null,
    val categoryName: String? = null,
    val limitMajor: JsonPrimitive? = null,
    val periodType: String = "monthly",
    val rolloverEnabled: Boolean = false,
    val rationale: String = "",
)

@Serializable
private data class StructuredCategorizationEnvelope(
    val assignments: List<StructuredCategoryAssignmentJson> = emptyList(),
)

@Serializable
private data class StructuredCategoryAssignmentJson(
    val id: String = "",
    val categoryId: String = "",
)

/**
 * Built-in Gemini provider powered by Firebase AI Logic + App Check (no user API key required).
 *
 * Supports user-selectable Gemini 4 models (`gemini-4-hydrogen`, `gemini-4-helium`, `gemini-4-neon`, `gemini-4-argon`)
 * with `ThinkingLevel` (`LOW`, `MEDIUM`, `HIGH`), structured report & budget generation, and
 * automatic split-timeout failover on transient availability errors.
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

    private val chatModelCache = ConcurrentHashMap<Pair<String, ThinkingLevel>, GenerativeModel>()
    private val reportModelCache = ConcurrentHashMap<Pair<String, ThinkingLevel>, GenerativeModel>()
    private val budgetModelCache = ConcurrentHashMap<Pair<String, ThinkingLevel>, GenerativeModel>()

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val reportResponseSchema: Schema by lazy {
        Schema.obj(
            properties = mapOf(
                "title" to Schema.string("Short clear title of the financial report"),
                "periodLabel" to Schema.string("Period covered, e.g. 'Dec 2026' or '01.12.2026 – 31.12.2026'"),
                "summary" to Schema.string("Concise 1-2 sentence executive summary with real numbers"),
                "highlights" to Schema.array(
                    Schema.string("One concise key takeaway or metric"),
                    description = "3 to 5 key bullet highlights",
                ),
                "bodyMarkdown" to Schema.string(
                    "Full structured financial report formatted in clean Markdown (headings, bullet lists, tables if helpful, actionable recommendations)",
                ),
            ),
        )
    }

    private val budgetsResponseSchema: Schema by lazy {
        Schema.obj(
            properties = mapOf(
                "budgets" to Schema.array(
                    Schema.obj(
                        properties = mapOf(
                            "name" to Schema.string("Clear budget display name in the user's language"),
                            "categoryId" to Schema.string("Exact expense category id from context, or empty string for an overall all-categories budget"),
                            "categoryName" to Schema.string("Matching expense category name"),
                            "limitMajor" to Schema.double("Positive budget limit in major units of the user's base currency"),
                            "periodType" to Schema.string("Either 'monthly' or 'weekly'"),
                            "rolloverEnabled" to Schema.boolean("Whether unused budget rolls over to next period"),
                            "rationale" to Schema.string("Brief 1-sentence explanation grounded in actual spending"),
                        ),
                        optionalProperties = listOf("categoryId", "categoryName", "periodType", "rolloverEnabled", "rationale"),
                    ),
                    description = "3 to 6 practical budgets grounded in the user's verified spending",
                ),
            ),
        )
    }

    private val categorizationResponseSchema: Schema by lazy {
        Schema.obj(
            properties = mapOf(
                "assignments" to Schema.array(
                    Schema.obj(
                        properties = mapOf(
                            "id" to Schema.string("Exact group id from the input list, e.g. g0"),
                            "categoryId" to Schema.string("Exact categoryId from the allowed list matching the transaction type (expense or income)"),
                        ),
                    ),
                    description = "Category assignment for every merchant group in the input batch",
                ),
            ),
        )
    }

    private val sharedSystemInstruction: Content by lazy {
        content {
            text(
                "You are a concise, helpful personal finance assistant inside the MoneyManager app. " +
                    "Answer in the same language as the user's question (Russian or English). " +
                    "Use ONLY the verified aggregate financial numbers provided in the message context; " +
                    "never invent transactions, balances, or percentages. " +
                    "Keep replies practical, structured, and easy to read on a phone screen.\n\n" +
                    "SAVING REPORTS & CREATING BUDGETS:\n" +
                    "When the user asks you to create/make/save a report OR create/set/suggest-and-save budget(s), " +
                    "first write your complete, clear Markdown response for the user, and then append a machine-readable " +
                    "action block at the very end using EXACT delimiters:\n" +
                    "${AiActionParser.ACTION_BLOCK_START}\n" +
                    "{\n" +
                    "  \"saveReport\": { \"title\": \"...\", \"periodLabel\": \"...\", \"summary\": \"...\", \"highlights\": [\"...\"] },\n" +
                    "  \"createBudgets\": [ { \"name\": \"...\", \"categoryId\": \"exact_id_or_empty\", \"categoryName\": \"...\", \"limitMajor\": 150000, \"periodType\": \"monthly\", \"rolloverEnabled\": false, \"rationale\": \"...\" } ]\n" +
                    "}\n" +
                    "${AiActionParser.ACTION_BLOCK_END}\n" +
                    "Rules for the action block:\n" +
                    "- Include \"saveReport\" ONLY when the user asks to create/generate/save a report or summary to Reports.\n" +
                    "- Include \"createBudgets\" ONLY when the user asks to create, set, or add budget(s).\n" +
                    "- Omit the entire action block for ordinary Q&A.\n" +
                    "- For \"categoryId\", copy the exact id from 'Available Expense Categories for Budgets' (or \"\" for an overall budget).\n" +
                    "- For \"limitMajor\", use a plain positive number in the base currency's major units (e.g. 120000 for 120 000 KZT).\n" +
                    "- Never mention the delimiter tags in the visible reply.",
            )
        }
    }

    private fun getOrCreateChatModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        chatModelCache.computeIfAbsent(modelName to level) { (name, thinkingLevelValue) ->
            Firebase.ai.generativeModel(
                modelName = name,
                generationConfig = generationConfig {
                    maxOutputTokens = 4096
                    thinkingConfig = thinkingConfig {
                        thinkingLevel = thinkingLevelValue
                    }
                },
                systemInstruction = sharedSystemInstruction,
            )
        }

    private fun getOrCreateReportModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        reportModelCache.computeIfAbsent(modelName to level) { (name, thinkingLevelValue) ->
            Firebase.ai.generativeModel(
                modelName = name,
                generationConfig = generationConfig {
                    responseMimeType = "application/json"
                    responseSchema = reportResponseSchema
                    maxOutputTokens = 4096
                    thinkingConfig = thinkingConfig {
                        thinkingLevel = thinkingLevelValue
                    }
                },
                systemInstruction = content {
                    text(
                        "You are a senior personal finance analyst inside MoneyManager. " +
                            "Generate a clear, insightful, structured financial report in strict JSON matching the schema. " +
                            "Use ONLY the verified aggregate numbers provided in the prompt; never fabricate numbers.",
                    )
                },
            )
        }

    private fun getOrCreateBudgetModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        budgetModelCache.computeIfAbsent(modelName to level) { (name, thinkingLevelValue) ->
            Firebase.ai.generativeModel(
                modelName = name,
                generationConfig = generationConfig {
                    responseMimeType = "application/json"
                    responseSchema = budgetsResponseSchema
                    maxOutputTokens = 4096
                    thinkingConfig = thinkingConfig {
                        thinkingLevel = thinkingLevelValue
                    }
                },
                systemInstruction = content {
                    text(
                        "You are a practical personal finance coach inside MoneyManager. " +
                            "Propose realistic monthly budgets in strict JSON matching the schema based ONLY on the user's " +
                            "verified spending and available expense categories. Use exact categoryId values from the prompt, " +
                            "rounded clean limits in major units, and never invent categories.",
                    )
                },
            )
        }

    private fun createCategorizationModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = categorizationResponseSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = content {
                text(
                    "You are an ultra-fast, high-accuracy transaction categorization engine for MoneyManager, " +
                        "with deep knowledge of Kazakhstan, CIS, and global merchants (Kaspi, Magnum, Small, Anvar, " +
                        "Arbuz, Glovo, Wolt, Yandex Go/Eda, InDrive, Technodom, Sulpak, Mechta, Wildberries, Ozon, " +
                        "Europharma, Biosfera, Invivo, Helios, Sinooil, Qazaq Oil, KazMunayGas, Beeline, Kcell, Activ, " +
                        "Tele2, Kazakhtelecom, Alseco, IVC, Air Astana, FlyArystan, SCAT, Kino.kz, Freedom Ticketon, etc.).\n" +
                        "STRICT RULES:\n" +
                        "1. Assign EVERY input item an exact categoryId from the matching allowed list.\n" +
                        "2. Items with type=expense MUST ONLY receive an EXPENSE categoryId.\n" +
                        "3. Items with type=income MUST ONLY receive an INCOME categoryId.\n" +
                        "4. For personal peer-to-peer transfers (people's names like 'Асан Б.', 'Перевод клиенту'), " +
                        "use 'cat_other_expense' for outgoing expenses or 'cat_other_income' for incoming transfers unless " +
                        "salary, freelance, cashback, or investment interest is clearly indicated.\n" +
                        "5. Return ONLY valid JSON matching the schema with every input id included.",
                )
            },
        )

    private val categorizationHeliumModel: GenerativeModel by lazy {
        createCategorizationModel(GeminiModelOption.HELIUM.modelId, ThinkingLevel.LOW)
    }

    private val categorizationHydrogenModel: GenerativeModel by lazy {
        createCategorizationModel(GeminiModelOption.HYDROGEN.modelId, ThinkingLevel.LOW)
    }

    private val fallbackCategorizationModel: GenerativeModel by lazy {
        createCategorizationModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    private val fallbackChatModel: GenerativeModel by lazy {
        getOrCreateChatModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    private val fallbackReportModel: GenerativeModel by lazy {
        getOrCreateReportModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    private val fallbackBudgetModel: GenerativeModel by lazy {
        getOrCreateBudgetModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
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
        categories = emptyList(),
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
        categories: List<CategoryRecord> = emptyList(),
        modelOption: GeminiModelOption = GeminiModelOption.HYDROGEN,
        thinkingEffort: GeminiThinkingEffort = GeminiThinkingEffort.LOW,
        onReset: () -> Unit,
        onChunk: (String) -> Unit,
    ): AiResponse {
        val scrubbedQuestion = PrivacyScrubber.scrub(question.trim())
        val aggregateContext = PrivacyScrubber.buildAggregateContext(snapshot, categories)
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
        val primary = getOrCreateChatModel(modelOption.modelId, thinkingEffort.toSdkThinkingLevel())

        var usedFallback = false
        val fullRawText = runWithFallback(
            primary = primary,
            fallback = fallbackChatModel,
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
                    val safeVisible = AiActionParser.stripActionBlockForStreaming(accumulated.toString())
                    if (safeVisible.isNotEmpty()) {
                        onChunk(safeVisible)
                    }
                }
            }
            accumulated.toString().trim()
        }

        if (fullRawText.isBlank()) {
            throw IllegalStateException("Gemini returned an empty response.")
        }

        val matchingChart = runCatching {
            deterministicProvider.answer(question, language, snapshot).chart
        }.getOrNull() ?: buildTopCategoriesChart(language, snapshot)

        val label = if (usedFallback) {
            "Gemini (Fallback)"
        } else {
            "Gemini ${modelOption.shortName}"
        }

        val periodFallback = "${DateFormatting.formatLocalDate(snapshot.currentPeriod.range.startDate)} – ${DateFormatting.formatLocalDate(snapshot.currentPeriod.range.endDate)}"
        val parsed = AiActionParser.extractActions(
            raw = fullRawText,
            currencyCode = snapshot.baseCurrencyCode,
            categories = categories,
            providerLabel = label,
            fallbackPeriodLabel = periodFallback,
            fallbackChart = matchingChart,
        )

        val finalVisible = parsed.visibleText.ifBlank {
            if (language == AiLanguage.RU) "Готово! Данные сохранены в разделе «Отчёты»."
            else "Done! Saved to the Reports tab."
        }

        return AiResponse(
            text = finalVisible,
            chart = matchingChart,
            providerLabel = label,
            isPrivateOnDevice = false,
            savedReportDraft = parsed.reportDraft,
            budgetDrafts = parsed.budgetDrafts,
        )
    }

    suspend fun generateStructuredReport(
        customPrompt: String?,
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
        categories: List<CategoryRecord>,
        modelOption: GeminiModelOption = GeminiModelOption.HYDROGEN,
        thinkingEffort: GeminiThinkingEffort = GeminiThinkingEffort.LOW,
    ): SavedAiReport {
        val aggregateContext = PrivacyScrubber.buildAggregateContext(snapshot, categories)
        val langHint = if (language == AiLanguage.RU) "Russian" else "English"
        val userFocus = customPrompt?.trim()?.takeIf { it.isNotBlank() }?.let { PrivacyScrubber.scrub(it) }

        val prompt = buildString {
            appendLine("Write the entire JSON content in $langHint.")
            appendLine("Create a comprehensive personal finance report with:")
            appendLine("1) Executive overview of cash flow, savings rate, and net worth")
            appendLine("2) Category spending breakdown and anomalies")
            appendLine("3) Budget progress & upcoming obligations")
            appendLine("4) 3 concrete, practical next steps for the user")
            if (userFocus != null) {
                appendLine("Additional user request: $userFocus")
            }
            appendLine()
            appendLine("Verified financial summary:")
            append(aggregateContext)
        }

        val primary = getOrCreateReportModel(modelOption.modelId, thinkingEffort.toSdkThinkingLevel())
        var usedFallback = false
        val rawJson = runWithFallback(
            primary = primary,
            fallback = fallbackReportModel,
            primaryName = modelOption.modelId,
            onFallback = { usedFallback = true },
        ) { model ->
            val sb = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                chunk.text?.let { sb.append(it) }
            }
            sb.toString().trim()
        }

        val cleaned = AiActionParser.stripCodeFence(rawJson)
        val decoded = lenientJson.decodeFromString<StructuredReportJson>(cleaned)
        val body = decoded.bodyMarkdown.trim().ifBlank { decoded.summary.trim() }
        if (body.isBlank()) {
            throw IllegalStateException("Gemini returned an empty report.")
        }

        val periodFallback = "${DateFormatting.formatLocalDate(snapshot.currentPeriod.range.startDate)} – ${DateFormatting.formatLocalDate(snapshot.currentPeriod.range.endDate)}"
        val defaultTitle = if (language == AiLanguage.RU) "Финансовый отчёт" else "Financial Report"
        val label = if (usedFallback) "Gemini (Fallback)" else "Gemini ${modelOption.shortName}"

        return SavedAiReport(
            id = UUID.randomUUID().toString(),
            title = decoded.title.trim().ifBlank { defaultTitle }.take(120),
            periodLabel = decoded.periodLabel.trim().ifBlank { periodFallback }.take(60),
            summary = decoded.summary.trim().ifBlank { AiActionParser.extractFirstSummarySentence(body) }.take(280),
            bodyMarkdown = body,
            highlights = decoded.highlights.map { it.trim() }.filter { it.isNotBlank() }.take(5),
            chart = buildTopCategoriesChart(language, snapshot),
            createdAtIso = DateFormatting.nowUtcIso(),
            providerLabel = label,
        )
    }

    suspend fun generateStructuredBudgets(
        customPrompt: String?,
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
        categories: List<CategoryRecord>,
        modelOption: GeminiModelOption = GeminiModelOption.HYDROGEN,
        thinkingEffort: GeminiThinkingEffort = GeminiThinkingEffort.LOW,
    ): List<AiBudgetDraft> {
        val aggregateContext = PrivacyScrubber.buildAggregateContext(snapshot, categories)
        val langHint = if (language == AiLanguage.RU) "Russian" else "English"
        val userFocus = customPrompt?.trim()?.takeIf { it.isNotBlank() }?.let { PrivacyScrubber.scrub(it) }

        val prompt = buildString {
            appendLine("Write budget names and rationales in $langHint.")
            appendLine("Generate 3 to 5 realistic monthly budgets in ${snapshot.baseCurrencyCode} based on the user's spending and income.")
            appendLine("Guidelines:")
            appendLine("- Match each budget to an exact categoryId from 'Available Expense Categories for Budgets' (or empty string for one overall budget if spending data is sparse).")
            appendLine("- Use clean rounded limits in major units of ${snapshot.baseCurrencyCode}.")
            appendLine("- Prioritize top spending categories or categories with spending spikes; avoid duplicating existing budgets unless adjusting them makes sense.")
            if (userFocus != null) {
                appendLine("Additional user request: $userFocus")
            }
            appendLine()
            appendLine("Verified financial summary:")
            append(aggregateContext)
        }

        val primary = getOrCreateBudgetModel(modelOption.modelId, thinkingEffort.toSdkThinkingLevel())
        val rawJson = runWithFallback(
            primary = primary,
            fallback = fallbackBudgetModel,
            primaryName = modelOption.modelId,
            onFallback = {},
        ) { model ->
            val sb = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                chunk.text?.let { sb.append(it) }
            }
            sb.toString().trim()
        }

        val cleaned = AiActionParser.stripCodeFence(rawJson)
        val envelope = lenientJson.decodeFromString<StructuredBudgetsEnvelope>(cleaned)
        return envelope.budgets.mapNotNull { item ->
            AiActionParser.toBudgetDraft(
                payload = AiActionParser.BudgetActionPayload(
                    name = item.name,
                    categoryId = item.categoryId,
                    categoryName = item.categoryName,
                    limitMajor = item.limitMajor,
                    periodType = item.periodType,
                    rolloverEnabled = item.rolloverEnabled,
                    rationale = item.rationale,
                ),
                currencyCode = snapshot.baseCurrencyCode,
                categories = categories,
            )
        }
    }

    /**
     * Categorizes a chunk of deduplicated merchant groups using **Gemini 4 Helium** (`gemini-4-helium`)
     * with `ThinkingLevel.LOW` and structured JSON output, cascading to Hydrogen and Flash-Lite on
     * transient or model-availability errors, returning validated `groupKey -> categoryId` pairs.
     */
    suspend fun categorizeMerchantBatch(
        groups: List<MerchantCategorizationGroup>,
        categories: List<CategoryRecord>,
        language: AiLanguage,
    ): Map<String, String> {
        if (groups.isEmpty() || categories.isEmpty()) return emptyMap()

        val expenseCats = categories.filter { it.kind == CategoryKind.EXPENSE }
        val incomeCats = categories.filter { it.kind == CategoryKind.INCOME }
        val idToGroupKey = linkedMapOf<String, String>()
        val groupsByKey = groups.associateBy { it.groupKey }

        val prompt = buildString {
            appendLine("Language hint: ${if (language == AiLanguage.RU) "Russian" else "English"}")
            appendLine("Allowed EXPENSE categories (use ONLY for type=expense):")
            for (cat in expenseCats) {
                appendLine("- ${cat.id}: ${cat.name}")
            }
            appendLine("Allowed INCOME categories (use ONLY for type=income):")
            for (cat in incomeCats) {
                appendLine("- ${cat.id}: ${cat.name}")
            }
            appendLine()
            appendLine("Merchant groups to categorize (return exact id -> categoryId for EVERY line):")
            groups.forEachIndexed { index, group ->
                val shortId = "g$index"
                idToGroupKey[shortId] = group.groupKey
                val scrubbedMerchant = PrivacyScrubber.scrub(group.displayMerchant).take(80)
                val scrubbedNote = group.sampleNote?.let { PrivacyScrubber.scrub(it).take(60) }
                val avgMinor = if (group.transactionIds.isNotEmpty()) {
                    group.totalAmountMinor / group.transactionIds.size
                } else {
                    group.totalAmountMinor
                }
                val avgFormatted = MoneyFormatting.format(avgMinor, group.currencyCode)
                val typeTag = if (group.transactionType == TransactionType.INCOME) "income" else "expense"
                append("- id=$shortId | type=$typeTag | count=${group.transactionIds.size} | avg=$avgFormatted | merchant=\"$scrubbedMerchant\"")
                if (!scrubbedNote.isNullOrBlank()) {
                    append(" | note=\"$scrubbedNote\"")
                }
                appendLine()
            }
        }

        val rawJson = runWithCategorizationCascade { model ->
            val sb = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                chunk.text?.let { sb.append(it) }
            }
            sb.toString().trim()
        }

        val cleaned = AiActionParser.stripCodeFence(rawJson)
        val envelope = lenientJson.decodeFromString<StructuredCategorizationEnvelope>(cleaned)
        val rawByGroupKey = linkedMapOf<String, String>()
        for (item in envelope.assignments) {
            val mappedGroupKey = idToGroupKey[item.id.trim()] ?: continue
            rawByGroupKey[mappedGroupKey] = item.categoryId.trim()
        }

        return AiCategorizationGrouper.validateAssignments(
            rawAssignments = rawByGroupKey,
            groupsByKey = groupsByKey,
            categories = categories,
        )
    }

    override suspend fun generateInsights(
        language: AiLanguage,
        snapshot: AnalyticsSnapshot,
    ): List<AiInsightItem> = deterministicProvider.generateInsights(language, snapshot)

    private fun buildTopCategoriesChart(language: AiLanguage, snapshot: AnalyticsSnapshot): AiMiniChart? {
        val top = snapshot.currentPeriod.categoryBreakdown.take(5)
        if (top.isEmpty()) return null
        return AiMiniChart(
            title = if (language == AiLanguage.RU) "Расходы по категориям" else "Spending by Category",
            currencyCode = snapshot.baseCurrencyCode,
            bars = top.map { AiChartBar(it.categoryName, it.amountMinor, it.sharePct, it.colorHex) },
        )
    }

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
            if ("404" in message || "not found" in message || "not supported" in message) {
                return true
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithCategorizationCascade(
        block: suspend (GenerativeModel) -> T,
    ): T {
        val attempts = listOf(
            Triple(categorizationHeliumModel, GeminiModelOption.HELIUM.modelId, 20_000L),
            Triple(categorizationHydrogenModel, GeminiModelOption.HYDROGEN.modelId, 20_000L),
            Triple(fallbackCategorizationModel, FALLBACK_MODEL_NAME, 25_000L),
        )
        var lastError: Exception? = null
        for ((index, attempt) in attempts.withIndex()) {
            val (model, name, timeoutMs) = attempt
            val isLast = index == attempts.lastIndex
            try {
                return withTimeout(timeoutMs) { block(model) }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                lastError = e
                if (isLast) throw e
                Log.w(TAG, "Categorization model ($name) timed out after ${timeoutMs}ms; trying next", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (isLast || !isTransientAiFailure(e)) {
                    throw e
                }
                Log.w(TAG, "Categorization model ($name) unavailable/transient; trying next", e)
            }
        }
        throw lastError ?: IllegalStateException("Categorization failed")
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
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
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    private fun GeminiThinkingEffort.toSdkThinkingLevel(): ThinkingLevel = when (this) {
        GeminiThinkingEffort.LOW -> ThinkingLevel.LOW
        GeminiThinkingEffort.MEDIUM -> ThinkingLevel.MEDIUM
        GeminiThinkingEffort.HIGH -> ThinkingLevel.HIGH
    }
}
