package com.example.features

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ai.AiChatHistoryTurn
import com.example.di.AppContainer
import com.moneymanager.core.ai.AiActionParser
import com.moneymanager.core.ai.AiBudgetDraft
import com.moneymanager.core.ai.AiCategorizationGrouper
import com.moneymanager.core.ai.AiCategorizationProgress
import com.moneymanager.core.ai.AiEngineMode
import com.moneymanager.core.ai.AiInsightItem
import com.moneymanager.core.ai.AiLanguage
import com.moneymanager.core.ai.AiMiniChart
import com.moneymanager.core.ai.CloudAiVendor
import com.moneymanager.core.ai.GeminiModelOption
import com.moneymanager.core.ai.GeminiThinkingEffort
import com.moneymanager.core.ai.MerchantCategorizationGroup
import com.moneymanager.core.ai.SavedAiReport
import com.moneymanager.core.domain.AccountAssetMetadata
import com.moneymanager.core.domain.AccountRecord
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.AccountWithBalance
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.BudgetPeriodType
import com.moneymanager.core.domain.CategoryKind
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.CreditCardDetailsRecord
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.DateRange
import com.moneymanager.core.domain.DebtDirection
import com.moneymanager.core.domain.DebtWithBalance
import com.moneymanager.core.domain.ExchangeRateRecord
import com.moneymanager.core.domain.ImportBatchRecord
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.MatchType
import com.moneymanager.core.domain.MerchantRuleRecord
import com.moneymanager.core.domain.RecurringFrequency
import com.moneymanager.core.domain.RecurringRuleRecord
import com.moneymanager.core.domain.ReportTimeRange
import com.moneymanager.core.domain.SpendingPeriodMode
import com.moneymanager.core.domain.TransactionRecord
import com.moneymanager.core.domain.TransactionSplitRecord
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.importexport.ImportExecutionResult
import com.moneymanager.core.importexport.MmBackupImportMode
import com.moneymanager.core.importexport.MmBackupImportResult
import com.moneymanager.core.importexport.ParsedStatementTransaction
import com.moneymanager.core.persistence.DemoDataSeeder
import com.moneymanager.core.persistence.toDomain
import com.moneymanager.core.persistence.toEntity
import com.moneymanager.core.services.AccountBalanceHistory
import com.moneymanager.core.services.AnalyticsSnapshot
import com.moneymanager.core.services.CreateTransactionRequest
import com.moneymanager.core.services.MonthlyCashFlowPoint
import com.moneymanager.core.services.NetWorthPoint
import com.moneymanager.core.services.PeriodFinancialSummary
import com.moneymanager.core.services.SplitInput
import com.moneymanager.core.services.SubscriptionCostSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

@Serializable
data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val chart: AiMiniChart? = null,
    val providerLabel: String? = null,
    val isPrivateOnDevice: Boolean = true,
    val isError: Boolean = false,
    val isStreaming: Boolean = false,
    val savedReportId: String? = null,
    val savedReportTitle: String? = null,
    val createdBudgetNames: List<String> = emptyList(),
)

@Serializable
data class AiChatSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val updatedAtIso: String,
    val messages: List<ChatMessage>,
)

data class MainUiState(
    val isInitialized: Boolean = false,
    val onboardingCompleted: Boolean = true,
    val appLanguage: String = "system",
    val themeMode: String = "system",
    val baseCurrency: String = CurrencyCode.KZT,
    val firstDayOfMonth: Int = 1,
    val maskAmounts: Boolean = false,
    val biometricLockEnabled: Boolean = false,
    val notificationCaptureEnabled: Boolean = false,
    val notificationAcceptTestApps: Boolean = false,
    val budgetAlertsEnabled: Boolean = true,
    val billAlertsEnabled: Boolean = true,
    val aiMode: AiEngineMode = AiEngineMode.BUILTIN_GEMINI,
    val geminiModel: GeminiModelOption = GeminiModelOption.HYDROGEN,
    val geminiEffort: GeminiThinkingEffort = GeminiThinkingEffort.LOW,
    val aiCloudVendor: CloudAiVendor = CloudAiVendor.CLAUDE,
    val aiCloudEndpoint: String = CloudAiVendor.CLAUDE.defaultEndpoint,
    val aiCloudModel: String = CloudAiVendor.CLAUDE.defaultModel,
    val hasCloudApiKey: Boolean = false,
    val isGeminiNanoAvailable: Boolean = false,
    val accounts: List<AccountWithBalance> = emptyList(),
    val accountAssetMetadata: Map<String, AccountAssetMetadata> = emptyMap(),
    val categories: List<CategoryRecord> = emptyList(),
    val recentTransactions: List<TransactionRecord> = emptyList(),
    val pendingReviewTransactions: List<TransactionRecord> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<TransactionRecord> = emptyList(),
    val debts: List<DebtWithBalance> = emptyList(),
    val subscriptions: List<RecurringRuleRecord> = emptyList(),
    val subscriptionSummary: SubscriptionCostSummary = SubscriptionCostSummary(0L, 0L, CurrencyCode.KZT, 0),
    val exchangeRates: List<ExchangeRateRecord> = emptyList(),
    val merchantRules: List<MerchantRuleRecord> = emptyList(),
    val importBatches: List<ImportBatchRecord> = emptyList(),
    val analytics: AnalyticsSnapshot? = null,
    val cashFlowRange: ReportTimeRange = ReportTimeRange.MONTH_6,
    val cashFlowCustomRange: DateRange? = null,
    val cashFlowPoints: List<MonthlyCashFlowPoint> = emptyList(),
    val netWorthRange: ReportTimeRange = ReportTimeRange.MONTH_6,
    val netWorthCustomRange: DateRange? = null,
    val netWorthHistoryPoints: List<NetWorthPoint> = emptyList(),
    val selectedReportAccountId: String? = null,
    val accountHistoryRange: ReportTimeRange = ReportTimeRange.MONTH_3,
    val accountHistoryCustomRange: DateRange? = null,
    val accountBalanceHistory: AccountBalanceHistory? = null,
    val overviewPeriodMode: SpendingPeriodMode = SpendingPeriodMode.MONTH,
    val overviewAnchorDate: LocalDate = DateFormatting.todayUtc(),
    val overviewSpendingSummary: PeriodFinancialSummary? = null,
    val aiInsights: List<AiInsightItem> = emptyList(),
    val savedAiReports: List<SavedAiReport> = emptyList(),
    val isGeneratingAiReport: Boolean = false,
    val isGeneratingAiBudgets: Boolean = false,
    val selectedInsightsSegment: Int = 0,
    val aiChatSessions: List<AiChatSession> = emptyList(),
    val activeAiChatSessionId: String? = null,
    val chatMessages: List<ChatMessage> = emptyList(),
    val isAiThinking: Boolean = false,
    val uncategorizedCount: Int = 0,
    val aiCategorizationProgress: AiCategorizationProgress = AiCategorizationProgress(),
    val statusMessage: String? = null,
)

data class OnboardingAccountChoice(
    val name: String,
    val type: AccountType,
    val bankProvider: BankProvider,
    val currencyCode: String,
    val openingBalanceMinor: Long,
    val lastFourDigits: String? = null,
)

