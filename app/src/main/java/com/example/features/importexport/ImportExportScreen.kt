package com.example.features.importexport

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.designsystem.AppTheme
import com.example.designsystem.MoneyText
import com.example.designsystem.SectionHeader
import com.example.features.MainUiState
import com.example.features.MainViewModel
import com.moneymanager.core.domain.ImportBatchRecord
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.importexport.CsvColumnMapping
import com.moneymanager.core.importexport.CsvPreview
import com.moneymanager.core.importexport.ImportExecutionService
import com.moneymanager.core.importexport.MmBackupImportMode
import com.moneymanager.core.importexport.MmBackupPreview
import com.moneymanager.core.importexport.ParsedStatementTransaction
import com.moneymanager.core.importexport.PdfTextExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File

private enum class StatementFormatOption(val label: String) {
    AUTO("Auto"),
    MMBACKUP(".mmbackup"),
    KASPI_PDF("Kaspi PDF"),
    FREEDOM_PDF("Freedom PDF"),
    HALYK_PDF("Halyk PDF"),
    CSV("Universal CSV"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportExportScreen(
    state: MainUiState,
    viewModel: MainViewModel,
    initialStagedFile: File? = null,
    onConsumeStagedFile: () -> Unit = {},
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var formatOption by remember { mutableStateOf(StatementFormatOption.AUTO) }
    var targetAccountId by remember {
        mutableStateOf(ImportExecutionService.ANALYTICS_ARCHIVE_ACCOUNT_SENTINEL)
    }
    var preserveAccountBalance by remember { mutableStateOf(true) }
    var autoCategorizeWithAi by remember { mutableStateOf(true) }
    var batchPendingDelete by remember { mutableStateOf<ImportBatchRecord?>(null) }
    var selectedFileName by remember { mutableStateOf<String?>(null) }
    var parsedRows by remember { mutableStateOf<List<ParsedStatementTransaction>>(emptyList()) }
    var detectedSource by remember { mutableStateOf(ImportSource.GENERIC_CSV) }

    // CSV interactive column mapper state
    var csvRawBytes by remember { mutableStateOf<ByteArray?>(null) }
    var csvPreview by remember { mutableStateOf<CsvPreview?>(null) }
    var csvDateCol by remember { mutableIntStateOf(0) }
    var csvAmountCol by remember { mutableIntStateOf(1) }
    var csvMerchantCol by remember { mutableIntStateOf(2) }

    // .mmbackup preview state
    var mmBackupBytes by remember { mutableStateOf<ByteArray?>(null) }
    var mmBackupPreview by remember { mutableStateOf<MmBackupPreview?>(null) }
    var mmBackupMode by remember { mutableStateOf(MmBackupImportMode.HISTORY_ONLY) }
    var isImportingMmBackup by remember { mutableStateOf(false) }

    // Encrypted JSON backup restore / export password dialogs
    var pendingRestoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var showDecryptDialog by remember { mutableStateOf(false) }
    var showEncryptDialog by remember { mutableStateOf(false) }
    var backupPassword by remember { mutableStateOf("") }
    var pendingExportEncryptedUri by remember { mutableStateOf<Uri?>(null) }

    fun processFileBytes(fileName: String, bytes: ByteArray) {
        selectedFileName = fileName
        csvRawBytes = null
        csvPreview = null
        mmBackupBytes = null
        mmBackupPreview = null
        parsedRows = emptyList()

        scope.launch(Dispatchers.IO) {
            val lower = fileName.lowercase()
            if (lower.endsWith(".mmbackup") ||
                formatOption == StatementFormatOption.MMBACKUP ||
                viewModel.container.mmBackupImporter.isMmBackup(bytes)
            ) {
                runCatching {
                    viewModel.container.mmBackupImporter.inspect(bytes, fileName)
                }.onSuccess { preview ->
                    withContext(Dispatchers.Main) {
                        mmBackupBytes = bytes
                        mmBackupPreview = preview
                        mmBackupMode = MmBackupImportMode.HISTORY_ONLY
                    }
                }.onFailure { err ->
                    viewModel.postStatusMessage(err.message ?: "Failed to read .mmbackup archive")
                }
                return@launch
            }

            if (lower.endsWith(".json")) {
                if (viewModel.container.backupService.isEncryptedBackup(bytes)) {
                    withContext(Dispatchers.Main) {
                        pendingRestoreBytes = bytes
                        backupPassword = ""
                        showDecryptDialog = true
                    }
                } else {
                    runCatching {
                        val added = viewModel.container.backupService.mergeJsonBytes(bytes)
                        viewModel.refreshAnalytics()
                        viewModel.postStatusMessage("Added $added historical records from JSON (existing accounts unchanged)")
                    }.onFailure { err ->
                        viewModel.postStatusMessage(err.message ?: "Failed to import JSON backup")
                    }
                }
                return@launch
            }

            if (lower.endsWith(".csv") || formatOption == StatementFormatOption.CSV) {
                val preview = viewModel.container.csvImporter.inspect(bytes, state.baseCurrency)
                val parsed = viewModel.container.csvImporter.parse(bytes, preview.suggestedMapping)
                withContext(Dispatchers.Main) {
                    csvRawBytes = bytes
                    csvPreview = preview
                    csvDateCol = preview.suggestedMapping.dateColumn
                    csvAmountCol = preview.suggestedMapping.amountColumn
                    csvMerchantCol = preview.suggestedMapping.merchantColumn
                    parsedRows = parsed.transactions
                    detectedSource = ImportSource.GENERIC_CSV
                }
                return@launch
            }

            // PDF statement parsing via PDFBox-Android (strictly on-device)
            runCatching {
                val text = PdfTextExtractor.extractText(context, ByteArrayInputStream(bytes))
                val lowerText = text.lowercase()
                val result = when (formatOption) {
                    StatementFormatOption.KASPI_PDF -> viewModel.container.kaspiPdfParser.parseText(text)
                    StatementFormatOption.FREEDOM_PDF -> viewModel.container.freedomPdfParser.parseText(text)
                    StatementFormatOption.HALYK_PDF -> viewModel.container.halykPdfParser.parseText(text)
                    else -> when {
                        lowerText.contains("kaspi") || lowerText.contains("каспи") ->
                            viewModel.container.kaspiPdfParser.parseText(text)
                        lowerText.contains("freedom") || lowerText.contains("фридом") ->
                            viewModel.container.freedomPdfParser.parseText(text)
                        lowerText.contains("halyk") || lowerText.contains("халык") ->
                            viewModel.container.halykPdfParser.parseText(text)
                        else -> viewModel.container.kaspiPdfParser.parseText(text)
                    }
                }
                withContext(Dispatchers.Main) {
                    parsedRows = result.transactions
                    detectedSource = result.source
                    // Keep targetAccountId on Analytics Archive by default so historical statements
                    // never modify active accounts unless the user explicitly selects one.
                    if (result.transactions.isEmpty()) {
                        viewModel.postStatusMessage("No transactions recognized in PDF statement")
                    }
                }
            }.onFailure { err ->
                viewModel.postStatusMessage(err.message ?: "Failed to read PDF statement")
            }
        }
    }

    LaunchedEffect(initialStagedFile) {
        val staged = initialStagedFile ?: return@LaunchedEffect
        val bytes = withContext(Dispatchers.IO) { runCatching { staged.readBytes() }.getOrNull() }
        if (bytes != null) {
            processFileBytes(staged.name, bytes)
            withContext(Dispatchers.IO) { viewModel.container.sharedImportInbox.consume(staged) }
        }
        onConsumeStagedFile()
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                val name = resolveDisplayName(context, uri)
                if (bytes != null) {
                    withContext(Dispatchers.Main) { processFileBytes(name, bytes) }
                }
            }
        }
    }

