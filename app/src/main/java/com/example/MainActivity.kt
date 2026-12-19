package com.example

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.configureAppCheck
import com.example.designsystem.AppTheme
import com.example.designsystem.MoneyManagerTheme
import com.example.features.MainViewModel
import com.example.features.accounts.AccountsScreen
import com.example.features.activity.ActivityScreen
import com.example.features.activity.TransactionDetailSheet
import com.example.features.ai.AiSettingsScreen
import com.example.features.ai.FinanceAiChatScreen
import com.example.features.importexport.ImportExportScreen
import com.example.features.insights.InsightsScreen
import com.example.features.onboarding.OnboardingScreen
import com.example.features.overview.InboxReviewSheet
import com.example.features.overview.OverviewScreen
import com.example.features.quickadd.QuickAddSheet
import com.example.features.settings.MerchantRulesScreen
import com.example.features.settings.SettingsScreen
import com.example.security.BiometricLockManager
import com.moneymanager.core.domain.TransactionRecord
import com.moneymanager.core.importexport.MmBackupImportMode
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.Locale

private enum class MainTab(val route: String, val labelRes: Int, val icon: ImageVector) {
    OVERVIEW("overview", R.string.tab_overview, Icons.Rounded.Dashboard),
    ACTIVITY("activity", R.string.tab_activity, Icons.AutoMirrored.Rounded.ReceiptLong),
    INSIGHTS("insights", R.string.tab_insights, Icons.Rounded.PieChart),
    ACCOUNTS("accounts", R.string.tab_accounts, Icons.Rounded.AccountBalanceWallet),
}

private enum class SecondaryRoute {
    SETTINGS,
    IMPORT_EXPORT,
    MERCHANT_RULES,
    AI_SETTINGS,
    AI_CHAT,
}