class MainViewModel(val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var chatHistoryLoaded = false
    private var categorizationJob: Job? = null
    private var refreshAnalyticsJob: Job? = null

    init {
        viewModelScope.launch {
            container.initializeDatabase()
            val nanoAvailable = withContext(Dispatchers.IO) { container.geminiNanoAi.isAvailable() }
            _uiState.update {
                it.copy(
                    isGeminiNanoAvailable = nanoAvailable,
                    hasCloudApiKey = container.secretStore.hasCloudApiKey(),
                )
            }
            observeDatabase()
            refreshAnalytics()
        }
    }

    private fun observeDatabase() {
        viewModelScope.launch {
            combine(
                container.database.appSettingDao().observeAll(),
                container.accountService.observeActiveAccountsWithBalances(),
                container.database.categoryDao().observeActive(),
                container.transactionService.observeRecent(limit = 200),
                container.transactionService.observePendingReview(),
            ) { settings, accounts, categories, recent, pending ->
                val map = settings.associate { it.key to it.value }
                val metadataMap = decodeAssetMetadata(map[AppSettingKeys.ACCOUNT_ASSET_METADATA_JSON])
                val persistedReports = decodeSavedReports(map[AppSettingKeys.SAVED_AI_REPORTS_JSON])
                val persistedSessions = if (!chatHistoryLoaded) {
                    chatHistoryLoaded = true
                    decodeChatSessions(map[AppSettingKeys.AI_CHAT_SESSIONS_JSON])
                } else {
                    null
                }
                _uiState.update { cur ->
                    val vendor = CloudAiVendor.fromDb(map[AppSettingKeys.AI_CLOUD_PROVIDER])
                    val parsedGeminiModel = GeminiModelOption.fromDb(map[AppSettingKeys.AI_GEMINI_MODEL])
                    val parsedGeminiEffort = GeminiThinkingEffort.fromDb(map[AppSettingKeys.AI_GEMINI_EFFORT])
                    val selectedAccId = cur.selectedReportAccountId?.takeIf { id ->
                        accounts.any { it.account.id == id }
                    } ?: accounts.firstOrNull()?.account?.id
                    val sessions = persistedSessions ?: cur.aiChatSessions
                    val activeSessionId = if (persistedSessions != null && cur.activeAiChatSessionId == null && cur.chatMessages.isEmpty()) {
                        persistedSessions.firstOrNull()?.id
                    } else {
                        cur.activeAiChatSessionId
                    }
                    val restoredMessages = if (persistedSessions != null && cur.chatMessages.isEmpty() && activeSessionId != null) {
                        persistedSessions.firstOrNull { it.id == activeSessionId }?.messages.orEmpty()
                    } else {
                        cur.chatMessages
                    }
                    cur.copy(
                        isInitialized = true,
                        onboardingCompleted = map[AppSettingKeys.ONBOARDING_COMPLETED]?.toBooleanStrictOrNull() ?: false,
                        appLanguage = map[AppSettingKeys.APP_LANGUAGE]?.ifBlank { null } ?: "system",
                        themeMode = map[AppSettingKeys.THEME_MODE]?.ifBlank { null } ?: "system",
                        baseCurrency = map[AppSettingKeys.BASE_CURRENCY] ?: CurrencyCode.KZT,
                        firstDayOfMonth = map[AppSettingKeys.FIRST_DAY_OF_MONTH]?.toIntOrNull()?.coerceIn(1, 28) ?: 1,
                        maskAmounts = map[AppSettingKeys.MASK_AMOUNTS]?.toBooleanStrictOrNull() ?: false,
                        biometricLockEnabled = map[AppSettingKeys.BIOMETRIC_LOCK]?.toBooleanStrictOrNull() ?: false,
                        notificationCaptureEnabled = map[AppSettingKeys.NOTIFICATION_CAPTURE_ENABLED]?.toBooleanStrictOrNull() ?: false,
                        notificationAcceptTestApps = map[AppSettingKeys.NOTIFICATION_ACCEPT_TEST_APPS]?.toBooleanStrictOrNull() ?: false,
                        budgetAlertsEnabled = map[AppSettingKeys.BUDGET_ALERTS_ENABLED]?.toBooleanStrictOrNull() ?: true,
                        billAlertsEnabled = map[AppSettingKeys.BILL_ALERTS_ENABLED]?.toBooleanStrictOrNull() ?: true,
                        aiMode = AiEngineMode.fromDb(map[AppSettingKeys.AI_MODE]),
                        geminiModel = parsedGeminiModel,
                        geminiEffort = parsedGeminiEffort,
                        aiCloudVendor = vendor,
                        aiCloudEndpoint = map[AppSettingKeys.AI_CLOUD_ENDPOINT]?.ifBlank { null } ?: vendor.defaultEndpoint,
                        aiCloudModel = map[AppSettingKeys.AI_CLOUD_MODEL]?.ifBlank { null } ?: vendor.defaultModel,
                        accounts = accounts,
                        accountAssetMetadata = metadataMap,
                        selectedReportAccountId = selectedAccId,
                        categories = categories.map { it.toDomain() },
                        recentTransactions = recent,
                        pendingReviewTransactions = pending,
                        savedAiReports = persistedReports,
                        aiChatSessions = sessions,
                        activeAiChatSessionId = activeSessionId,
                        chatMessages = restoredMessages,
                    )
                }
            }.collectLatest {
                refreshAnalytics()
            }
        }

        viewModelScope.launch {
            combine(
                container.debtService.observeDebtsWithBalances(),
                container.recurringService.observeSubscriptions(),
                container.database.exchangeRateDao().observeAll(),
                container.database.merchantRuleDao().observeAll(),
                container.database.importBatchDao().observeAll(),
            ) { debts, subs, rates, rules, batches ->
                _uiState.update { cur ->
                    cur.copy(
                        debts = debts,
                        subscriptions = subs,
                        exchangeRates = rates.map { it.toDomain() },
                        merchantRules = rules.map { it.toDomain() },
                        importBatches = batches.map { it.toDomain() },
                    )
                }
            }.collectLatest {
                refreshAnalytics()
            }
        }

        viewModelScope.launch {
            container.database.transactionDao().observeUncategorizedCount().collectLatest { count ->
                _uiState.update { cur -> cur.copy(uncategorizedCount = count) }
            }
        }
    }

    fun refreshAnalytics() {
        refreshAnalyticsJob?.cancel()
        refreshAnalyticsJob = viewModelScope.launch(Dispatchers.IO) {
            val snap = container.analyticsService.buildFullSnapshot()
            val curState = _uiState.value
            val spendingSummary = container.analyticsService.computeSpendingSummary(
                mode = curState.overviewPeriodMode,
                anchorDate = curState.overviewAnchorDate,
                baseCurrencyCode = snap.baseCurrencyCode,
            )
            val cashFlowPoints = if (curState.cashFlowRange == ReportTimeRange.MONTH_6) {
                snap.cashFlow6Months
            } else {
                container.analyticsService.computeCashFlow(
                    range = curState.cashFlowRange,
                    baseCurrencyCode = snap.baseCurrencyCode,
                    customRange = curState.cashFlowCustomRange,
                )
            }
            val netWorthPoints = if (curState.netWorthRange == ReportTimeRange.MONTH_6) {
                snap.netWorthHistory6Months
            } else {
                container.analyticsService.computeNetWorthHistory(
                    range = curState.netWorthRange,
                    baseCurrencyCode = snap.baseCurrencyCode,
                    customRange = curState.netWorthCustomRange,
                )
            }
            val reportAccountId = curState.selectedReportAccountId ?: curState.accounts.firstOrNull()?.account?.id
            val accountHistory = reportAccountId?.let { id ->
                container.analyticsService.computeAccountBalanceHistory(
                    accountId = id,
                    range = curState.accountHistoryRange,
                    customRange = curState.accountHistoryCustomRange,
                )
            }
            val subSummary = container.recurringService.computeSubscriptionCostSummary(snap.baseCurrencyCode)
            val lang = currentAiLanguage()
            val insights = container.activeAiProvider().generateInsights(lang, snap)
            container.refreshWidgetSnapshot()
            _uiState.update {
                it.copy(
                    analytics = snap,
                    cashFlowPoints = cashFlowPoints,
                    netWorthHistoryPoints = netWorthPoints,
                    selectedReportAccountId = reportAccountId,
                    accountBalanceHistory = accountHistory,
                    overviewSpendingSummary = spendingSummary,
                    subscriptionSummary = subSummary,
                    aiInsights = insights,
                )
            }
        }
    }

    fun setCashFlowRange(range: ReportTimeRange) {
        _uiState.update { it.copy(cashFlowRange = range) }
        val custom = if (range == ReportTimeRange.CUSTOM) _uiState.value.cashFlowCustomRange else null
        viewModelScope.launch(Dispatchers.IO) {
            val base = _uiState.value.analytics?.baseCurrencyCode ?: _uiState.value.baseCurrency
            val points = container.analyticsService.computeCashFlow(
                range = range,
                baseCurrencyCode = base,
                customRange = custom,
            )
            _uiState.update { cur ->
                if (cur.cashFlowRange == range && (range != ReportTimeRange.CUSTOM || cur.cashFlowCustomRange == custom)) {
                    cur.copy(cashFlowPoints = points)
                } else cur
            }
        }
    }

    fun setCashFlowCustomRange(startDate: LocalDate, endDate: LocalDate) {
        val normalized = if (startDate.isAfter(endDate)) DateRange(endDate, startDate) else DateRange(startDate, endDate)
        _uiState.update { it.copy(cashFlowRange = ReportTimeRange.CUSTOM, cashFlowCustomRange = normalized) }
        viewModelScope.launch(Dispatchers.IO) {
            val base = _uiState.value.analytics?.baseCurrencyCode ?: _uiState.value.baseCurrency
            val points = container.analyticsService.computeCashFlow(
                range = ReportTimeRange.CUSTOM,
                baseCurrencyCode = base,
                customRange = normalized,
            )
            _uiState.update { cur ->
                if (cur.cashFlowRange == ReportTimeRange.CUSTOM && cur.cashFlowCustomRange == normalized) {
                    cur.copy(cashFlowPoints = points)
                } else cur
            }
        }
    }

    fun setNetWorthRange(range: ReportTimeRange) {
        _uiState.update { it.copy(netWorthRange = range) }
        val custom = if (range == ReportTimeRange.CUSTOM) _uiState.value.netWorthCustomRange else null
        viewModelScope.launch(Dispatchers.IO) {
            val base = _uiState.value.analytics?.baseCurrencyCode ?: _uiState.value.baseCurrency
            val points = container.analyticsService.computeNetWorthHistory(
                range = range,
                baseCurrencyCode = base,
                customRange = custom,
            )
            _uiState.update { cur ->
                if (cur.netWorthRange == range && (range != ReportTimeRange.CUSTOM || cur.netWorthCustomRange == custom)) {
                    cur.copy(netWorthHistoryPoints = points)
                } else cur
            }
        }
    }

    fun setNetWorthCustomRange(startDate: LocalDate, endDate: LocalDate) {
        val normalized = if (startDate.isAfter(endDate)) DateRange(endDate, startDate) else DateRange(startDate, endDate)
        _uiState.update { it.copy(netWorthRange = ReportTimeRange.CUSTOM, netWorthCustomRange = normalized) }
        viewModelScope.launch(Dispatchers.IO) {
            val base = _uiState.value.analytics?.baseCurrencyCode ?: _uiState.value.baseCurrency
            val points = container.analyticsService.computeNetWorthHistory(
                range = ReportTimeRange.CUSTOM,
                baseCurrencyCode = base,
                customRange = normalized,
            )
            _uiState.update { cur ->
                if (cur.netWorthRange == ReportTimeRange.CUSTOM && cur.netWorthCustomRange == normalized) {
                    cur.copy(netWorthHistoryPoints = points)
                } else cur
            }
        }
    }

    fun setReportAccount(accountId: String) {
        val cur = _uiState.value
        _uiState.update { it.copy(selectedReportAccountId = accountId) }
        refreshAccountHistory(accountId, cur.accountHistoryRange, cur.accountHistoryCustomRange)
    }

    fun setAccountHistoryRange(range: ReportTimeRange) {
        val cur = _uiState.value
        val accountId = cur.selectedReportAccountId
        _uiState.update { it.copy(accountHistoryRange = range) }
        if (accountId != null) {
            refreshAccountHistory(accountId, range, if (range == ReportTimeRange.CUSTOM) cur.accountHistoryCustomRange else null)
        }
    }

    fun setAccountHistoryCustomRange(startDate: LocalDate, endDate: LocalDate) {
        val normalized = if (startDate.isAfter(endDate)) DateRange(endDate, startDate) else DateRange(startDate, endDate)
        val accountId = _uiState.value.selectedReportAccountId
        _uiState.update { it.copy(accountHistoryRange = ReportTimeRange.CUSTOM, accountHistoryCustomRange = normalized) }
        if (accountId != null) {
            refreshAccountHistory(accountId, ReportTimeRange.CUSTOM, normalized)
        }
    }

    private fun refreshAccountHistory(accountId: String, range: ReportTimeRange, customRange: DateRange?) {
        viewModelScope.launch(Dispatchers.IO) {
            val history = container.analyticsService.computeAccountBalanceHistory(
                accountId = accountId,
                range = range,
                customRange = customRange,
            )
            _uiState.update { cur ->
                if (cur.selectedReportAccountId == accountId &&
                    cur.accountHistoryRange == range &&
                    (range != ReportTimeRange.CUSTOM || cur.accountHistoryCustomRange == customRange)
                ) {
                    cur.copy(accountBalanceHistory = history)
                } else {
                    cur
                }
            }
        }
    }

    fun setOverviewPeriodMode(mode: SpendingPeriodMode) {
        val anchor = _uiState.value.overviewAnchorDate
        _uiState.update { it.copy(overviewPeriodMode = mode) }
        refreshOverviewSpending(mode, anchor)
    }

    fun shiftOverviewPeriod(delta: Int) {
        val cur = _uiState.value
        val nextAnchor = DateFormatting.shiftAnchorDate(cur.overviewAnchorDate, cur.overviewPeriodMode, delta)
        _uiState.update { it.copy(overviewAnchorDate = nextAnchor) }
        refreshOverviewSpending(cur.overviewPeriodMode, nextAnchor)
    }

    fun setOverviewAnchorDate(date: LocalDate) {
        val mode = _uiState.value.overviewPeriodMode
        _uiState.update { it.copy(overviewAnchorDate = date) }
        refreshOverviewSpending(mode, date)
    }

    private fun refreshOverviewSpending(mode: SpendingPeriodMode, anchorDate: LocalDate) {
        viewModelScope.launch(Dispatchers.IO) {
            val base = _uiState.value.analytics?.baseCurrencyCode ?: _uiState.value.baseCurrency
            val summary = container.analyticsService.computeSpendingSummary(
                mode = mode,
                anchorDate = anchorDate,
                baseCurrencyCode = base,
            )
            _uiState.update { cur ->
                if (cur.overviewPeriodMode == mode && cur.overviewAnchorDate == anchorDate) {
                    cur.copy(overviewSpendingSummary = summary)
                } else {
                    cur
                }
            }
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun postStatusMessage(msg: String) {
        _uiState.update { it.copy(statusMessage = msg) }
    }

    fun toggleMaskAmounts() {
        val next = !_uiState.value.maskAmounts
        viewModelScope.launch(Dispatchers.IO) {
            container.setSetting(AppSettingKeys.MASK_AMOUNTS, next.toString())
            container.refreshWidgetSnapshot()
        }
    }

    fun completeOnboarding(baseCurrency: String, starterAccounts: List<OnboardingAccountChoice>) {
        viewModelScope.launch(Dispatchers.IO) {
            container.setSetting(AppSettingKeys.BASE_CURRENCY, baseCurrency)
            for (choice in starterAccounts) {
                container.accountService.createAccount(
                    name = choice.name,
                    type = choice.type,
                    bankProvider = choice.bankProvider,
                    currencyCode = choice.currencyCode,
                    openingBalanceMinor = choice.openingBalanceMinor,
                    lastFourDigits = choice.lastFourDigits,
                )
            }
            container.setSetting(AppSettingKeys.ONBOARDING_COMPLETED, "true")
            refreshAnalytics()
        }
    }

    fun loadDemoData() {
        viewModelScope.launch(Dispatchers.IO) {
            DemoDataSeeder.seedDemoPortfolio(container.database)
            refreshAnalytics()
            postStatusMessage("Kazakhstan demo portfolio loaded")
        }
    }

    fun resetAllData() {
        viewModelScope.launch(Dispatchers.IO) {
            DemoDataSeeder.clearUserData(container.database)
            refreshAnalytics()
            postStatusMessage("All financial data cleared")
        }
    }

    // --- Transactions & Inbox ---

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        viewModelScope.launch(Dispatchers.IO) {
            val results = if (query.isBlank()) {
                emptyList()
            } else {
                container.transactionService.searchFts(query)
            }
            _uiState.update { it.copy(searchResults = results) }
        }
    }

    fun createTransaction(request: CreateTransactionRequest, onDone: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                container.transactionService.createTransaction(request)
                refreshAnalytics()
            }.onSuccess {
                withContext(Dispatchers.Main) { onDone() }
            }.onFailure { err ->
                postStatusMessage(err.message ?: "Failed to save transaction")
            }
        }
    }

    fun updateTransaction(
        tx: TransactionRecord,
        splits: List<SplitInput>?,
        onDone: () -> Unit = {},
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                container.transactionService.updateTransaction(tx, splits)
                refreshAnalytics()
            }.onSuccess {
                withContext(Dispatchers.Main) { onDone() }
            }.onFailure { err ->
                postStatusMessage(err.message ?: "Failed to update transaction")
            }
        }
    }

    suspend fun fetchSplits(transactionId: String): List<TransactionSplitRecord> =
        withContext(Dispatchers.IO) { container.transactionService.fetchSplits(transactionId) }

    fun duplicateTransaction(transactionId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.transactionService.duplicateTransaction(transactionId)
            refreshAnalytics()
        }
    }

    fun deleteTransaction(transactionId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.transactionService.deleteTransaction(transactionId)
            refreshAnalytics()
        }
    }

    fun approveInboxItem(
        tx: TransactionRecord,
        categoryId: String,
        merchantName: String,
        learnRule: Boolean,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            container.transactionService.approvePendingReview(tx.id, categoryId, merchantName)
            if (learnRule && !tx.rawMerchant.isNullOrBlank()) {
                container.ruleEngine.learnRule(
                    rawMerchant = tx.rawMerchant!!,
                    categoryId = categoryId,
                    normalizedMerchant = merchantName,
                    accountId = tx.accountId,
                )
            }
            refreshAnalytics()
        }
    }

    fun convertInboxItemToTransfer(
        tx: TransactionRecord,
        fromAccountId: String,
        toAccountId: String,
        merchantName: String? = null,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                container.transactionService.convertToTransfer(
                    transactionId = tx.id,
                    fromAccountId = fromAccountId,
                    toAccountId = toAccountId,
                    merchantName = merchantName,
                )
                refreshAnalytics()
            }.onSuccess {
                val lang = currentAiLanguage()
                postStatusMessage(
                    if (lang == AiLanguage.RU) "Операция преобразована в перевод"
                    else "Converted to transfer",
                )
            }.onFailure { err ->
                postStatusMessage(err.message ?: "Failed to convert to transfer")
            }
        }
    }

    // --- Accounts, Manual Balance, Debts, Installments, Subscriptions, Budgets ---

    fun createAccount(
        name: String,
        type: AccountType,
        bankProvider: BankProvider,
        currencyCode: String,
        openingBalanceMinor: Long,
        lastFourDigits: String?,
        creditCardDetails: CreditCardDetailsRecord?,
        assetMetadata: AccountAssetMetadata? = null,
        onDone: () -> Unit = {},
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                container.accountService.createAccount(
                    name = name,
                    type = type,
                    bankProvider = bankProvider,
                    currencyCode = currencyCode,
                    openingBalanceMinor = openingBalanceMinor,
                    lastFourDigits = lastFourDigits,
                    creditCardDetails = creditCardDetails,
                    assetMetadata = assetMetadata,
                )
                refreshAnalytics()
            }.onSuccess {
                withContext(Dispatchers.Main) { onDone() }
            }.onFailure { err ->
                postStatusMessage(err.message ?: "Could not create account")
            }
        }
    }

    fun editManualBalance(
        accountId: String,
        targetBalanceMinor: Long,
        recordInHistory: Boolean,
        note: String? = null,
        onDone: () -> Unit = {},
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                container.accountService.setManualBalance(accountId, targetBalanceMinor, recordInHistory, note)
                refreshAnalytics()
            }.onSuccess {
                withContext(Dispatchers.Main) { onDone() }
            }
        }
    }

    fun updateAccountNameAndBalance(
        accountId: String,
        newName: String,
        targetBalanceMinor: Long,
        recordInHistory: Boolean,
        newType: AccountType? = null,
        includeInNetWorth: Boolean? = null,
        assetMetadata: AccountAssetMetadata? = null,
        note: String? = null,
        onDone: () -> Unit = {},
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                container.accountService.updateAccountDetails(
                    accountId = accountId,
                    newName = newName,
                    newType = newType,
                    targetBalanceMinor = targetBalanceMinor,
                    recordInHistory = recordInHistory,
                    includeInNetWorth = includeInNetWorth,
                    assetMetadata = assetMetadata,
                    note = note,
                )
                refreshAnalytics()
            }.onSuccess {
                withContext(Dispatchers.Main) { onDone() }
            }.onFailure { err ->
                postStatusMessage(err.message ?: "Failed to update account")
            }
        }
    }

    fun createInstallment(
        title: String,
        totalPrincipalMinor: Long,
        months: Int,
        accountId: String,
        categoryId: String?,
        currencyCode: String,
        onDone: () -> Unit = {},
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                container.installmentPlanner.createInstallmentPlan(
                    title = title,
                    totalPrincipalMinor = totalPrincipalMinor,
                    installmentsCount = months,
                    paymentAccountId = accountId,
                    categoryId = categoryId,
                    currencyCode = currencyCode,
                )
                refreshAnalytics()
            }.onSuccess {
                withContext(Dispatchers.Main) { onDone() }
            }.onFailure { err ->
                postStatusMessage(err.message ?: "Failed to create installment")
            }
        }
    }

    fun recordInstallmentPayment(debtId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                container.installmentPlanner.recordInstallmentPayment(debtId)
                refreshAnalytics()
            }.onFailure { postStatusMessage(it.message ?: "Error logging payment") }
        }
    }

    fun createDebt(
        counterpartyName: String,
        direction: DebtDirection,
        principalMinor: Long,
        currencyCode: String,
        note: String?,
        onDone: () -> Unit = {},
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                container.debtService.createLoan(counterpartyName, direction, principalMinor, currencyCode, note = note)
                refreshAnalytics()
            }.onSuccess {
                withContext(Dispatchers.Main) { onDone() }
            }
        }
    }

    fun recordDebtRepayment(debtId: String, accountId: String, amountMinor: Long, onDone: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                container.debtService.recordRepayment(debtId, accountId, amountMinor)
                refreshAnalytics()
            }.onSuccess {
                withContext(Dispatchers.Main) { onDone() }
            }
        }
    }

    fun settleDebt(debtId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.debtService.settleDebt(debtId)
            refreshAnalytics()
        }
    }

    fun createSubscription(
        title: String,
        accountId: String,
        amountMinor: Long,
        currencyCode: String,
        frequency: RecurringFrequency,
        nextDueDate: LocalDate,
        categoryId: String?,
        onDone: () -> Unit = {},
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                container.recurringService.createRule(
                    title = title,
                    type = TransactionType.EXPENSE,
                    accountId = accountId,
                    amountMinor = amountMinor,
                    currencyCode = currencyCode,
                    frequency = frequency,
                    nextDueDate = nextDueDate,
                    categoryId = categoryId,
                    isSubscription = true,
                )
                refreshAnalytics()
            }.onSuccess {
                withContext(Dispatchers.Main) { onDone() }
            }
        }
    }

    fun logSubscriptionPayment(ruleId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.recurringService.logPayment(ruleId)
            refreshAnalytics()
        }
    }

    fun deleteSubscription(ruleId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.recurringService.deleteRule(ruleId)
            refreshAnalytics()
        }
    }

    fun createBudget(
        name: String,
        categoryId: String?,
        currencyCode: String,
        limitMinor: Long,
        rolloverEnabled: Boolean,
        onDone: () -> Unit = {},
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                container.budgetService.createBudget(
                    name = name,
                    categoryId = categoryId,
                    currencyCode = currencyCode,
                    limitMinor = limitMinor,
                    periodType = BudgetPeriodType.MONTHLY,
                    rolloverEnabled = rolloverEnabled,
                )
                refreshAnalytics()
            }.onSuccess {
                withContext(Dispatchers.Main) { onDone() }
            }
        }
    }

    fun deleteBudget(budgetId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.budgetService.deleteBudget(budgetId)
            refreshAnalytics()
        }
    }

    // --- Settings, FX, Rules, Import/Export ---

    fun setAppLanguage(languageCode: String) {
        val normalized = when (languageCode.lowercase(Locale.ROOT)) {
            "ru" -> "ru"
            "en" -> "en"
            else -> "system"
        }
        _uiState.update { it.copy(appLanguage = normalized) }
        viewModelScope.launch(Dispatchers.IO) {
            container.setSetting(AppSettingKeys.APP_LANGUAGE, normalized)
            refreshAnalytics()
        }
    }

    fun setThemeMode(mode: String) {
        val normalized = when (mode.lowercase(Locale.ROOT)) {
            "light" -> "light"
            "dark" -> "dark"
            else -> "system"
        }
        _uiState.update { it.copy(themeMode = normalized) }
        viewModelScope.launch(Dispatchers.IO) {
            container.setSetting(AppSettingKeys.THEME_MODE, normalized)
        }
    }

    fun setBaseCurrency(code: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.setSetting(AppSettingKeys.BASE_CURRENCY, code)
            refreshAnalytics()
        }
    }

    fun setFirstDayOfMonth(day: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            container.setSetting(AppSettingKeys.FIRST_DAY_OF_MONTH, day.coerceIn(1, 28).toString())
            refreshAnalytics()
        }
    }

    fun setSettingFlag(key: String, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            container.setSetting(key, enabled.toString())
        }
    }

    fun syncFxRatesNow() {
        viewModelScope.launch(Dispatchers.IO) {
            val summary = container.fxRateSyncService.syncIfStale(force = true)
            refreshAnalytics()
            val msg = if (summary.updatedCount > 0) {
                "Updated ${summary.updatedCount} rates (${summary.sourcesSucceeded.joinToString()})"
            } else {
                summary.errorMessage ?: "Rates are up to date"
            }
            postStatusMessage(msg)
        }
    }

    fun addMerchantRule(pattern: String, matchType: MatchType, normalized: String, categoryId: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            val rule = MerchantRuleRecord(
                id = UUID.randomUUID().toString(),
                matchPattern = pattern.trim(),
                matchType = matchType,
                normalizedMerchant = normalized.trim().ifBlank { null },
                categoryId = categoryId,
                priority = 50,
                createdAt = DateFormatting.nowUtcIso(),
            )
            container.database.merchantRuleDao().upsert(rule.toEntity())
        }
    }

    fun deleteMerchantRule(ruleId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.database.merchantRuleDao().deleteById(ruleId)
        }
    }

    fun executeStatementImport(
        accountId: String,
        source: ImportSource,
        fileName: String?,
        rows: List<ParsedStatementTransaction>,
        preserveAccountBalance: Boolean = true,
        onResult: (ImportExecutionResult) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = container.importExecutionService.executeImport(
                targetAccountId = accountId,
                source = source,
                fileName = fileName,
                parsedTransactions = rows,
                preserveAccountBalance = preserveAccountBalance,
            )
            refreshAnalytics()
            withContext(Dispatchers.Main) { onResult(res) }
        }
    }

    fun rollbackImportBatch(batchId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val deleted = container.importExecutionService.rollbackImportBatch(batchId)
            refreshAnalytics()
            val msg = if (currentAiLanguage() == AiLanguage.RU) {
                "Удалено $deleted импортированных операций"
            } else {
                "Deleted $deleted imported transactions"
            }
            postStatusMessage(msg)
        }
    }

    fun cancelAiCategorization() {
        categorizationJob?.cancel()
        categorizationJob = null
        _uiState.update { it.copy(aiCategorizationProgress = AiCategorizationProgress()) }
    }

    /**
     * Categorizes all uncategorized transactions (or a specific [importBatchId]) using
     * local [RuleEngine] first and then **Gemini 4 Helium** (`gemini-4-helium`) in
     * merchant-deduplicated batches, moving categorized Inbox items straight to POSTED.
     */
    fun categorizeTransactionsWithHydrogen(importBatchId: String? = null) {
        if (_uiState.value.aiCategorizationProgress.isRunning) return

        categorizationJob = viewModelScope.launch(Dispatchers.IO) {
            val lang = currentAiLanguage()
            try {
                val txDao = container.database.transactionDao()
                val promotedCount = if (importBatchId == null) {
                    txDao.promoteCategorizedPendingToPosted(DateFormatting.nowUtcIso())
                } else {
                    0
                }
                val uncategorized = txDao.getUncategorized(importBatchId)
                if (uncategorized.isEmpty()) {
                    if (promotedCount > 0) {
                        refreshAnalytics()
                        postStatusMessage(
                            if (lang == AiLanguage.RU) "Подтверждено $promotedCount операций из Inbox"
                            else "Confirmed $promotedCount categorized Inbox transactions",
                        )
                    } else {
                        postStatusMessage(
                            if (lang == AiLanguage.RU) "Все операции уже распределены по категориям"
                            else "All transactions are already categorized",
                        )
                    }
                    return@launch
                }

                val categories = _uiState.value.categories.ifEmpty {
                    container.database.categoryDao().getAll().filter { it.isArchived == 0 }.map { it.toDomain() }
                }
                val categoriesById = categories.associateBy { it.id }
                val allGroups = AiCategorizationGrouper.groupTransactions(uncategorized)
                val totalTxCount = allGroups.sumOf { it.transactionIds.size }
                if (totalTxCount == 0) return@launch

                var processedTx = 0
                var categorizedTx = 0

                _uiState.update {
                    it.copy(
                        aiCategorizationProgress = AiCategorizationProgress(
                            isRunning = true,
                            processedTransactions = 0,
                            totalTransactions = totalTxCount,
                            categorizedTransactions = 0,
                            processedChunks = 0,
                            totalChunks = 1,
                            scopeBatchId = importBatchId,
                        ),
                    )
                }

                // Pass 1: Fast offline RuleEngine pass (strictly matching Expense vs Income kind)
                val unresolvedGroups = mutableListOf<MerchantCategorizationGroup>()
                val nowIso = DateFormatting.nowUtcIso()
                for (group in allGroups) {
                    val expectedKind = if (group.transactionType == TransactionType.INCOME) {
                        CategoryKind.INCOME
                    } else {
                        CategoryKind.EXPENSE
                    }
                    val ruleCatId = container.ruleEngine.classify(group.displayMerchant)
                        .categoryId
                        ?.takeIf { categoriesById[it]?.kind == expectedKind }
                    if (ruleCatId != null) {
                        group.transactionIds.chunked(SQLITE_BIND_CHUNK_SIZE).forEach { idChunk ->
                            txDao.bulkAssignCategory(idChunk, ruleCatId, nowIso)
                        }
                        processedTx += group.transactionIds.size
                        categorizedTx += group.transactionIds.size
                    } else {
                        unresolvedGroups.add(group)
                    }
                }

                // Pass 2: Gemini 4 Hydrogen structured merchant-batch categorization
                val chunks = unresolvedGroups.chunked(AI_CATEGORIZATION_CHUNK_SIZE)
                var failedChunks = 0

                _uiState.update {
                    it.copy(
                        aiCategorizationProgress = AiCategorizationProgress(
                            isRunning = true,
                            processedTransactions = processedTx,
                            totalTransactions = totalTxCount,
                            categorizedTransactions = categorizedTx,
                            processedChunks = 0,
                            totalChunks = chunks.size.coerceAtLeast(1),
                            scopeBatchId = importBatchId,
                        ),
                    )
                }

                for ((chunkIdx, chunk) in chunks.withIndex()) {
                    val chunkTxCount = chunk.sumOf { it.transactionIds.size }
                    val chunkMap = chunk.associateBy { it.groupKey }
                    try {
                        val assignments = container.firebaseAiLogic.categorizeMerchantBatch(
                            groups = chunk,
                            categories = categories,
                            language = lang,
                        )
                        val chunkNow = DateFormatting.nowUtcIso()
                        for ((groupKey, categoryId) in assignments) {
                            val group = chunkMap[groupKey] ?: continue
                            group.transactionIds.chunked(SQLITE_BIND_CHUNK_SIZE).forEach { idChunk ->
                                txDao.bulkAssignCategory(idChunk, categoryId, chunkNow)
                            }
                            categorizedTx += group.transactionIds.size
                            // Auto-learn reusable rules for non-generic expense merchants
                            if (group.transactionType == TransactionType.EXPENSE &&
                                categoryId != com.moneymanager.core.persistence.SystemCategoryIds.OTHER_EXPENSE
                            ) {
                                runCatching {
                                    container.ruleEngine.learnRule(
                                        rawMerchant = group.displayMerchant,
                                        categoryId = categoryId,
                                    )
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failedChunks++
                        Log.w("MainViewModel", "Helium categorization chunk ${chunkIdx + 1}/${chunks.size} failed", e)
                    }
                    processedTx += chunkTxCount
                    _uiState.update {
                        it.copy(
                            aiCategorizationProgress = AiCategorizationProgress(
                                isRunning = true,
                                processedTransactions = processedTx,
                                totalTransactions = totalTxCount,
                                categorizedTransactions = categorizedTx,
                                processedChunks = chunkIdx + 1,
                                totalChunks = chunks.size.coerceAtLeast(1),
                                scopeBatchId = importBatchId,
                            ),
                        )
                    }
                }

                refreshAnalytics()
                val summary = if (lang == AiLanguage.RU) {
                    if (failedChunks > 0 && categorizedTx == 0) {
                        "Не удалось связаться с Gemini Helium. Проверьте интернет и попробуйте снова."
                    } else {
                        "Gemini Helium: категоризировано $categorizedTx из $totalTxCount операций"
                    }
                } else {
                    if (failedChunks > 0 && categorizedTx == 0) {
                        "Could not reach Gemini Helium. Check your connection and try again."
                    } else {
                        "Gemini Helium categorized $categorizedTx of $totalTxCount transactions"
                    }
                }
                postStatusMessage(summary)
            } catch (e: CancellationException) {
                refreshAnalytics()
                val msg = if (lang == AiLanguage.RU) {
                    "AI-категоризация остановлена (уже обработанные операции сохранены)"
                } else {
                    "AI categorization stopped (completed batches were saved)"
                }
                postStatusMessage(msg)
                throw e
            } finally {
                categorizationJob = null
                _uiState.update { it.copy(aiCategorizationProgress = AiCategorizationProgress()) }
            }
        }
    }

    fun importMmBackup(
        bytes: ByteArray,
        fileName: String?,
        mode: MmBackupImportMode,
        onResult: (Result<MmBackupImportResult>) -> Unit = {},
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val outcome = runCatching {
                container.mmBackupImporter.importBytes(bytes, fileName, mode)
            }
            outcome.onSuccess { res ->
                refreshAnalytics()
                val total = res.transactionsImported + res.transfersImported
                val skippedSuffix = if (res.skippedDuplicates > 0) ", skipped ${res.skippedDuplicates}" else ""
                val msg = when {
                    res.mode == MmBackupImportMode.HISTORY_ONLY ->
                        "Added $total historical records for analytics$skippedSuffix"
                    res.accountsImported == 0 ->
                        "Merged $total records$skippedSuffix"
                    else ->
                        "Imported ${res.accountsImported} accounts and $total records$skippedSuffix"
                }
                postStatusMessage(msg)
            }.onFailure { err ->
                postStatusMessage(err.message ?: "Failed to import .mmbackup file")
            }
            withContext(Dispatchers.Main) { onResult(outcome) }
        }
    }

    // --- AI Chat & Settings ---

    fun askAi(question: String) {
        val trimmed = question.trim()
        if (trimmed.isEmpty() || _uiState.value.isAiThinking) return
        val priorHistory = _uiState.value.chatMessages
            .filter { !it.isError && it.text.isNotBlank() }
            .map { AiChatHistoryTurn(isUser = it.isUser, text = it.text) }

        val sessionId = _uiState.value.activeAiChatSessionId ?: UUID.randomUUID().toString()
        _uiState.update {
            it.copy(
                activeAiChatSessionId = sessionId,
                chatMessages = it.chatMessages + ChatMessage(isUser = true, text = trimmed),
                isAiThinking = true,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            persistActiveChatSession(sessionId)
            val lang = currentAiLanguage()
            val activeMode = AiEngineMode.fromDb(container.getSetting(AppSettingKeys.AI_MODE))
            val streamingId = UUID.randomUUID().toString()
            try {
                val snap = _uiState.value.analytics ?: container.analyticsService.buildFullSnapshot()
                val categories = _uiState.value.categories
                if (activeMode == AiEngineMode.BUILTIN_GEMINI) {
                    val selectedModel = GeminiModelOption.fromDb(container.getSetting(AppSettingKeys.AI_GEMINI_MODEL))
                    val selectedEffort = GeminiThinkingEffort.fromDb(container.getSetting(AppSettingKeys.AI_GEMINI_EFFORT))
                    val streamingLabel = "Gemini ${selectedModel.shortName}"
                    val response = container.firebaseAiLogic.answerStream(
                        question = trimmed,
                        history = priorHistory,
                        language = lang,
                        snapshot = snap,
                        categories = categories,
                        modelOption = selectedModel,
                        thinkingEffort = selectedEffort,
                        onReset = {
                            _uiState.update { state ->
                                if (state.activeAiChatSessionId != sessionId) state
                                else state.copy(chatMessages = state.chatMessages.filterNot { it.id == streamingId })
                            }
                        },
                        onChunk = { partialText ->
                            _uiState.update { state ->
                                if (state.activeAiChatSessionId != sessionId) return@update state
                                val exists = state.chatMessages.any { it.id == streamingId }
                                val updatedList = if (exists) {
                                    state.chatMessages.map { msg ->
                                        if (msg.id == streamingId) msg.copy(text = partialText, isStreaming = true) else msg
                                    }
                                } else {
                                    state.chatMessages + ChatMessage(
                                        id = streamingId,
                                        isUser = false,
                                        text = partialText,
                                        providerLabel = streamingLabel,
                                        isPrivateOnDevice = false,
                                        isStreaming = true,
                                    )
                                }
                                state.copy(chatMessages = updatedList)
                            }
                        },
                    )
                    val savedReport = response.savedReportDraft?.let { saveAiReportRecord(it) }
                    val createdBudgets = if (response.budgetDrafts.isNotEmpty()) {
                        val names = applyAiBudgetDrafts(response.budgetDrafts)
                        if (names.isNotEmpty()) refreshAnalytics()
                        names
                    } else emptyList()

                    _uiState.update { state ->
                        if (state.activeAiChatSessionId != sessionId) return@update state.copy(isAiThinking = false)
                        val exists = state.chatMessages.any { it.id == streamingId }
                        val finalMsg = ChatMessage(
                            id = streamingId,
                            isUser = false,
                            text = response.text,
                            chart = response.chart,
                            providerLabel = response.providerLabel,
                            isPrivateOnDevice = response.isPrivateOnDevice,
                            isStreaming = false,
                            savedReportId = savedReport?.id,
                            savedReportTitle = savedReport?.title,
                            createdBudgetNames = createdBudgets,
                        )
                        val updatedList = if (exists) {
                            state.chatMessages.map { if (it.id == streamingId) finalMsg else it }
                        } else {
                            state.chatMessages + finalMsg
                        }
                        state.copy(chatMessages = updatedList, isAiThinking = false)
                    }
                } else {
                    val lower = trimmed.lowercase(Locale.ROOT)
                    val wantsReport = matchesAnyPhrase(lower, REPORT_INTENT_KEYWORDS)
                    val wantsBudget = matchesAnyPhrase(lower, BUDGET_CREATE_INTENT_KEYWORDS)
                    var savedReport: SavedAiReport? = null
                    var createdBudgets: List<String> = emptyList()

                    val provider = container.activeAiProvider()
                    val response = if (wantsReport || wantsBudget) {
                        val sb = StringBuilder()
                        if (wantsReport) {
                            val rep = container.deterministicAi.generateOfflineReport(lang, snap)
                            savedReport = saveAiReportRecord(rep)
                            sb.appendLine(rep.bodyMarkdown)
                        }
                        if (wantsBudget) {
                            val drafts = container.deterministicAi.generateOfflineBudgets(lang, snap, categories)
                            createdBudgets = applyAiBudgetDrafts(drafts)
                            if (createdBudgets.isNotEmpty()) {
                                refreshAnalytics()
                                if (sb.isNotEmpty()) sb.appendLine()
                                val header = if (lang == AiLanguage.RU) "Созданы и сохранены бюджеты:" else "Created and saved budgets:"
                                sb.appendLine(header)
                                drafts.forEach { d ->
                                    val amt = com.moneymanager.core.domain.MoneyFormatting.format(d.limitMinor, d.currencyCode, stripZeroDecimals = true)
                                    sb.appendLine("- **${d.name}**: $amt")
                                }
                            }
                        }
                        com.moneymanager.core.ai.AiResponse(
                            text = sb.toString().trim().ifBlank { container.deterministicAi.answer(trimmed, lang, snap).text },
                            chart = savedReport?.chart,
                            providerLabel = if (lang == AiLanguage.RU) "Локальный анализ" else "On-Device AI",
                            isPrivateOnDevice = true,
                        )
                    } else {
                        runCatching {
                            provider.answer(trimmed, lang, snap)
                        }.getOrElse { err ->
                            if (err is CancellationException) throw err
                            Log.w(TAG, "Active AI provider (${provider.providerId}) failed, falling back to offline", err)
                            container.deterministicAi.answer(trimmed, lang, snap)
                        }
                    }
                    _uiState.update {
                        if (it.activeAiChatSessionId != sessionId) return@update it.copy(isAiThinking = false)
                        it.copy(
                            chatMessages = it.chatMessages + ChatMessage(
                                isUser = false,
                                text = response.text,
                                chart = response.chart,
                                providerLabel = response.providerLabel,
                                isPrivateOnDevice = response.isPrivateOnDevice,
                                savedReportId = savedReport?.id,
                                savedReportTitle = savedReport?.title,
                                createdBudgetNames = createdBudgets,
                            ),
                            isAiThinking = false,
                        )
                    }
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI generation timed out", e)
                val timeoutText = if (lang == AiLanguage.RU) {
                    "Превышено время ожидания ответа Gemini. Проверьте интернет и попробуйте ещё раз."
                } else {
                    "Gemini timed out. Please check your connection and try again."
                }
                _uiState.update { state ->
                    if (state.activeAiChatSessionId != sessionId) return@update state.copy(isAiThinking = false)
                    state.copy(
                        chatMessages = state.chatMessages.filterNot { it.id == streamingId } + ChatMessage(
                            isUser = false,
                            text = timeoutText,
                            providerLabel = "Gemini",
                            isPrivateOnDevice = false,
                            isError = true,
                        ),
                        isAiThinking = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI generation failed (mode=$activeMode)", e)
                val detail = e.localizedMessage?.takeIf { it.isNotBlank() }
                val errorText = if (activeMode == AiEngineMode.BUILTIN_GEMINI) {
                    if (lang == AiLanguage.RU) {
                        if (detail != null) "Ошибка Gemini: $detail" else "Не удалось получить ответ от Gemini. Попробуйте ещё раз."
                    } else {
                        if (detail != null) "Gemini error: $detail" else "Could not get a response from Gemini. Please try again."
                    }
                } else {
                    if (lang == AiLanguage.RU) {
                        "Не удалось обработать запрос. Попробуйте задать вопрос ещё раз."
                    } else {
                        "Could not process your question. Please try asking again."
                    }
                }
                _uiState.update { state ->
                    if (state.activeAiChatSessionId != sessionId) return@update state.copy(isAiThinking = false)
                    state.copy(
                        chatMessages = state.chatMessages.filterNot { it.id == streamingId } + ChatMessage(
                            isUser = false,
                            text = errorText,
                            providerLabel = if (activeMode == AiEngineMode.BUILTIN_GEMINI) {
                                "Gemini"
                            } else if (lang == AiLanguage.RU) {
                                "Локальный анализ"
                            } else {
                                "On-Device AI"
                            },
                            isPrivateOnDevice = activeMode != AiEngineMode.BUILTIN_GEMINI,
                            isError = true,
                        ),
                        isAiThinking = false,
                    )
                }
            } finally {
                _uiState.update {
                    if (it.isAiThinking) it.copy(isAiThinking = false) else it
                }
                persistActiveChatSession(sessionId)
            }
        }
    }

    fun startNewAiChat() {
        val currentSessionId = _uiState.value.activeAiChatSessionId
        val currentMessages = _uiState.value.chatMessages
        if (currentSessionId != null && currentMessages.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                persistChatSession(currentSessionId, currentMessages)
            }
        }
        _uiState.update {
            it.copy(
                activeAiChatSessionId = null,
                chatMessages = emptyList(),
                isAiThinking = false,
            )
        }
    }

    fun selectAiChatSession(sessionId: String) {
        val target = _uiState.value.aiChatSessions.firstOrNull { it.id == sessionId } ?: return
        _uiState.update {
            it.copy(
                activeAiChatSessionId = target.id,
                chatMessages = target.messages,
                isAiThinking = false,
            )
        }
    }

    fun deleteAiChatSession(sessionId: String) {
        val remaining = _uiState.value.aiChatSessions.filterNot { it.id == sessionId }
        val deletingActive = _uiState.value.activeAiChatSessionId == sessionId
        _uiState.update { cur ->
            cur.copy(
                aiChatSessions = remaining,
                activeAiChatSessionId = if (deletingActive) null else cur.activeAiChatSessionId,
                chatMessages = if (deletingActive) emptyList() else cur.chatMessages,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            saveChatSessions(remaining)
        }
    }

    fun clearAiChat() = startNewAiChat()

    private suspend fun persistActiveChatSession(sessionId: String) {
        val cur = _uiState.value
        if (cur.activeAiChatSessionId != sessionId) return
        val cleanMessages = cur.chatMessages.map { it.copy(isStreaming = false) }
        if (cleanMessages.isEmpty()) return
        persistChatSession(sessionId, cleanMessages)
    }

    private suspend fun persistChatSession(sessionId: String, messages: List<ChatMessage>) {
        val clean = messages.map { it.copy(isStreaming = false) }
        if (clean.isEmpty()) return
        val firstUserPrompt = clean.firstOrNull { it.isUser }?.text?.trim().orEmpty()
        val title = firstUserPrompt.take(56).ifBlank { "Chat" }
        val updatedSession = AiChatSession(
            id = sessionId,
            title = title,
            updatedAtIso = DateFormatting.nowUtcIso(),
            messages = clean,
        )
        val merged = (listOf(updatedSession) + _uiState.value.aiChatSessions.filterNot { it.id == sessionId })
            .take(MAX_SAVED_AI_SESSIONS)
        _uiState.update { it.copy(aiChatSessions = merged) }
        saveChatSessions(merged)
    }

    private suspend fun saveChatSessions(sessions: List<AiChatSession>) {
        runCatching {
            val encoded = json.encodeToString(sessions)
            container.setSetting(AppSettingKeys.AI_CHAT_SESSIONS_JSON, encoded)
        }
    }

    fun setInsightsSegment(segment: Int) {
        _uiState.update { it.copy(selectedInsightsSegment = segment.coerceIn(0, 1)) }
    }

    fun generateAndSaveAiReport(customPrompt: String? = null) {
        if (_uiState.value.isGeneratingAiReport) return
        _uiState.update { it.copy(isGeneratingAiReport = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val lang = currentAiLanguage()
            try {
                val snap = _uiState.value.analytics ?: container.analyticsService.buildFullSnapshot()
                val categories = _uiState.value.categories
                val activeMode = AiEngineMode.fromDb(container.getSetting(AppSettingKeys.AI_MODE))
                val report = if (activeMode == AiEngineMode.BUILTIN_GEMINI) {
                    val selectedModel = GeminiModelOption.fromDb(container.getSetting(AppSettingKeys.AI_GEMINI_MODEL))
                    val selectedEffort = GeminiThinkingEffort.fromDb(container.getSetting(AppSettingKeys.AI_GEMINI_EFFORT))
                    container.firebaseAiLogic.generateStructuredReport(
                        customPrompt = customPrompt,
                        language = lang,
                        snapshot = snap,
                        categories = categories,
                        modelOption = selectedModel,
                        thinkingEffort = selectedEffort,
                    )
                } else {
                    container.deterministicAi.generateOfflineReport(lang, snap)
                }
                saveAiReportRecord(report)
                val msg = if (lang == AiLanguage.RU) {
                    "Отчёт «${report.title}» сохранён"
                } else {
                    "Report \"${report.title}\" saved"
                }
                postStatusMessage(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to generate AI report", e)
                val errMsg = if (lang == AiLanguage.RU) {
                    "Не удалось создать AI-отчёт: ${e.localizedMessage ?: "ошибка сети"}"
                } else {
                    "Could not generate AI report: ${e.localizedMessage ?: "network error"}"
                }
                postStatusMessage(errMsg)
            } finally {
                _uiState.update { it.copy(isGeneratingAiReport = false) }
            }
        }
    }

    fun generateAndSaveAiBudgets(customPrompt: String? = null) {
        if (_uiState.value.isGeneratingAiBudgets) return
        _uiState.update { it.copy(isGeneratingAiBudgets = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val lang = currentAiLanguage()
            try {
                val snap = _uiState.value.analytics ?: container.analyticsService.buildFullSnapshot()
                val categories = _uiState.value.categories
                val activeMode = AiEngineMode.fromDb(container.getSetting(AppSettingKeys.AI_MODE))
                val drafts = if (activeMode == AiEngineMode.BUILTIN_GEMINI) {
                    val selectedModel = GeminiModelOption.fromDb(container.getSetting(AppSettingKeys.AI_GEMINI_MODEL))
                    val selectedEffort = GeminiThinkingEffort.fromDb(container.getSetting(AppSettingKeys.AI_GEMINI_EFFORT))
                    container.firebaseAiLogic.generateStructuredBudgets(
                        customPrompt = customPrompt,
                        language = lang,
                        snapshot = snap,
                        categories = categories,
                        modelOption = selectedModel,
                        thinkingEffort = selectedEffort,
                    )
                } else {
                    container.deterministicAi.generateOfflineBudgets(lang, snap, categories)
                }
                val savedNames = applyAiBudgetDrafts(drafts)
                if (savedNames.isNotEmpty()) {
                    refreshAnalytics()
                    val msg = if (lang == AiLanguage.RU) {
                        "Сохранено AI-бюджетов: ${savedNames.size}"
                    } else {
                        "Saved ${savedNames.size} AI budgets"
                    }
                    postStatusMessage(msg)
                } else {
                    val msg = if (lang == AiLanguage.RU) {
                        "Добавьте расходы, чтобы AI мог предложить бюджеты"
                    } else {
                        "Add expenses first so AI can tailor budgets"
                    }
                    postStatusMessage(msg)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to generate AI budgets", e)
                val errMsg = if (lang == AiLanguage.RU) {
                    "Не удалось создать AI-бюджеты: ${e.localizedMessage ?: "ошибка сети"}"
                } else {
                    "Could not create AI budgets: ${e.localizedMessage ?: "network error"}"
                }
                postStatusMessage(errMsg)
            } finally {
                _uiState.update { it.copy(isGeneratingAiBudgets = false) }
            }
        }
    }

    fun saveChatMessageAsReport(messageId: String) {
        val state = _uiState.value
        val idx = state.chatMessages.indexOfFirst { it.id == messageId }
        if (idx < 0) return
        val msg = state.chatMessages[idx]
        if (msg.isUser || msg.isError || msg.text.isBlank()) return

        val precedingQuestion = state.chatMessages.take(idx).lastOrNull { it.isUser }?.text?.trim()
        val lang = currentAiLanguage()
        val headingFromBody = msg.text.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("#") }
            ?.trimStart('#')
            ?.trim()
        val title = (headingFromBody ?: precedingQuestion ?: if (lang == AiLanguage.RU) "AI-отчёт из чата" else "AI Chat Report")
            .take(96)
        val snap = state.analytics
        val periodLabel = if (snap != null) {
            "${DateFormatting.formatLocalDate(snap.currentPeriod.range.startDate)} – ${DateFormatting.formatLocalDate(snap.currentPeriod.range.endDate)}"
        } else {
            DateFormatting.formatLocalDate(DateFormatting.todayUtc())
        }
        val report = SavedAiReport(
            id = UUID.randomUUID().toString(),
            title = title,
            periodLabel = periodLabel,
            summary = AiActionParser.extractFirstSummarySentence(msg.text),
            bodyMarkdown = msg.text,
            highlights = emptyList(),
            chart = msg.chart,
            createdAtIso = DateFormatting.nowUtcIso(),
            providerLabel = msg.providerLabel ?: "Gemini",
        )

        viewModelScope.launch(Dispatchers.IO) {
            saveAiReportRecord(report)
            _uiState.update { cur ->
                cur.copy(
                    chatMessages = cur.chatMessages.map { m ->
                        if (m.id == messageId) {
                            m.copy(savedReportId = report.id, savedReportTitle = report.title)
                        } else m
                    },
                )
            }
            val activeSessionId = _uiState.value.activeAiChatSessionId
            if (activeSessionId != null) {
                persistActiveChatSession(activeSessionId)
            }
            val toast = if (lang == AiLanguage.RU) "Отчёт сохранён в раздел «Отчёты»" else "Report saved to Reports"
            postStatusMessage(toast)
        }
    }

    fun deleteSavedAiReport(reportId: String) {
        val remaining = _uiState.value.savedAiReports.filterNot { it.id == reportId }
        _uiState.update { it.copy(savedAiReports = remaining) }
        viewModelScope.launch(Dispatchers.IO) {
            persistSavedReports(remaining)
        }
    }

    private suspend fun saveAiReportRecord(report: SavedAiReport): SavedAiReport {
        val merged = (listOf(report) + _uiState.value.savedAiReports.filterNot { it.id == report.id })
            .take(MAX_SAVED_AI_REPORTS)
        _uiState.update { it.copy(savedAiReports = merged) }
        persistSavedReports(merged)
        return report
    }

    private suspend fun persistSavedReports(reports: List<SavedAiReport>) {
        runCatching {
            container.setSetting(AppSettingKeys.SAVED_AI_REPORTS_JSON, json.encodeToString(reports))
        }
    }

    private fun decodeSavedReports(raw: String?): List<SavedAiReport> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString<List<SavedAiReport>>(raw)
        }.getOrDefault(emptyList())
    }

    private suspend fun applyAiBudgetDrafts(drafts: List<AiBudgetDraft>): List<String> {
        if (drafts.isEmpty()) return emptyList()
        val existingActive = container.database.budgetDao().getAll()
            .filter { it.isActive == 1 }
            .map { it.toDomain() }
            .toMutableList()
        val appliedNames = mutableListOf<String>()

        drafts.forEach { draft ->
            if (draft.limitMinor <= 0L || draft.name.isBlank()) return@forEach
            val periodType = if (draft.periodType.equals("weekly", ignoreCase = true)) {
                BudgetPeriodType.WEEKLY
            } else {
                BudgetPeriodType.MONTHLY
            }
            val existingMatch = existingActive.firstOrNull { existing ->
                if (draft.categoryId != null) {
                    existing.categoryId == draft.categoryId
                } else {
                    existing.categoryId == null && existing.name.equals(draft.name, ignoreCase = true)
                }
            }
            if (existingMatch != null) {
                val updated = existingMatch.copy(
                    name = draft.name,
                    limitMinor = draft.limitMinor,
                    currencyCode = draft.currencyCode,
                    periodType = periodType,
                    rolloverEnabled = draft.rolloverEnabled,
                )
                container.budgetService.updateBudget(updated)
                val idx = existingActive.indexOfFirst { it.id == existingMatch.id }
                if (idx >= 0) existingActive[idx] = updated
                appliedNames.add(updated.name)
            } else {
                val created = container.budgetService.createBudget(
                    name = draft.name,
                    categoryId = draft.categoryId,
                    currencyCode = draft.currencyCode,
                    limitMinor = draft.limitMinor,
                    periodType = periodType,
                    rolloverEnabled = draft.rolloverEnabled,
                )
                existingActive.add(created)
                appliedNames.add(created.name)
            }
        }
        return appliedNames
    }

    private fun matchesAnyPhrase(text: String, keywords: List<String>): Boolean =
        keywords.any { text.contains(it) }

    private fun decodeChatSessions(raw: String?): List<AiChatSession> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString<List<AiChatSession>>(raw)
        }.getOrDefault(emptyList())
    }

    private fun decodeAssetMetadata(raw: String?): Map<String, AccountAssetMetadata> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, AccountAssetMetadata>>(raw)
        }.getOrDefault(emptyMap())
    }

    fun updateGeminiConfig(model: GeminiModelOption, effort: GeminiThinkingEffort) {
        _uiState.update { it.copy(geminiModel = model, geminiEffort = effort) }
        viewModelScope.launch(Dispatchers.IO) {
            container.setSetting(AppSettingKeys.AI_GEMINI_MODEL, model.modelId)
            container.setSetting(AppSettingKeys.AI_GEMINI_EFFORT, effort.dbValue)
        }
    }

    fun updateAiSettings(
        mode: AiEngineMode,
        geminiModel: GeminiModelOption,
        geminiEffort: GeminiThinkingEffort,
        vendor: CloudAiVendor,
        endpoint: String,
        model: String,
        newApiKey: String?,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            container.setSetting(AppSettingKeys.AI_MODE, mode.dbValue)
            container.setSetting(AppSettingKeys.AI_GEMINI_MODEL, geminiModel.modelId)
            container.setSetting(AppSettingKeys.AI_GEMINI_EFFORT, geminiEffort.dbValue)
            container.setSetting(AppSettingKeys.AI_CLOUD_PROVIDER, vendor.dbValue)
            container.setSetting(AppSettingKeys.AI_CLOUD_ENDPOINT, endpoint.trim())
            container.setSetting(AppSettingKeys.AI_CLOUD_MODEL, model.trim())
            if (newApiKey != null) {
                container.secretStore.saveCloudApiKey(newApiKey)
            }
            _uiState.update {
                it.copy(
                    geminiModel = geminiModel,
                    geminiEffort = geminiEffort,
                    hasCloudApiKey = container.secretStore.hasCloudApiKey(),
                )
            }
            refreshAnalytics()
            postStatusMessage("AI settings saved")
        }
    }

    fun clearCloudApiKey() {
        container.secretStore.clearCloudApiKey()
        _uiState.update { it.copy(hasCloudApiKey = false) }
    }

    private fun currentAiLanguage(): AiLanguage {
        return when (_uiState.value.appLanguage) {
            "ru" -> AiLanguage.RU
            "en" -> AiLanguage.EN
            else -> if (Locale.getDefault().language.equals("ru", ignoreCase = true)) {
                AiLanguage.RU
            } else {
                AiLanguage.EN
            }
        }
    }

    companion object {
        private const val TAG = "MainViewModel"
        private const val MAX_SAVED_AI_SESSIONS = 40
        private const val MAX_SAVED_AI_REPORTS = 50
        private const val AI_CATEGORIZATION_CHUNK_SIZE = 40
        private const val SQLITE_BIND_CHUNK_SIZE = 500

        private val REPORT_INTENT_KEYWORDS = listOf(
            "сделай отчёт", "сделай отчет", "создай отчёт", "создай отчет",
            "сформируй отчёт", "сформируй отчет", "сохрани отчёт", "сохрани отчет",
            "подготовь отчёт", "подготовь отчет", "финансовый отчёт", "финансовый отчет",
            "create report", "generate report", "make a report", "save report", "financial report",
        )

        private val BUDGET_CREATE_INTENT_KEYWORDS = listOf(
            "создай бюджет", "сделай бюджет", "поставь бюджет", "добавь бюджет",
            "составь бюджет", "предложи и сохрани бюджет", "создай лимит",
            "create budget", "set budget", "add budget", "make budget", "generate budget", "save budget",
        )

        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return MainViewModel(container) as T
                }
            }
    }
}