    val exportSqliteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-sqlite3"),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val tempFile = File(context.cacheDir, "moneymanager_snapshot.sqlite")
                    viewModel.container.backupService.exportSqliteSnapshot(tempFile)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        tempFile.inputStream().use { it.copyTo(out) }
                    }
                    tempFile.delete()
                    viewModel.postStatusMessage("Exported SQLite snapshot")
                }.onFailure { viewModel.postStatusMessage(it.message ?: "SQLite export failed") }
            }
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val bytes = viewModel.container.backupService.exportJsonBytes(password = null)
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    viewModel.postStatusMessage("Exported JSON backup")
                }.onFailure { viewModel.postStatusMessage(it.message ?: "JSON export failed") }
            }
        }
    }

    val exportEncryptedJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri != null) {
            pendingExportEncryptedUri = uri
            backupPassword = ""
            showEncryptDialog = true
        }
    }

    val exportCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val bytes = viewModel.container.backupService.exportCsvWithBom()
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    viewModel.postStatusMessage("Exported UTF-8 BOM CSV spreadsheet")
                }.onFailure { viewModel.postStatusMessage(it.message ?: "CSV export failed") }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.import_export_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("import_export_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(AppTheme.SpacingMd),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
        ) {
            // Live AI Categorization (Gemini Hydrogen) banner
            if (state.aiCategorizationProgress.isRunning || state.uncategorizedCount > 0) {
                item {
                    AiCategorizationBannerCard(
                        uncategorizedCount = state.uncategorizedCount,
                        progress = state.aiCategorizationProgress,
                        onStartCategorization = { viewModel.categorizeTransactionsWithHydrogen() },
                        onStopCategorization = viewModel::cancelAiCategorization,
                    )
                }
            }

            // Import section
            item {
                SectionHeader(title = stringResource(R.string.import_bank_detector))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                    items(StatementFormatOption.entries) { opt ->
                        FilterChip(
                            selected = formatOption == opt,
                            onClick = { formatOption = opt },
                            label = { Text(opt.label) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
                Button(
                    onClick = {
                        openDocumentLauncher.launch(
                            arrayOf("application/pdf", "text/csv", "text/comma-separated-values", "application/json", "*/*"),
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("import_pick_file_button"),
                ) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null)
                    Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                    Text(stringResource(R.string.import_statement_button))
                }
            }

            // .mmbackup Preview & Execute
            if (mmBackupPreview != null && mmBackupBytes != null) {
                item {
                    val preview = mmBackupPreview!!
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mmbackup_preview_card"),
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(AppTheme.SpacingMd),
                            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                        ) {
                            Text(
                                text = stringResource(R.string.mmbackup_preview_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "${preview.fileName} • ${preview.defaultCurrency}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(
                                    R.string.mmbackup_preview_accounts_cats,
                                    preview.accountCount,
                                    preview.archivedAccountCount,
                                    preview.customCategoryCount,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = stringResource(
                                    R.string.mmbackup_preview_records,
                                    preview.expenseCount,
                                    preview.incomeCount,
                                    preview.transferCount,
                                    preview.adjustmentCount,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (preview.earliestDate != null && preview.latestDate != null) {
                                Text(
                                    text = "${preview.earliestDate} → ${preview.latestDate} • ${preview.currencies.joinToString(", ")}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = stringResource(R.string.mmbackup_mode_label),
                                style = MaterialTheme.typography.labelLarge,
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                                item {
                                    FilterChip(
                                        selected = mmBackupMode == MmBackupImportMode.HISTORY_ONLY,
                                        onClick = { mmBackupMode = MmBackupImportMode.HISTORY_ONLY },
                                        label = { Text(stringResource(R.string.mmbackup_mode_history)) },
                                        modifier = Modifier.testTag("mmbackup_mode_history"),
                                    )
                                }
                                item {
                                    FilterChip(
                                        selected = mmBackupMode == MmBackupImportMode.MERGE,
                                        onClick = { mmBackupMode = MmBackupImportMode.MERGE },
                                        label = { Text(stringResource(R.string.mmbackup_mode_merge)) },
                                        modifier = Modifier.testTag("mmbackup_mode_merge"),
                                    )
                                }
                                item {
                                    FilterChip(
                                        selected = mmBackupMode == MmBackupImportMode.REPLACE,
                                        onClick = { mmBackupMode = MmBackupImportMode.REPLACE },
                                        label = { Text(stringResource(R.string.mmbackup_mode_replace)) },
                                        modifier = Modifier.testTag("mmbackup_mode_replace"),
                                    )
                                }
                            }
                            Text(
                                text = when (mmBackupMode) {
                                    MmBackupImportMode.HISTORY_ONLY -> stringResource(R.string.mmbackup_mode_history_hint)
                                    MmBackupImportMode.MERGE -> stringResource(R.string.mmbackup_mode_merge_hint)
                                    MmBackupImportMode.REPLACE -> stringResource(R.string.mmbackup_mode_replace_hint)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(
                                onClick = {
                                    val bytes = mmBackupBytes ?: return@Button
                                    isImportingMmBackup = true
                                    viewModel.importMmBackup(
                                        bytes = bytes,
                                        fileName = preview.fileName,
                                        mode = mmBackupMode,
                                    ) { outcome ->
                                        isImportingMmBackup = false
                                        if (outcome.isSuccess) {
                                            mmBackupBytes = null
                                            mmBackupPreview = null
                                        }
                                    }
                                },
                                enabled = !isImportingMmBackup,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("mmbackup_import_execute_button"),
                            ) {
                                if (isImportingMmBackup) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                    Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                                }
                                Text(stringResource(R.string.mmbackup_import_button))
                            }
                        }
                    }
                }
            }

            // Interactive CSV Column Mapper
            if (csvPreview != null && csvRawBytes != null) {
                item {
                    val preview = csvPreview!!
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(AppTheme.SpacingMd),
                            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                        ) {
                            Text(
                                text = "${stringResource(R.string.csv_mapper_title)} (${preview.detectedCharset}, '${preview.detectedDelimiter}')",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            CsvColumnSelectorRow(
                                label = stringResource(R.string.csv_col_date),
                                headers = preview.headers,
                                selectedIndex = csvDateCol,
                                onSelect = { csvDateCol = it },
                            )
                            CsvColumnSelectorRow(
                                label = stringResource(R.string.csv_col_amount),
                                headers = preview.headers,
                                selectedIndex = csvAmountCol,
                                onSelect = { csvAmountCol = it },
                            )
                            CsvColumnSelectorRow(
                                label = stringResource(R.string.csv_col_merchant),
                                headers = preview.headers,
                                selectedIndex = csvMerchantCol,
                                onSelect = { csvMerchantCol = it },
                            )
                            OutlinedButton(
                                onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        val mapping = CsvColumnMapping(
                                            dateColumn = csvDateCol,
                                            amountColumn = csvAmountCol,
                                            merchantColumn = csvMerchantCol,
                                            defaultCurrency = state.baseCurrency,
                                        )
                                        val reparsed = viewModel.container.csvImporter.parse(csvRawBytes!!, mapping)
                                        withContext(Dispatchers.Main) { parsedRows = reparsed.transactions }
                                    }
                                },
                                modifier = Modifier.testTag("csv_apply_mapping_button"),
                            ) {
                                Text(stringResource(R.string.action_apply))
                            }
                        }
                    }
                }
            }

            // Parsed Preview & Execute
            if (parsedRows.isNotEmpty()) {
                item {
                    val incomeCount = remember(parsedRows) { parsedRows.count { it.type == TransactionType.INCOME } }
                    val expenseCount = remember(parsedRows) { parsedRows.count { it.type == TransactionType.EXPENSE } }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(AppTheme.SpacingMd),
                            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                        ) {
                            Text(
                                text = "${stringResource(R.string.import_preview_title)} (${parsedRows.size})",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
                            ) {
                                Text(
                                    text = stringResource(R.string.import_preview_income_count, incomeCount),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = AppTheme.incomeColor(),
                                )
                                Text(
                                    text = stringResource(R.string.import_preview_expense_count, expenseCount),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = stringResource(R.string.import_target_account),
                                style = MaterialTheme.typography.labelLarge,
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                                item {
                                    FilterChip(
                                        selected = targetAccountId == ImportExecutionService.ANALYTICS_ARCHIVE_ACCOUNT_SENTINEL,
                                        onClick = { targetAccountId = ImportExecutionService.ANALYTICS_ARCHIVE_ACCOUNT_SENTINEL },
                                        label = { Text(stringResource(R.string.import_target_archive)) },
                                        modifier = Modifier.testTag("import_account_archive"),
                                    )
                                }
                                items(state.accounts, key = { it.account.id }) { acc ->
                                    FilterChip(
                                        selected = targetAccountId == acc.account.id,
                                        onClick = { targetAccountId = acc.account.id },
                                        label = { Text(acc.account.name) },
                                    )
                                }
                            }
                            if (targetAccountId == ImportExecutionService.ANALYTICS_ARCHIVE_ACCOUNT_SENTINEL) {
                                Text(
                                    text = stringResource(R.string.import_target_archive_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = AppTheme.SpacingSm)) {
                                        Text(
                                            text = stringResource(R.string.import_preserve_balance),
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Text(
                                            text = stringResource(R.string.import_preserve_balance_hint),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Switch(
                                        checked = preserveAccountBalance,
                                        onCheckedChange = { preserveAccountBalance = it },
                                        modifier = Modifier.testTag("import_preserve_balance_switch"),
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = AppTheme.SpacingSm)) {
                                    Text(
                                        text = stringResource(R.string.import_auto_categorize_title),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = stringResource(R.string.import_auto_categorize_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = autoCategorizeWithAi,
                                    onCheckedChange = { autoCategorizeWithAi = it },
                                    modifier = Modifier.testTag("import_auto_categorize_switch"),
                                )
                            }
                            parsedRows.take(6).forEach { row ->
                                val isIncome = row.type == TransactionType.INCOME
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${row.occurredDate} • ${row.normalizedMerchant ?: row.rawMerchant}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                    )
                                    MoneyText(
                                        amountMinor = if (isIncome) row.amountMinor else -row.amountMinor,
                                        currencyCode = row.currencyCode,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (isIncome) AppTheme.incomeColor() else MaterialTheme.colorScheme.onSurface,
                                        showPlusSign = isIncome,
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    if (targetAccountId.isNotBlank()) {
                                        val runAiAfter = autoCategorizeWithAi
                                        viewModel.executeStatementImport(
                                            accountId = targetAccountId,
                                            source = detectedSource,
                                            fileName = selectedFileName,
                                            rows = parsedRows,
                                            preserveAccountBalance = preserveAccountBalance,
                                        ) { res ->
                                            parsedRows = emptyList()
                                            csvPreview = null
                                            viewModel.postStatusMessage(
                                                "Imported ${res.importedCount}, reconciled ${res.reconciledCount}, skipped ${res.skippedDuplicateCount}",
                                            )
                                            if (runAiAfter && res.importedCount > 0) {
                                                viewModel.categorizeTransactionsWithHydrogen(res.batch.id)
                                            }
                                        }
                                    }
                                },
                                enabled = targetAccountId.isNotBlank(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("import_execute_button"),
                            ) {
                                Text(stringResource(R.string.import_execute))
                            }
                        }
                    }
                }
            }

            // Import History & 1-Tap Delete / AI Categorization (prominently placed above Export)
            if (state.importBatches.isNotEmpty()) {
                item {
                    SectionHeader(title = stringResource(R.string.import_batches_title))
                }
                items(state.importBatches, key = { it.id }) { batch ->
                    ImportBatchRowCard(
                        batch = batch,
                        isAiRunning = state.aiCategorizationProgress.isRunning,
                        onCategorizeBatch = { viewModel.categorizeTransactionsWithHydrogen(batch.id) },
                        onRequestDelete = { batchPendingDelete = batch },
                    )
                }
            }

            // Export & Backups
            item {
                SectionHeader(title = stringResource(R.string.settings_import_export))
                Column(verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                    OutlinedButton(
                        onClick = { exportSqliteLauncher.launch("moneymanager_backup.sqlite") },
                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("export_sqlite_button"),
                    ) {
                        Icon(Icons.Rounded.SaveAlt, contentDescription = null)
                        Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                        Text(stringResource(R.string.export_sqlite))
                    }
                    OutlinedButton(
                        onClick = { exportJsonLauncher.launch("moneymanager_backup.json") },
                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("export_json_button"),
                    ) {
                        Icon(Icons.Rounded.SaveAlt, contentDescription = null)
                        Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                        Text(stringResource(R.string.export_json))
                    }
                    OutlinedButton(
                        onClick = { exportEncryptedJsonLauncher.launch("moneymanager_encrypted_backup.json") },
                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("export_encrypted_json_button"),
                    ) {
                        Icon(Icons.Rounded.Lock, contentDescription = null)
                        Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                        Text(stringResource(R.string.export_json_encrypted))
                    }
                    OutlinedButton(
                        onClick = { exportCsvLauncher.launch("moneymanager_transactions.csv") },
                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("export_csv_button"),
                    ) {
                        Icon(Icons.Rounded.SaveAlt, contentDescription = null)
                        Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                        Text(stringResource(R.string.export_csv))
                    }
                }
            }
        }
    }

    batchPendingDelete?.let { batch ->
        ConfirmDeleteImportBatchDialog(
            batch = batch,
            onConfirm = {
                batchPendingDelete = null
                viewModel.rollbackImportBatch(batch.id)
            },
            onDismiss = { batchPendingDelete = null },
        )
    }

    if (showEncryptDialog && pendingExportEncryptedUri != null) {
        AlertDialog(
            onDismissRequest = { showEncryptDialog = false },
            title = { Text(stringResource(R.string.export_json_encrypted)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                    Text(stringResource(R.string.backup_password_hint))
                    OutlinedTextField(
                        value = backupPassword,
                        onValueChange = { backupPassword = it },
                        label = { Text(stringResource(R.string.backup_password_label)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targetUri = pendingExportEncryptedUri!!
                        val pwd = backupPassword
                        showEncryptDialog = false
                        scope.launch(Dispatchers.IO) {
                            runCatching {
                                val bytes = viewModel.container.backupService.exportJsonBytes(password = pwd)
                                context.contentResolver.openOutputStream(targetUri)?.use { it.write(bytes) }
                                viewModel.postStatusMessage("Exported encrypted AES-256 backup")
                            }.onFailure { viewModel.postStatusMessage(it.message ?: "Encrypted export failed") }
                        }
                    },
                    enabled = backupPassword.length >= 6,
                ) {
                    Text(stringResource(R.string.action_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showEncryptDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showDecryptDialog && pendingRestoreBytes != null) {
        AlertDialog(
            onDismissRequest = { showDecryptDialog = false },
            title = { Text(stringResource(R.string.backup_password_label)) },
            text = {
                OutlinedTextField(
                    value = backupPassword,
                    onValueChange = { backupPassword = it },
                    label = { Text(stringResource(R.string.backup_password_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val bytes = pendingRestoreBytes!!
                        val pwd = backupPassword
                        showDecryptDialog = false
                        scope.launch(Dispatchers.IO) {
                            runCatching {
                                val added = viewModel.container.backupService.mergeJsonBytes(bytes, pwd)
                                viewModel.refreshAnalytics()
                                viewModel.postStatusMessage("Added $added historical records (existing accounts unchanged)")
                            }.onFailure { viewModel.postStatusMessage(it.message ?: "Wrong password or invalid backup") }
                        }
                    },
                    enabled = backupPassword.isNotBlank(),
                ) {
                    Text(stringResource(R.string.action_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDecryptDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun CsvColumnSelectorRow(
    label: String,
    headers: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label, style = MaterialTheme.typography.labelLarge)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingXs)) {
            items(headers.indices.toList()) { idx ->
                FilterChip(
                    selected = selectedIndex == idx,
                    onClick = { onSelect(idx) },
                    label = { Text(headers[idx].ifBlank { "Col ${idx + 1}" }) },
                )
            }
        }
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = cursor.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "statement"
}
