package com.example.features

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ai.AiChatHistoryTurn
import com.example.di.AppContainer
import com.moneymanager.core.ai.AiEngineMode
import com.moneymanager.core.ai.AiInsightItem
import com.moneymanager.core.ai.AiLanguage
import com.moneymanager.core.ai.AiMiniChart
import com.moneymanager.core.ai.CloudAiVendor
import com.moneymanager.core.ai.GeminiModelOption
import com.moneymanager.core.ai.GeminiThinkingEffort
import com.moneymanager.core.domain.AccountRecord
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.AccountWithBalance
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.BudgetPeriodType
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.CreditCardDetailsRecord
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.DebtDirection
import com.moneymanager.core.domain.DebtWithBalance
import com.moneymanager.core.domain.ExchangeRateRecord
import com.moneymanager.core.domain.ImportBatchRecord
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.MatchType
import com.moneymanager.core.domain.MerchantRuleRecord
import com.moneymanager.core.domain.RecurringFrequency
import com.moneymanager.core.domain.RecurringRuleRecord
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
import com.moneymanager.core.services.AnalyticsSnapshot
import com.moneymanager.core.services.CreateTransactionRequest
import com.moneymanager.core.services.PeriodFinancialSummary
import com.moneymanager.core.services.SplitInput
import com.moneymanager.core.services.SubscriptionCostSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val chart: AiMiniChart? = null,
    val providerLabel: String? = null,
    val isPrivateOnDevice: Boolean = true,
    val isError: Boolean = false,
    val isStreaming: Boolean = false,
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
    val overviewPeriodMode: SpendingPeriodMode = SpendingPeriodMode.MONTH,
    val overviewAnchorDate: LocalDate = DateFormatting.todayUtc(),
    val overviewSpendingSummary: PeriodFinancialSummary? = null,
    val aiInsights: List<AiInsightItem> = emptyList(),
    val chatMessages: List<ChatMessage> = emptyList(),
    val isAiThinking: Boolean = false,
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
                _uiState.update { cur ->
                    val vendor = CloudAiVendor.fromDb(map[AppSettingKeys.AI_CLOUD_PROVIDER])
                    val parsedGeminiModel = GeminiModelOption.fromDb(map[AppSettingKeys.AI_GEMINI_MODEL])
                    val parsedGeminiEffort = GeminiThinkingEffort.fromDb(map[AppSettingKeys.AI_GEMINI_EFFORT])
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
                        budgetAlertsEnabled = map[AppSettingKeys.BUDGET_ALERTS_ENABLED]?.toBooleanStrictOrNull() ?: true,
                        billAlertsEnabled = map[AppSettingKeys.BILL_ALERTS_ENABLED]?.toBooleanStrictOrNull() ?: true,
                        aiMode = AiEngineMode.fromDb(map[AppSettingKeys.AI_MODE]),
                        geminiModel = parsedGeminiModel,
                        geminiEffort = parsedGeminiEffort,
                        aiCloudVendor = vendor,
                        aiCloudEndpoint = map[AppSettingKeys.AI_CLOUD_ENDPOINT]?.ifBlank { null } ?: vendor.defaultEndpoint,
                        aiCloudModel = map[AppSettingKeys.AI_CLOUD_MODEL]?.ifBlank { null } ?: vendor.defaultModel,
                        accounts = accounts,
                        categories = categories.map { it.toDomain() },
                        recentTransactions = recent,
                        pendingReviewTransactions = pending,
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
    }

    fun refreshAnalytics() {
        viewModelScope.launch(Dispatchers.IO) {
            val snap = container.analyticsService.buildFullSnapshot()
            val curState = _uiState.value
            val spendingSummary = container.analyticsService.computeSpendingSummary(
                mode = curState.overviewPeriodMode,
                anchorDate = curState.overviewAnchorDate,
                baseCurrencyCode = snap.baseCurrencyCode,
            )
            val subSummary = container.recurringService.computeSubscriptionCostSummary(snap.baseCurrencyCode)
            val lang = currentAiLanguage()
            val insights = container.activeAiProvider().generateInsights(lang, snap)
            container.refreshWidgetSnapshot()
            _uiState.update {
                it.copy(
                    analytics = snap,
                    overviewSpendingSummary = spendingSummary,
                    subscriptionSummary = subSummary,
                    aiInsights = insights,
                )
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

    // --- Accounts, Manual Balance, Debts, Installments, Subscriptions, Budgets ---

    fun createAccount(
        name: String,
        type: AccountType,
        bankProvider: BankProvider,
        currencyCode: String,
        openingBalanceMinor: Long,
        lastFourDigits: String?,
        creditCardDetails: CreditCardDetailsRecord?,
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
        note: String? = null,
        onDone: () -> Unit = {},
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val trimmed = newName.trim()
                if (trimmed.isNotEmpty()) {
                    container.accountService.renameAccount(accountId, trimmed)
                }
                container.accountService.setManualBalance(accountId, targetBalanceMinor, recordInHistory, note)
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
        onResult: (ImportExecutionResult) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = container.importExecutionService.executeImport(accountId, source, fileName, rows)
            refreshAnalytics()
            withContext(Dispatchers.Main) { onResult(res) }
        }
    }

    fun rollbackImportBatch(batchId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val deleted = container.importExecutionService.rollbackImportBatch(batchId)
            refreshAnalytics()
            postStatusMessage("Rolled back $deleted imported transactions")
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
                postStatusMessage(
                    "Imported ${res.accountsImported} accounts and $total records$skippedSuffix",
                )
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

        _uiState.update {
            it.copy(
                chatMessages = it.chatMessages + ChatMessage(isUser = true, text = trimmed),
                isAiThinking = true,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val lang = currentAiLanguage()
            val activeMode = AiEngineMode.fromDb(container.getSetting(AppSettingKeys.AI_MODE))
            val streamingId = UUID.randomUUID().toString()
            try {
                val snap = _uiState.value.analytics ?: container.analyticsService.buildFullSnapshot()
                if (activeMode == AiEngineMode.BUILTIN_GEMINI) {
                    val selectedModel = GeminiModelOption.fromDb(container.getSetting(AppSettingKeys.AI_GEMINI_MODEL))
                    val selectedEffort = GeminiThinkingEffort.fromDb(container.getSetting(AppSettingKeys.AI_GEMINI_EFFORT))
                    val streamingLabel = "Gemini ${selectedModel.shortName}"
                    val response = container.firebaseAiLogic.answerStream(
                        question = trimmed,
                        history = priorHistory,
                        language = lang,
                        snapshot = snap,
                        modelOption = selectedModel,
                        thinkingEffort = selectedEffort,
                        onReset = {
                            _uiState.update { state ->
                                state.copy(chatMessages = state.chatMessages.filterNot { it.id == streamingId })
                            }
                        },
                        onChunk = { partialText ->
                            _uiState.update { state ->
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
                    _uiState.update { state ->
                        val exists = state.chatMessages.any { it.id == streamingId }
                        val finalMsg = ChatMessage(
                            id = streamingId,
                            isUser = false,
                            text = response.text,
                            chart = response.chart,
                            providerLabel = response.providerLabel,
                            isPrivateOnDevice = response.isPrivateOnDevice,
                            isStreaming = false,
                        )
                        val updatedList = if (exists) {
                            state.chatMessages.map { if (it.id == streamingId) finalMsg else it }
                        } else {
                            state.chatMessages + finalMsg
                        }
                        state.copy(chatMessages = updatedList, isAiThinking = false)
                    }
                } else {
                    val provider = container.activeAiProvider()
                    val response = runCatching {
                        provider.answer(trimmed, lang, snap)
                    }.getOrElse { err ->
                        if (err is CancellationException) throw err
                        Log.w(TAG, "Active AI provider (${provider.providerId}) failed, falling back to offline", err)
                        container.deterministicAi.answer(trimmed, lang, snap)
                    }
                    _uiState.update {
                        it.copy(
                            chatMessages = it.chatMessages + ChatMessage(
                                isUser = false,
                                text = response.text,
                                chart = response.chart,
                                providerLabel = response.providerLabel,
                                isPrivateOnDevice = response.isPrivateOnDevice,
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
            }
        }
    }

    fun clearAiChat() {
        _uiState.update { it.copy(chatMessages = emptyList(), isAiThinking = false) }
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

        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return MainViewModel(container) as T
                }
            }
    }
}
