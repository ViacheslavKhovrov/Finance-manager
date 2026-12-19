package com.example.features.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.designsystem.AppTheme
import com.example.designsystem.CategoryIconBadge
import com.example.designsystem.EmptyStateCard
import com.example.designsystem.MoneyText
import com.example.features.MainUiState
import com.example.features.importexport.AiCategorizationBannerCard
import com.example.features.importexport.ConfirmDeleteImportBatchDialog
import com.example.features.importexport.ImportBatchRowCard
import com.example.features.quickadd.SplitTransactionSheet
import com.moneymanager.core.domain.CategoryKind
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportBatchRecord
import com.moneymanager.core.domain.TransactionRecord
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.services.SplitInput
import java.time.LocalDate
import java.time.YearMonth

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityScreen(
    uiState: MainUiState,
    onSearchQueryChange: (String) -> Unit,
    onSelectTransaction: (TransactionRecord) -> Unit,
    onDuplicateTransaction: (String) -> Unit,
    onDeleteTransaction: (String) -> Unit,
    onCategorizeWithHydrogen: () -> Unit = {},
    onCancelAiCategorization: () -> Unit = {},
    onRollbackImportBatch: (String) -> Unit = {},
    onCategorizeBatchWithHydrogen: (String) -> Unit = {},
    contentPadding: PaddingValues,
) {
    var mode by remember { mutableIntStateOf(0) } // 0 = List, 1 = Calendar
    var currentMonth by remember { mutableStateOf(YearMonth.now()) }
    var selectedCalendarDate by remember { mutableStateOf<LocalDate?>(null) }
    var showImportsSheet by remember { mutableStateOf(false) }
    var batchPendingDelete by remember { mutableStateOf<ImportBatchRecord?>(null) }

    val categoriesById = remember(uiState.categories) { uiState.categories.associateBy { it.id } }
    val accountsById = remember(uiState.accounts) { uiState.accounts.associateBy { it.account.id } }

    val displayedTransactions = remember(uiState.searchQuery, uiState.searchResults, uiState.recentTransactions, mode, selectedCalendarDate) {
        val baseList = if (uiState.searchQuery.isNotBlank()) uiState.searchResults else uiState.recentTransactions
        if (mode == 1 && selectedCalendarDate != null) {
            baseList.filter { DateFormatting.localDateFromUtcIso(it.occurredAt) == selectedCalendarDate }
        } else {
            baseList
        }
    }

    val groupedByDay = remember(displayedTransactions) {
        displayedTransactions.groupBy { DateFormatting.localDateFromUtcIso(it.occurredAt) }
            .toSortedMap(compareByDescending { it })
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = AppTheme.SpacingMd,
            end = AppTheme.SpacingMd,
            top = contentPadding.calculateTopPadding() + AppTheme.SpacingSm,
            bottom = contentPadding.calculateBottomPadding() + AppTheme.SpacingLg,
        ),
        verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
    ) {
        item {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth().testTag("activity_mode_switch"),
            ) {
                SegmentedButton(
                    selected = mode == 0,
                    onClick = {
                        mode = 0
                        selectedCalendarDate = null
                    },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                ) {
                    Text(stringResource(R.string.activity_mode_list))
                }
                SegmentedButton(
                    selected = mode == 1,
                    onClick = { mode = 1 },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                ) {
                    Text(stringResource(R.string.activity_mode_calendar))
                }
            }
        }

        item {
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text(stringResource(R.string.activity_search_hint)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_close))
                        }
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("activity_search_field"),
            )
        }

        if (uiState.aiCategorizationProgress.isRunning || uiState.uncategorizedCount > 0) {
            item {
                AiCategorizationBannerCard(
                    uncategorizedCount = uiState.uncategorizedCount,
                    progress = uiState.aiCategorizationProgress,
                    onStartCategorization = onCategorizeWithHydrogen,
                    onStopCategorization = onCancelAiCategorization,
                )
            }
        }

        if (uiState.importBatches.isNotEmpty()) {
            item {
                OutlinedButton(
                    onClick = { showImportsSheet = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("activity_manage_imports_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.activity_manage_imports, uiState.importBatches.size))
                }
            }
        }

        if (mode == 1) {
            item {
                CalendarMonthCard(
                    month = currentMonth,
                    selectedDate = selectedCalendarDate,
                    transactions = uiState.recentTransactions,
                    onChangeMonth = { currentMonth = it },
                    onSelectDate = { date ->
                        selectedCalendarDate = if (selectedCalendarDate == date) null else date
                    },
                )
            }
        }

        if (groupedByDay.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                    title = stringResource(R.string.activity_empty_title),
                    subtitle = stringResource(R.string.activity_empty_subtitle),
                )
            }
        } else {
            groupedByDay.forEach { (date, dayTxs) ->
                val dayNet = dayTxs.fold(0L) { acc, tx ->
                    when (tx.type) {
                        TransactionType.INCOME -> acc + tx.baseAmountMinor
                        TransactionType.EXPENSE -> acc - tx.baseAmountMinor
                        else -> acc
                    }
                }
                item(key = "header_$date") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = AppTheme.SpacingSm, bottom = AppTheme.SpacingXs),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = DateFormatting.formatLocalDate(date),
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        MoneyText(
                            amountMinor = dayNet,
                            currencyCode = uiState.baseCurrency,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (dayNet >= 0L) AppTheme.incomeColor() else MaterialTheme.colorScheme.onSurfaceVariant,
                            showPlusSign = true,
                            masked = uiState.maskAmounts,
                        )
                    }
                }

                items(dayTxs, key = { it.id }) { tx ->
                    val category = tx.categoryId?.let { categoriesById[it] }
                    val account = accountsById[tx.accountId]?.account
                    TransactionRowCard(
                        tx = tx,
                        category = category,
                        accountName = account?.name.orEmpty(),
                        masked = uiState.maskAmounts,
                        onClick = { onSelectTransaction(tx) },
                        onDuplicate = { onDuplicateTransaction(tx.id) },
                        onDelete = { onDeleteTransaction(tx.id) },
                    )
                }
            }
        }
    }

    if (showImportsSheet) {
        ModalBottomSheet(onDismissRequest = { showImportsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AppTheme.SpacingMd, vertical = AppTheme.SpacingSm),
                verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
            ) {
                Text(
                    text = stringResource(R.string.activity_imports_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = stringResource(R.string.activity_imports_sheet_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                    contentPadding = PaddingValues(vertical = AppTheme.SpacingSm),
                ) {
                    items(uiState.importBatches, key = { it.id }) { batch ->
                        ImportBatchRowCard(
                            batch = batch,
                            isAiRunning = uiState.aiCategorizationProgress.isRunning,
                            onCategorizeBatch = {
                                showImportsSheet = false
                                onCategorizeBatchWithHydrogen(batch.id)
                            },
                            onRequestDelete = { batchPendingDelete = batch },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(AppTheme.SpacingMd))
            }
        }
    }

    batchPendingDelete?.let { batch ->
        ConfirmDeleteImportBatchDialog(
            batch = batch,
            onConfirm = {
                batchPendingDelete = null
                onRollbackImportBatch(batch.id)
                if (uiState.importBatches.size <= 1) {
                    showImportsSheet = false
                }
            },
            onDismiss = { batchPendingDelete = null },
        )
    }
}

@Composable
private fun CalendarMonthCard(
    month: YearMonth,
    selectedDate: LocalDate?,
    transactions: List<TransactionRecord>,
    onChangeMonth: (YearMonth) -> Unit,
    onSelectDate: (LocalDate) -> Unit,
) {
    val activeDates = remember(transactions, month) {
        transactions.mapNotNull { tx ->
            val d = DateFormatting.localDateFromUtcIso(tx.occurredAt)
            if (YearMonth.from(d) == month) d.dayOfMonth to tx.type else null
        }.groupBy({ it.first }, { it.second })
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(modifier = Modifier.padding(AppTheme.SpacingMd)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { onChangeMonth(month.minusMonths(1)) }) {
                    Icon(Icons.Rounded.ChevronLeft, contentDescription = null)
                }
                Text(
                    text = "${month.month.name.lowercase().replaceFirstChar { it.uppercase() }} ${month.year}",
                    style = MaterialTheme.typography.titleMedium,
                )
                IconButton(onClick = { onChangeMonth(month.plusMonths(1)) }) {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                }
            }

            val firstDow = month.atDay(1).dayOfWeek.value - 1 // Mon=0
            val totalDays = month.lengthOfMonth()
            val cells = firstDow + totalDays
            val rows = (cells + 6) / 7

            for (r in 0 until rows) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    for (c in 0 until 7) {
                        val dayNum = r * 7 + c - firstDow + 1
                        if (dayNum in 1..totalDays) {
                            val date = month.atDay(dayNum)
                            val isSelected = selectedDate == date
                            val types = activeDates[dayNum].orEmpty()
                            Column(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surface
                                    )
                                    .clickable { onSelectDate(date) },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = dayNum.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                )
                                if (types.isNotEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (TransactionType.EXPENSE in types) AppTheme.KaspiRed
                                                else AppTheme.incomeColor()
                                            ),
                                    )
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.size(40.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransactionRowCard(
    tx: TransactionRecord,
    category: CategoryRecord?,
    accountName: String,
    masked: Boolean,
    onClick: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val isIncome = tx.type == TransactionType.INCOME || tx.type == TransactionType.ADJUSTMENT_IN
    val signedAmount = if (isIncome) tx.amountMinor else -tx.amountMinor
    val amountColor = if (isIncome) AppTheme.incomeColor() else MaterialTheme.colorScheme.onSurface

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("tx_row_${tx.id}"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CategoryIconBadge(
                iconName = category?.iconName ?: "category",
                colorHex = category?.colorHex ?: "#8E8E93",
                size = 40.dp,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tx.merchant ?: category?.name ?: stringResource(R.string.activity_uncategorized),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = listOfNotNull(
                            category?.name ?: stringResource(R.string.activity_uncategorized),
                            accountName.ifBlank { null },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (tx.status == TransactionStatus.PENDING_REVIEW) {
                        Text(
                            text = stringResource(R.string.activity_pending_badge),
                            style = MaterialTheme.typography.labelMedium,
                            color = AppTheme.warningColor(),
                        )
                    }
                }
                val visibleComment = remember(tx.note) { formatVisibleComment(tx.note) }
                if (visibleComment != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                            .testTag("tx_row_comment_${tx.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Notes,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = visibleComment,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                MoneyText(
                    amountMinor = signedAmount,
                    currencyCode = tx.currencyCode,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = amountColor,
                    showPlusSign = isIncome,
                    masked = masked,
                )
                Row {
                    IconButton(
                        onClick = onDuplicate,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.action_duplicate),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = stringResource(R.string.action_delete),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

private val AUTO_CAPTURE_ORIG_REGEX = Regex("""\(orig:\s*([^)]+)\)""")

private fun formatVisibleComment(note: String?): String? {
    val trimmed = note?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("Auto-captured", ignoreCase = true)) {
        val orig = AUTO_CAPTURE_ORIG_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
        return orig?.takeIf { it.isNotEmpty() }
    }
    return trimmed
}

/**
 * Transaction detail & editor modal sheet with deferred split persistence:
 * Splits edited inside `SplitTransactionSheet` are staged in memory and persisted atomically
 * ONLY when the user taps Save!
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionDetailSheet(
    transaction: TransactionRecord,
    categories: List<CategoryRecord>,
    loadSplits: suspend (String) -> List<com.moneymanager.core.domain.TransactionSplitRecord>,
    onSave: (updated: TransactionRecord, splits: List<SplitInput>?) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var merchant by remember(transaction.id) { mutableStateOf(transaction.merchant.orEmpty()) }
    var note by remember(transaction.id) { mutableStateOf(transaction.note.orEmpty()) }
    var selectedCategoryId by remember(transaction.id) { mutableStateOf(transaction.categoryId) }
    var stagedSplits by remember(transaction.id) { mutableStateOf<List<SplitInput>?>(null) }
    var showSplitSheet by remember { mutableStateOf(false) }

    LaunchedEffect(transaction.id) {
        val loaded = loadSplits(transaction.id)
        if (loaded.isNotEmpty()) {
            stagedSplits = loaded.map { SplitInput(it.categoryId, it.amountMinor, it.note) }
        }
    }

    val filteredCategories = remember(categories, transaction.type) {
        val kind = if (transaction.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        categories.filter { it.kind == kind }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppTheme.SpacingMd, vertical = AppTheme.SpacingSm),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.tx_detail_title), style = MaterialTheme.typography.titleLarge)
                MoneyText(
                    amountMinor = transaction.amountMinor,
                    currencyCode = transaction.currencyCode,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                )
            }

            OutlinedTextField(
                value = merchant,
                onValueChange = { merchant = it },
                label = { Text(stringResource(R.string.tx_merchant_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text(stringResource(R.string.tx_note_label)) },
                placeholder = { Text(stringResource(R.string.tx_comment_placeholder)) },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth().testTag("tx_detail_note_input"),
            )

            if (transaction.type == TransactionType.EXPENSE || transaction.type == TransactionType.INCOME) {
                Text(stringResource(R.string.tx_category_label), style = MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(filteredCategories, key = { it.id }) { cat ->
                        FilterChip(
                            selected = selectedCategoryId == cat.id,
                            onClick = { selectedCategoryId = cat.id },
                            label = { Text(cat.name) },
                        )
                    }
                }
            }

            if (transaction.type == TransactionType.EXPENSE) {
                OutlinedButton(
                    onClick = { showSplitSheet = true },
                    modifier = Modifier.fillMaxWidth().testTag("tx_detail_split_btn"),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.CallSplit, contentDescription = null)
                    Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                    val splitCount = stagedSplits?.size ?: 0
                    Text(
                        if (splitCount >= 2) "${stringResource(R.string.tx_splits_title)} ($splitCount)"
                        else stringResource(R.string.tx_splits_button)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
            ) {
                TextButton(
                    onClick = {
                        onDelete(transaction.id)
                        onDismiss()
                    },
                ) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
                Button(
                    onClick = {
                        val updated = transaction.copy(
                            merchant = merchant.trim().ifBlank { null },
                            note = note.trim().ifBlank { null },
                            categoryId = selectedCategoryId,
                            status = TransactionStatus.POSTED,
                        )
                        onSave(updated, stagedSplits)
                    },
                    modifier = Modifier.testTag("tx_detail_save_btn"),
                ) {
                    Text(stringResource(R.string.action_save))
                }
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingMd))
        }
    }

    if (showSplitSheet) {
        SplitTransactionSheet(
            totalAmountMinor = transaction.amountMinor,
            currencyCode = transaction.currencyCode,
            categories = categories.filter { it.kind == CategoryKind.EXPENSE },
            initialSplits = stagedSplits.orEmpty(),
            onApply = { updatedSplits ->
                stagedSplits = updatedSplits
                showSplitSheet = false
            },
            onDismiss = { showSplitSheet = false },
        )
    }
}
