package com.example.di

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.example.ai.FirebaseAiLogicProvider
import com.example.ai.GeminiNanoAiProvider
import com.example.security.BiometricLockManager
import com.example.security.KeystoreSecretStore
import com.example.widget.NetWorthGlanceWidget
import com.moneymanager.core.ai.AiEngineMode
import com.moneymanager.core.ai.ByokCloudAiProvider
import com.moneymanager.core.ai.ByokCloudConfig
import com.moneymanager.core.ai.CloudAiVendor
import com.moneymanager.core.ai.DeterministicFinanceAiProvider
import com.moneymanager.core.ai.FinanceAiProvider
import com.moneymanager.core.automation.Deduplicator
import com.moneymanager.core.automation.RuleEngine
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.importexport.BackupService
import com.moneymanager.core.importexport.FreedomPdfParser
import com.moneymanager.core.importexport.HalykPdfParser
import com.moneymanager.core.importexport.ImportExecutionService
import com.moneymanager.core.importexport.KaspiPdfParser
import com.moneymanager.core.importexport.MmBackupImporter
import com.moneymanager.core.importexport.ReceiptTextParser
import com.moneymanager.core.importexport.UniversalCsvImporter
import com.moneymanager.core.persistence.AppSettingEntity
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.SeedData
import com.moneymanager.core.persistence.SharedImportInbox
import com.moneymanager.core.persistence.WidgetSnapshotStore
import com.moneymanager.core.services.AccountService
import com.moneymanager.core.services.AnalyticsService
import com.moneymanager.core.services.BudgetService
import com.moneymanager.core.services.DebtService
import com.moneymanager.core.services.FxConverter
import com.moneymanager.core.services.FxRateSyncService
import com.moneymanager.core.services.InstallmentPlanner
import com.moneymanager.core.services.RecurringService
import com.moneymanager.core.services.TransactionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AppContainer(private val appContext: Context) {
    val database: MoneyManagerDatabase = MoneyManagerDatabase.buildPersistent(appContext)
    val secretStore: KeystoreSecretStore = KeystoreSecretStore(appContext)
    val biometricLockManager: BiometricLockManager = BiometricLockManager(appContext)
    val widgetSnapshotStore: WidgetSnapshotStore = WidgetSnapshotStore(appContext.filesDir)
    val sharedImportInbox: SharedImportInbox = SharedImportInbox(appContext.filesDir)

    val fxConverter: FxConverter = FxConverter(database)
    val fxRateSyncService: FxRateSyncService = FxRateSyncService(database)
    val accountService: AccountService = AccountService(database, fxConverter)
    val transactionService: TransactionService = TransactionService(database, fxConverter)
    val analyticsService: AnalyticsService = AnalyticsService(database, fxConverter)
    val installmentPlanner: InstallmentPlanner = InstallmentPlanner(database, fxConverter)
    val debtService: DebtService = DebtService(database, fxConverter)
    val recurringService: RecurringService = RecurringService(database, fxConverter)
    val budgetService: BudgetService = BudgetService(database)

    val ruleEngine: RuleEngine = RuleEngine(database)
    val deduplicator: Deduplicator = Deduplicator(database)
    val kaspiPdfParser: KaspiPdfParser = KaspiPdfParser(ruleEngine)
    val freedomPdfParser: FreedomPdfParser = FreedomPdfParser(ruleEngine)
    val halykPdfParser: HalykPdfParser = HalykPdfParser(ruleEngine)
    val csvImporter: UniversalCsvImporter = UniversalCsvImporter(ruleEngine)
    val receiptTextParser: ReceiptTextParser = ReceiptTextParser(ruleEngine)
    val importExecutionService: ImportExecutionService = ImportExecutionService(database, deduplicator, fxConverter)
    val backupService: BackupService = BackupService(database)
    val mmBackupImporter: MmBackupImporter = MmBackupImporter(database, appContext.cacheDir, fxConverter)

    val deterministicAi: DeterministicFinanceAiProvider = DeterministicFinanceAiProvider()
    val firebaseAiLogic: FirebaseAiLogicProvider = FirebaseAiLogicProvider(deterministicAi)
    val geminiNanoAi: GeminiNanoAiProvider = GeminiNanoAiProvider(appContext, deterministicAi)
    val byokCloudAi: ByokCloudAiProvider = ByokCloudAiProvider(
        configProvider = { loadCloudAiConfig() },
        fallback = deterministicAi,
    )

    suspend fun initializeDatabase() = withContext(Dispatchers.IO) {
        SeedData.ensureSeeded(database)
        refreshWidgetSnapshot()
    }

    suspend fun setSetting(key: String, value: String) = withContext(Dispatchers.IO) {
        database.appSettingDao().upsert(AppSettingEntity(key, value, DateFormatting.nowUtcIso()))
    }

    suspend fun getSetting(key: String): String? = withContext(Dispatchers.IO) {
        database.appSettingDao().getValue(key)
    }

    suspend fun activeAiProvider(): FinanceAiProvider {
        val mode = AiEngineMode.fromDb(getSetting(AppSettingKeys.AI_MODE))
        return when (mode) {
            AiEngineMode.BUILTIN_GEMINI -> firebaseAiLogic
            AiEngineMode.DETERMINISTIC -> deterministicAi
            AiEngineMode.ON_DEVICE_NANO -> if (geminiNanoAi.isAvailable()) geminiNanoAi else deterministicAi
            AiEngineMode.CLOUD_BYOK -> if (byokCloudAi.isAvailable()) byokCloudAi else deterministicAi
        }
    }

    suspend fun refreshWidgetSnapshot() = withContext(Dispatchers.IO) {
        runCatching {
            val snapshot = analyticsService.buildWidgetSnapshot()
            widgetSnapshotStore.write(snapshot)
            NetWorthGlanceWidget().updateAll(appContext)
        }
    }

    private suspend fun loadCloudAiConfig(): ByokCloudConfig? {
        val vendor = CloudAiVendor.fromDb(getSetting(AppSettingKeys.AI_CLOUD_PROVIDER))
        val endpoint = getSetting(AppSettingKeys.AI_CLOUD_ENDPOINT)?.ifBlank { null } ?: vendor.defaultEndpoint
        val model = getSetting(AppSettingKeys.AI_CLOUD_MODEL)?.ifBlank { null } ?: vendor.defaultModel
        return ByokCloudConfig(
            vendor = vendor,
            endpointUrl = endpoint,
            modelName = model,
            apiKeyProvider = { secretStore.readCloudApiKey() },
        )
    }
}