class MainActivity : FragmentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.factory((application as MoneyManagerApplication).container)
    }

    private val isLocked = MutableStateFlow(false)
    private val pendingOpenQuickAdd = MutableStateFlow(false)
    private val pendingOpenAiChat = MutableStateFlow(false)
    private val pendingSharedFile = MutableStateFlow<File?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val locked by isLocked.collectAsStateWithLifecycle()
            val openQuickAddTrigger by pendingOpenQuickAdd.collectAsStateWithLifecycle()
            val openAiChatTrigger by pendingOpenAiChat.collectAsStateWithLifecycle()
            val sharedFile by pendingSharedFile.collectAsStateWithLifecycle()

            val isDarkTheme = when (state.themeMode) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }

            LaunchedEffect(isDarkTheme) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !isDarkTheme
                controller.isAppearanceLightNavigationBars = !isDarkTheme
            }

            ProvideAppLocale(languageCode = state.appLanguage) {
                MoneyManagerTheme(darkTheme = isDarkTheme) {
                    LaunchedEffect(state.biometricLockEnabled) {
                        BiometricLockManager.setSecureScreen(this@MainActivity, state.biometricLockEnabled)
                    }

                    when {
                        !state.isInitialized -> {
                            Surface(modifier = Modifier.fillMaxSize()) {
                                Box(contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                            }
                        }

                        locked && state.biometricLockEnabled -> {
                            BiometricLockOverlay(
                                onUnlock = { triggerBiometricUnlock() },
                            )
                        }

                        !state.onboardingCompleted -> {
                            OnboardingScreen(
                                appLanguage = state.appLanguage,
                                onSetAppLanguage = viewModel::setAppLanguage,
                                onComplete = { currency, accounts ->
                                    viewModel.completeOnboarding(currency, accounts)
                                },
                                onLoadDemoData = { viewModel.loadDemoData() },
                                onImportMmBackup = { fileName, bytes ->
                                    viewModel.importMmBackup(
                                        bytes = bytes,
                                        fileName = fileName,
                                        mode = MmBackupImportMode.REPLACE,
                                    )
                                },
                            )
                        }

                        else -> {
                            MoneyManagerAppShell(
                                viewModel = viewModel,
                                openQuickAddTrigger = openQuickAddTrigger,
                                onConsumedQuickAdd = { pendingOpenQuickAdd.value = false },
                                openAiChatTrigger = openAiChatTrigger,
                                onConsumedAiChat = { pendingOpenAiChat.value = false },
                                sharedFile = sharedFile,
                                onConsumedSharedFile = { pendingSharedFile.value = null },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onPause() {
        super.onPause()
        // Protect recent-apps thumbnail whenever leaving the app
        BiometricLockManager.setSecureScreen(this, true)
        if (viewModel.uiState.value.biometricLockEnabled) {
            isLocked.value = true
        }
    }

    override fun onResume() {
        super.onResume()
        com.example.notifications.NotificationCaptureMonitor.requestRebindIfPermitted(this)
        val bioEnabled = viewModel.uiState.value.biometricLockEnabled
        BiometricLockManager.setSecureScreen(this, bioEnabled)
        if (bioEnabled && isLocked.value) {
            triggerBiometricUnlock()
        }
    }

    private fun triggerBiometricUnlock() {
        val lockManager = (application as MoneyManagerApplication).container.biometricLockManager
        if (!lockManager.canAuthenticate()) {
            isLocked.value = false
            return
        }
        lockManager.authenticate(
            activity = this,
            title = getString(R.string.lock_screen_title),
            subtitle = getString(R.string.lock_screen_subtitle),
            onSuccess = { isLocked.value = false },
            onFailure = { /* Keep locked until user retries */ },
        )
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val host = intent.data?.host
                when (host) {
                    "quick-add" -> pendingOpenQuickAdd.value = true
                    "ai" -> pendingOpenAiChat.value = true
                }
            }

            Intent.ACTION_SEND -> {
                val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) {
                    val container = (application as MoneyManagerApplication).container
                    val name = runCatching {
                        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        }
                    }.getOrNull()?.takeIf { it.isNotBlank() }
                        ?: uri.lastPathSegment?.substringAfterLast('/')
                        ?: "shared_statement.pdf"
                    runCatching {
                        contentResolver.openInputStream(uri)?.use { stream ->
                            val staged = container.sharedImportInbox.stageFile(name, stream.readBytes())
                            pendingSharedFile.value = staged.file
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoneyManagerAppShell(
    viewModel: MainViewModel,
    openQuickAddTrigger: Boolean,
    onConsumedQuickAdd: () -> Unit,
    openAiChatTrigger: Boolean,
    onConsumedAiChat: () -> Unit,
    sharedFile: File?,
    onConsumedSharedFile: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var activeTab by remember { mutableStateOf(MainTab.OVERVIEW) }
    var secondaryRoute by remember { mutableStateOf<SecondaryRoute?>(null) }
    var showQuickAddSheet by remember { mutableStateOf(false) }
    var showInboxSheet by remember { mutableStateOf(false) }
    var selectedTxForDetail by remember { mutableStateOf<TransactionRecord?>(null) }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    LaunchedEffect(openQuickAddTrigger) {
        if (openQuickAddTrigger) {
            showQuickAddSheet = true
            onConsumedQuickAdd()
        }
    }

    LaunchedEffect(openAiChatTrigger) {
        if (openAiChatTrigger) {
            secondaryRoute = SecondaryRoute.AI_CHAT
            onConsumedAiChat()
        }
    }

    LaunchedEffect(sharedFile) {
        if (sharedFile != null) {
            secondaryRoute = SecondaryRoute.IMPORT_EXPORT
        }
    }

    when (secondaryRoute) {
        SecondaryRoute.SETTINGS -> {
            SettingsScreen(
                state = state,
                onSetAppLanguage = viewModel::setAppLanguage,
                onSetThemeMode = viewModel::setThemeMode,
                onSetBaseCurrency = viewModel::setBaseCurrency,
                onSetFirstDayOfMonth = viewModel::setFirstDayOfMonth,
                onSyncFxRates = viewModel::syncFxRatesNow,
                onSetFlag = viewModel::setSettingFlag,
                onOpenMerchantRules = { secondaryRoute = SecondaryRoute.MERCHANT_RULES },
                onOpenImportExport = { secondaryRoute = SecondaryRoute.IMPORT_EXPORT },
                onOpenAiSettings = { secondaryRoute = SecondaryRoute.AI_SETTINGS },
                onLoadDemoData = viewModel::loadDemoData,
                onResetAllData = viewModel::resetAllData,
                onBack = { secondaryRoute = null },
            )
            return
        }

        SecondaryRoute.IMPORT_EXPORT -> {
            ImportExportScreen(
                state = state,
                viewModel = viewModel,
                initialStagedFile = sharedFile,
                onConsumeStagedFile = onConsumedSharedFile,
                onBack = { secondaryRoute = SecondaryRoute.SETTINGS },
            )
            return
        }

        SecondaryRoute.MERCHANT_RULES -> {
            MerchantRulesScreen(
                state = state,
                onAddRule = viewModel::addMerchantRule,
                onDeleteRule = viewModel::deleteMerchantRule,
                onBack = { secondaryRoute = SecondaryRoute.SETTINGS },
            )
            return
        }

        SecondaryRoute.AI_SETTINGS -> {
            AiSettingsScreen(
                state = state,
                onSave = viewModel::updateAiSettings,
                onClearKey = viewModel::clearCloudApiKey,
                onBack = { secondaryRoute = SecondaryRoute.SETTINGS },
            )
            return
        }

        SecondaryRoute.AI_CHAT -> {
            FinanceAiChatScreen(
                state = state,
                onAsk = viewModel::askAi,
                onNewChat = viewModel::startNewAiChat,
                onSelectSession = viewModel::selectAiChatSession,
                onDeleteSession = viewModel::deleteAiChatSession,
                onUpdateGeminiConfig = viewModel::updateGeminiConfig,
                onSaveMessageAsReport = viewModel::saveChatMessageAsReport,
                onOpenReportsTab = { segment ->
                    viewModel.setInsightsSegment(segment)
                    activeTab = MainTab.INSIGHTS
                    secondaryRoute = null
                },
                onOpenAiSettings = { secondaryRoute = SecondaryRoute.AI_SETTINGS },
                onVoiceUnavailable = viewModel::postStatusMessage,
                onBack = { secondaryRoute = null },
            )
            return
        }

        null -> Unit
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(activeTab.labelRes)) },
                actions = {
                    IconButton(
                        onClick = { secondaryRoute = SecondaryRoute.AI_CHAT },
                        modifier = Modifier.testTag("topbar_ai_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = stringResource(R.string.action_ask_ai),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(
                        onClick = { secondaryRoute = SecondaryRoute.SETTINGS },
                        modifier = Modifier.testTag("topbar_settings_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.action_settings),
                        )
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar(modifier = Modifier.testTag("main_navigation_bar")) {
                listOf(MainTab.OVERVIEW, MainTab.ACTIVITY).forEach { tab ->
                    NavigationBarItem(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        icon = { Icon(tab.icon, contentDescription = stringResource(tab.labelRes)) },
                        label = {
                            Text(
                                text = stringResource(tab.labelRes),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier.testTag("nav_tab_${tab.route}"),
                    )
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        onClick = { showQuickAddSheet = true },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("bottombar_quick_add_button"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.action_add),
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                }

                listOf(MainTab.INSIGHTS, MainTab.ACCOUNTS).forEach { tab ->
                    NavigationBarItem(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        icon = { Icon(tab.icon, contentDescription = stringResource(tab.labelRes)) },
                        label = {
                            Text(
                                text = stringResource(tab.labelRes),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier.testTag("nav_tab_${tab.route}"),
                    )
                }
            }
        },
    ) { innerPadding ->
        when (activeTab) {
            MainTab.OVERVIEW -> {
                OverviewScreen(
                    uiState = state,
                    onSelectPeriodMode = viewModel::setOverviewPeriodMode,
                    onShiftPeriod = viewModel::shiftOverviewPeriod,
                    onSelectAnchorDate = viewModel::setOverviewAnchorDate,
                    onOpenInbox = { showInboxSheet = true },
                    onOpenAiChat = { secondaryRoute = SecondaryRoute.AI_CHAT },
                    contentPadding = innerPadding,
                )
            }

            MainTab.ACTIVITY -> {
                ActivityScreen(
                    uiState = state,
                    onSearchQueryChange = viewModel::updateSearchQuery,
                    onSelectTransaction = { selectedTxForDetail = it },
                    onDuplicateTransaction = viewModel::duplicateTransaction,
                    onDeleteTransaction = viewModel::deleteTransaction,
                    onCategorizeWithHydrogen = { viewModel.categorizeTransactionsWithHydrogen() },
                    onCancelAiCategorization = viewModel::cancelAiCategorization,
                    onRollbackImportBatch = viewModel::rollbackImportBatch,
                    onCategorizeBatchWithHydrogen = { batchId ->
                        viewModel.categorizeTransactionsWithHydrogen(batchId)
                    },
                    contentPadding = innerPadding,
                )
            }

            MainTab.INSIGHTS -> {
                InsightsScreen(
                    state = state,
                    onSelectSegment = viewModel::setInsightsSegment,
                    onAskAi = { secondaryRoute = SecondaryRoute.AI_CHAT },
                    onGenerateAiReport = { viewModel.generateAndSaveAiReport() },
                    onDeleteAiReport = viewModel::deleteSavedAiReport,
                    onGenerateAiBudgets = { viewModel.generateAndSaveAiBudgets() },
                    onSelectCashFlowRange = viewModel::setCashFlowRange,
                    onSelectCashFlowCustomRange = viewModel::setCashFlowCustomRange,
                    onSelectNetWorthRange = viewModel::setNetWorthRange,
                    onSelectNetWorthCustomRange = viewModel::setNetWorthCustomRange,
                    onSelectReportAccount = viewModel::setReportAccount,
                    onSelectAccountHistoryRange = viewModel::setAccountHistoryRange,
                    onSelectAccountHistoryCustomRange = viewModel::setAccountHistoryCustomRange,
                    onCreateBudget = { name, catId, limitMinor, rollover ->
                        viewModel.createBudget(name, catId, state.baseCurrency, limitMinor, rollover)
                    },
                    onDeleteBudget = viewModel::deleteBudget,
                    modifier = Modifier.padding(innerPadding),
                )
            }

            MainTab.ACCOUNTS -> {
                AccountsScreen(
                    state = state,
                    onToggleMask = viewModel::toggleMaskAmounts,
                    onCreateAccount = { name, type, bank, curr, opening, last4, cc, assetMeta ->
                        viewModel.createAccount(
                            name = name,
                            type = type,
                            bankProvider = bank,
                            currencyCode = curr,
                            openingBalanceMinor = opening,
                            lastFourDigits = last4,
                            creditCardDetails = cc,
                            assetMetadata = assetMeta,
                        )
                    },
                    onUpdateAccount = { accId, newName, newType, target, recordInHistory, includeInNetWorth, assetMeta ->
                        viewModel.updateAccountNameAndBalance(
                            accountId = accId,
                            newName = newName,
                            targetBalanceMinor = target,
                            recordInHistory = recordInHistory,
                            newType = newType,
                            includeInNetWorth = includeInNetWorth,
                            assetMetadata = assetMeta,
                        )
                    },
                    onCreateInstallment = { title, total, months, accId, curr ->
                        viewModel.createInstallment(title, total, months, accId, null, curr)
                    },
                    onRecordInstallmentPayment = viewModel::recordInstallmentPayment,
                    onCreateDebt = { cp, dir, principal, curr, note ->
                        viewModel.createDebt(cp, dir, principal, curr, note)
                    },
                    onRecordDebtRepayment = { debtId, accId, amt ->
                        viewModel.recordDebtRepayment(debtId, accId, amt)
                    },
                    onSettleDebt = viewModel::settleDebt,
                    onCreateSubscription = { title, accId, amt, curr, freq, due ->
                        viewModel.createSubscription(title, accId, amt, curr, freq, due, null)
                    },
                    onLogSubscriptionPayment = viewModel::logSubscriptionPayment,
                    onDeleteSubscription = viewModel::deleteSubscription,
                    modifier = Modifier.padding(innerPadding),
                )
            }
        }
    }

    if (showQuickAddSheet) {
        QuickAddSheet(
            accounts = state.accounts,
            categories = state.categories,
            fxConverter = viewModel.container.fxConverter,
            receiptTextParser = viewModel.container.receiptTextParser,
            onSave = { req ->
                viewModel.createTransaction(req) { showQuickAddSheet = false }
            },
            onDismiss = { showQuickAddSheet = false },
        )
    }

    if (showInboxSheet) {
        InboxReviewSheet(
            pendingTransactions = state.pendingReviewTransactions,
            accounts = state.accounts,
            categories = state.categories,
            aiCategorizationProgress = state.aiCategorizationProgress,
            onApprove = viewModel::approveInboxItem,
            onConvertToTransfer = viewModel::convertInboxItemToTransfer,
            onDelete = viewModel::deleteTransaction,
            onCategorizeWithHelium = { viewModel.categorizeTransactionsWithHydrogen() },
            onCancelAiCategorization = viewModel::cancelAiCategorization,
            onDismiss = { showInboxSheet = false },
        )
    }

    selectedTxForDetail?.let { tx ->
        TransactionDetailSheet(
            transaction = tx,
            categories = state.categories,
            loadSplits = { viewModel.fetchSplits(it) },
            onSave = { updated, splits ->
                viewModel.updateTransaction(updated, splits) { selectedTxForDetail = null }
            },
            onDelete = { id ->
                viewModel.deleteTransaction(id)
                selectedTxForDetail = null
            },
            onDismiss = { selectedTxForDetail = null },
        )
    }
}

@Composable
private fun BiometricLockOverlay(onUnlock: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(AppTheme.SpacingLg),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp),
            )
            Spacer(modifier = Modifier.height(AppTheme.SpacingMd))
            Text(
                text = stringResource(R.string.lock_screen_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
            Text(
                text = stringResource(R.string.lock_screen_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(AppTheme.SpacingLg))
            Button(
                onClick = onUnlock,
                modifier = Modifier.testTag("biometric_unlock_button"),
            ) {
                Text(stringResource(R.string.lock_screen_unlock))
            }
        }
    }
}

internal fun resolveAppLocale(languageCode: String, systemLocale: Locale): Locale = when (languageCode) {
    "ru" -> Locale.forLanguageTag("ru")
    "en" -> Locale.forLanguageTag("en")
    else -> systemLocale
}

internal fun createLocalizedContext(baseContext: Context, locale: Locale): Pair<Context, Configuration> {
    val config = Configuration(baseContext.resources.configuration).apply {
        setLocale(locale)
        setLayoutDirection(locale)
    }
    val configContext = baseContext.createConfigurationContext(config)
    val wrapper = object : ContextWrapper(baseContext) {
        override fun getResources(): Resources = configContext.resources
        override fun getAssets(): AssetManager = configContext.assets
    }
    return wrapper to config
}

@Composable
private fun ProvideAppLocale(
    languageCode: String,
    content: @Composable () -> Unit,
) {
    val baseContext = LocalContext.current
    val systemLocale = remember { Locale.getDefault() }
    val targetLocale = remember(languageCode, systemLocale) {
        resolveAppLocale(languageCode, systemLocale)
    }

    val (localizedContext, localizedConfig) = remember(baseContext, targetLocale) {
        Locale.setDefault(targetLocale)
        createLocalizedContext(baseContext, targetLocale)
    }

    CompositionLocalProvider(
        LocalContext provides localizedContext,
        LocalConfiguration provides localizedConfig,
    ) {
        content()
    }
}

