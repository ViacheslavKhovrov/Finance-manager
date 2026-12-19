package com.example.features.quickadd

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.designsystem.AppTheme
import com.example.designsystem.CategoryIconBadge
import com.example.designsystem.MoneyFormatter
import com.example.designsystem.MoneyText
import com.moneymanager.core.domain.AccountWithBalance
import com.moneymanager.core.domain.CategoryKind
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.importexport.ReceiptTextParser
import com.moneymanager.core.services.CreateTransactionRequest
import com.moneymanager.core.services.FxConverter
import com.moneymanager.core.services.SplitInput
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class QuickAddPickerModal {
    FROM_ACCOUNT,
    TO_ACCOUNT,
    CATEGORY,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddSheet(
    accounts: List<AccountWithBalance>,
    categories: List<CategoryRecord>,
    fxConverter: FxConverter,
    receiptTextParser: ReceiptTextParser,
    onSave: (CreateTransactionRequest) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var tabIndex by remember { mutableIntStateOf(0) } // 0=Expense, 1=Income, 2=Transfer
    var expression by remember { mutableStateOf("") }
    val today = remember { DateFormatting.todayUtc() }
    var selectedDate by remember { mutableStateOf(today) }
    var showDatePicker by remember { mutableStateOf(false) }
    var activePicker by remember { mutableStateOf<QuickAddPickerModal?>(null) }

    var selectedAccountId by remember(accounts) { mutableStateOf(accounts.firstOrNull()?.account?.id.orEmpty()) }
    var counterAccountId by remember(accounts) {
        mutableStateOf(accounts.getOrNull(1)?.account?.id ?: accounts.firstOrNull()?.account?.id.orEmpty())
    }
    var manualCounterAmountText by remember { mutableStateOf("") }
    var selectedCategoryId by remember(categories, tabIndex) {
        val kind = if (tabIndex == 1) CategoryKind.INCOME else CategoryKind.EXPENSE
        mutableStateOf(categories.firstOrNull { it.kind == kind }?.id)
    }
    var merchant by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var splits by remember { mutableStateOf<List<SplitInput>>(emptyList()) }
    var showSplitSheet by remember { mutableStateOf(false) }
    var ocrStatusBanner by remember { mutableStateOf<String?>(null) }
    var detectedSource by remember { mutableStateOf(ImportSource.MANUAL) }

    val fromAccountItem = accounts.firstOrNull { it.account.id == selectedAccountId }
    val toAccountItem = accounts.firstOrNull { it.account.id == counterAccountId }
    val fromAccount = fromAccountItem?.account
    val toAccount = toAccountItem?.account
    val activeCurrency = fromAccount?.currencyCode ?: CurrencyCode.KZT
    val activeExponent = CurrencyCode.exponentFor(activeCurrency)
    val evaluatedMinor = remember(expression, activeExponent) {
        MoneyFormatting.evaluateCalculatorExpression(expression, activeExponent) ?: 0L
    }

    val catList = remember(categories, tabIndex) {
        categories.filter {
            it.kind == if (tabIndex == 1) CategoryKind.INCOME else CategoryKind.EXPENSE
        }
    }
    val selectedCategory = catList.firstOrNull { it.id == selectedCategoryId } ?: catList.firstOrNull()

    // Auto-calculate multi-currency transfer receive amount
    LaunchedEffect(tabIndex, evaluatedMinor, fromAccount?.currencyCode, toAccount?.currencyCode) {
        if (tabIndex == 2 && fromAccount != null && toAccount != null && evaluatedMinor > 0L) {
            if (fromAccount.currencyCode != toAccount.currencyCode) {
                val res = fxConverter.convert(evaluatedMinor, fromAccount.currencyCode, toAccount.currencyCode)
                manualCounterAmountText = MoneyFormatting.minorToMajor(
                    res.convertedMinor,
                    CurrencyCode.exponentFor(toAccount.currencyCode),
                ).toPlainString()
            } else {
                manualCounterAmountText = MoneyFormatting.minorToMajor(evaluatedMinor, activeExponent).toPlainString()
            }
        }
    }

    val ocrSuccessText = stringResource(R.string.quick_add_ocr_success)
    val ocrNoAmountText = stringResource(R.string.quick_add_ocr_no_amount)
    val receiptPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val scanner = ReceiptOcrScanner(context, receiptTextParser)
                    scanner.scanUri(uri, activeCurrency)
                }.onSuccess { parsed ->
                    detectedSource = ImportSource.OCR
                    val totalMinor = parsed.totalAmountMinor
                    if (totalMinor != null && totalMinor > 0L) {
                        val exp = CurrencyCode.exponentFor(parsed.detectedCurrency)
                        expression = MoneyFormatting.minorToMajor(totalMinor, exp).stripTrailingZeros().toPlainString()
                        ocrStatusBanner = if (parsed.currencyMismatchWithAccount) {
                            context.getString(R.string.quick_add_ocr_currency_mismatch, parsed.detectedCurrency, activeCurrency)
                        } else {
                            ocrSuccessText
                        }
                    } else {
                        ocrStatusBanner = ocrNoAmountText
                    }
                    if (!parsed.merchant.isNullOrBlank()) merchant = parsed.merchant!!
                    if (parsed.suggestedCategoryId != null) selectedCategoryId = parsed.suggestedCategoryId
                }.onFailure { err ->
                    ocrStatusBanner = err.message ?: ocrNoAmountText
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AppTheme.SpacingMd, vertical = AppTheme.SpacingXs),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
        ) {
            // Type Switcher
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth().testTag("quick_add_type_switch"),
            ) {
                val labels = listOf(
                    stringResource(R.string.quick_add_expense),
                    stringResource(R.string.quick_add_income),
                    stringResource(R.string.quick_add_transfer),
                )
                labels.forEachIndexed { idx, label ->
                    SegmentedButton(
                        selected = tabIndex == idx,
                        onClick = {
                            tabIndex = idx
                            splits = emptyList()
                        },
                        shape = SegmentedButtonDefaults.itemShape(idx, labels.size),
                    ) {
                        Text(label)
                    }
                }
            }

            // Large Calculator Amount Display
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
                shape = MaterialTheme.shapes.medium,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(AppTheme.SpacingMd),
                    horizontalAlignment = Alignment.End,
                ) {
                    if (expression.any { it in setOf('+', '−', '×', '÷') }) {
                        Text(
                            text = expression,
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    MoneyText(
                        amountMinor = evaluatedMinor,
                        currencyCode = activeCurrency,
                        style = MaterialTheme.typography.displaySmall,
                        modifier = Modifier.testTag("quick_add_amount_display"),
                    )
                }
            }

            if (ocrStatusBanner != null) {
                Text(
                    text = ocrStatusBanner!!,
                    style = MaterialTheme.typography.labelMedium,
                    color = AppTheme.warningColor(),
                )
            }

            // Transaction Date Selector (Today / Yesterday / Custom Day)
            val yesterday = remember(today) { today.minusDays(1) }
            val isCustomDate = selectedDate != today && selectedDate != yesterday
            val dateChipLabel = remember(selectedDate, isCustomDate) {
                if (isCustomDate) {
                    DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()).format(selectedDate)
                } else {
                    null
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = selectedDate == today,
                        onClick = { selectedDate = today },
                        label = { Text(stringResource(R.string.period_today)) },
                        modifier = Modifier.testTag("quick_add_date_today"),
                    )
                }
                item {
                    FilterChip(
                        selected = selectedDate == yesterday,
                        onClick = { selectedDate = yesterday },
                        label = { Text(stringResource(R.string.quick_add_yesterday)) },
                        modifier = Modifier.testTag("quick_add_date_yesterday"),
                    )
                }
                item {
                    FilterChip(
                        selected = isCustomDate,
                        onClick = { showDatePicker = true },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.CalendarMonth,
                                contentDescription = stringResource(R.string.quick_add_pick_date),
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        label = { Text(dateChipLabel ?: stringResource(R.string.quick_add_pick_date)) },
                        modifier = Modifier.testTag("quick_add_date_picker_chip"),
                    )
                }
            }

            // Vertical List Selector: Account
            QuickAddSelectorRow(
                label = if (tabIndex == 2) stringResource(R.string.quick_add_from_account) else stringResource(R.string.tx_account_label),
                valueText = fromAccountItem?.let {
                    "${it.account.name} · ${MoneyFormatter.format(it.currentBalanceMinor, it.account.currencyCode)}"
                } ?: stringResource(R.string.quick_add_select_account),
                leadingContent = {
                    val accent = AppTheme.parseColorHex(fromAccount?.colorHex, MaterialTheme.colorScheme.primary)
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AccountBalanceWallet,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
                onClick = { activePicker = QuickAddPickerModal.FROM_ACCOUNT },
                modifier = Modifier.testTag("quick_add_account_selector"),
            )

            if (tabIndex == 2) {
                // Vertical List Selector: To Account
                QuickAddSelectorRow(
                    label = stringResource(R.string.quick_add_to_account),
                    valueText = toAccountItem?.let {
                        "${it.account.name} · ${MoneyFormatter.format(it.currentBalanceMinor, it.account.currencyCode)}"
                    } ?: stringResource(R.string.quick_add_select_account),
                    leadingContent = {
                        val accent = AppTheme.parseColorHex(toAccount?.colorHex, MaterialTheme.colorScheme.secondary)
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AccountBalanceWallet,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                    onClick = { activePicker = QuickAddPickerModal.TO_ACCOUNT },
                    modifier = Modifier.testTag("quick_add_to_account_selector"),
                )

                if (fromAccount != null && toAccount != null && fromAccount.currencyCode != toAccount.currencyCode) {
                    OutlinedTextField(
                        value = manualCounterAmountText,
                        onValueChange = { manualCounterAmountText = it },
                        label = { Text("${stringResource(R.string.quick_add_receive_amount)} (${toAccount.currencyCode})") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("quick_add_counter_amount"),
                    )
                }
            } else {
                // Vertical List Selector: Category
                QuickAddSelectorRow(
                    label = stringResource(R.string.tx_category_label),
                    valueText = selectedCategory?.name ?: stringResource(R.string.quick_add_select_category),
                    leadingContent = {
                        if (selectedCategory != null) {
                            CategoryIconBadge(
                                iconName = selectedCategory.iconName,
                                colorHex = selectedCategory.colorHex,
                                size = 34.dp,
                            )
                        }
                    },
                    onClick = { activePicker = QuickAddPickerModal.CATEGORY },
                    modifier = Modifier.testTag("quick_add_category_selector"),
                )
            }

            // Merchant + Action Chips (OCR & Splits)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = merchant,
                    onValueChange = { merchant = it },
                    placeholder = { Text(stringResource(R.string.tx_merchant_label)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("quick_add_merchant_input"),
                )
                if (tabIndex == 0) {
                    IconButton(
                        onClick = {
                            receiptPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier.size(48.dp).testTag("quick_add_scan_receipt_btn"),
                    ) {
                        Icon(
                            Icons.Rounded.DocumentScanner,
                            contentDescription = stringResource(R.string.quick_add_scan_receipt),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(
                        onClick = { if (evaluatedMinor > 0L) showSplitSheet = true },
                        modifier = Modifier.size(48.dp).testTag("quick_add_split_btn"),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.CallSplit,
                            contentDescription = stringResource(R.string.tx_splits_button),
                            tint = if (splits.size >= 2) AppTheme.incomeColor() else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            // Comment / Note input
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text(stringResource(R.string.tx_note_label)) },
                placeholder = { Text(stringResource(R.string.tx_comment_placeholder)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Notes,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                maxLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_add_note_input"),
            )

            // Built-in Calculator Keypad
            CalculatorKeypad(
                onKey = { key ->
                    expression = when (key) {
                        "BACK" -> if (expression.isNotEmpty()) expression.dropLast(1) else ""
                        "C" -> ""
                        else -> expression + key
                    }
                },
            )

            // Save Button
            Button(
                onClick = {
                    if (evaluatedMinor > 0L && fromAccount != null) {
                        val txType = when (tabIndex) {
                            0 -> TransactionType.EXPENSE
                            1 -> TransactionType.INCOME
                            else -> TransactionType.TRANSFER
                        }
                        val counterMinor = if (txType == TransactionType.TRANSFER && toAccount != null) {
                            MoneyFormatting.parseMajorToMinor(
                                manualCounterAmountText,
                                CurrencyCode.exponentFor(toAccount.currencyCode),
                            ) ?: evaluatedMinor
                        } else null

                        onSave(
                            CreateTransactionRequest(
                                type = txType,
                                accountId = fromAccount.id,
                                amountMinor = evaluatedMinor,
                                currencyCode = fromAccount.currencyCode,
                                counterAccountId = if (txType == TransactionType.TRANSFER) toAccount?.id else null,
                                counterAmountMinor = counterMinor,
                                counterCurrencyCode = if (txType == TransactionType.TRANSFER) toAccount?.currencyCode else null,
                                categoryId = if (txType == TransactionType.TRANSFER) null else selectedCategoryId,
                                merchant = merchant.trim().ifBlank { null },
                                note = note.trim().ifBlank { null },
                                occurredAtIso = if (selectedDate == today) {
                                    DateFormatting.nowUtcIso()
                                } else {
                                    DateFormatting.middayUtcIso(selectedDate)
                                },
                                source = detectedSource,
                                splits = if (txType == TransactionType.EXPENSE && splits.size >= 2 && splits.sumOf { it.amountMinor } == evaluatedMinor) {
                                    splits
                                } else {
                                    emptyList()
                                },
                            )
                        )
                    }
                },
                enabled = evaluatedMinor > 0L && fromAccount != null && (tabIndex != 2 || (toAccount != null && toAccount.id != fromAccount.id)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("quick_add_save_btn"),
            ) {
                Text(stringResource(R.string.action_save))
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingMd))
        }
    }

    // Vertical Modal List Pickers
    when (activePicker) {
        QuickAddPickerModal.FROM_ACCOUNT -> {
            AccountListPickerSheet(
                title = if (tabIndex == 2) stringResource(R.string.quick_add_from_account) else stringResource(R.string.quick_add_select_account),
                accounts = accounts,
                selectedId = selectedAccountId,
                onSelect = { accId ->
                    selectedAccountId = accId
                    if (tabIndex == 2 && counterAccountId == accId) {
                        counterAccountId = accounts.firstOrNull { it.account.id != accId }?.account?.id.orEmpty()
                    }
                    activePicker = null
                },
                onDismiss = { activePicker = null },
            )
        }

        QuickAddPickerModal.TO_ACCOUNT -> {
            AccountListPickerSheet(
                title = stringResource(R.string.quick_add_to_account),
                accounts = accounts.filter { it.account.id != selectedAccountId },
                selectedId = counterAccountId,
                onSelect = { accId ->
                    counterAccountId = accId
                    activePicker = null
                },
                onDismiss = { activePicker = null },
            )
        }

        QuickAddPickerModal.CATEGORY -> {
            CategoryListPickerSheet(
                title = stringResource(R.string.quick_add_select_category),
                categories = catList,
                selectedId = selectedCategoryId,
                onSelect = { catId ->
                    selectedCategoryId = catId
                    activePicker = null
                },
                onDismiss = { activePicker = null },
            )
        }

        null -> Unit
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = selectedDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { millis ->
                            selectedDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                        }
                        showDatePicker = false
                    },
                    modifier = Modifier.testTag("quick_add_date_confirm_btn"),
                ) {
                    Text(stringResource(R.string.action_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showSplitSheet && evaluatedMinor > 0L) {
        SplitTransactionSheet(
            totalAmountMinor = evaluatedMinor,
            currencyCode = activeCurrency,
            categories = categories.filter { it.kind == CategoryKind.EXPENSE },
            initialSplits = splits,
            onApply = {
                splits = it
                showSplitSheet = false
            },
            onDismiss = { showSplitSheet = false },
        )
    }
}

@Composable
private fun QuickAddSelectorRow(
    label: String,
    valueText: String,
    leadingContent: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            leadingContent()
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountListPickerSheet(
    title: String,
    accounts: List<AccountWithBalance>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = AppTheme.SpacingLg),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = AppTheme.SpacingMd, vertical = AppTheme.SpacingSm),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                contentPadding = PaddingValues(vertical = AppTheme.SpacingXs),
            ) {
                items(accounts, key = { it.account.id }) { item ->
                    val isSelected = item.account.id == selectedId
                    val accent = AppTheme.parseColorHex(item.account.colorHex, MaterialTheme.colorScheme.primary)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(item.account.id) }
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                                else Color.Transparent
                            )
                            .padding(horizontal = AppTheme.SpacingMd, vertical = 12.dp)
                            .testTag("picker_account_${item.account.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AccountBalanceWallet,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.account.name,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = item.account.currencyCode,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        MoneyText(
                            amountMinor = item.currentBalanceMinor,
                            currencyCode = item.account.currencyCode,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryListPickerSheet(
    title: String,
    categories: List<CategoryRecord>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = AppTheme.SpacingLg),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = AppTheme.SpacingMd, vertical = AppTheme.SpacingSm),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                contentPadding = PaddingValues(vertical = AppTheme.SpacingXs),
            ) {
                items(categories, key = { it.id }) { cat ->
                    val isSelected = cat.id == selectedId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(cat.id) }
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                                else Color.Transparent
                            )
                            .padding(horizontal = AppTheme.SpacingMd, vertical = 12.dp)
                            .testTag("picker_category_${cat.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CategoryIconBadge(
                            iconName = cat.iconName,
                            colorHex = cat.colorHex,
                            size = 38.dp,
                        )
                        Text(
                            text = cat.name,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalculatorKeypad(onKey: (String) -> Unit) {
    val rows = listOf(
        listOf("7", "8", "9", "÷"),
        listOf("4", "5", "6", "×"),
        listOf("1", "2", "3", "−"),
        listOf(".", "0", "BACK", "+"),
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row.forEach { key ->
                    val isOp = key in setOf("+", "−", "×", "÷", "BACK")
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isOp) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .clickable { onKey(key) }
                            .testTag("calc_key_$key"),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (key == "BACK") {
                            Icon(
                                Icons.AutoMirrored.Rounded.Backspace,
                                contentDescription = "Backspace",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        } else {
                            Text(
                                text = key,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isOp) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class EditableSplitRow(
    val categoryId: String,
    val amountText: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitTransactionSheet(
    totalAmountMinor: Long,
    currencyCode: String,
    categories: List<CategoryRecord>,
    initialSplits: List<SplitInput>,
    onApply: (List<SplitInput>) -> Unit,
    onDismiss: () -> Unit,
) {
    val exp = CurrencyCode.exponentFor(currencyCode)
    var categoryPickerRowIndex by remember { mutableStateOf<Int?>(null) }
    val rows = remember(totalAmountMinor) {
        mutableStateListOf<EditableSplitRow>().apply {
            if (initialSplits.size >= 2) {
                initialSplits.forEach {
                    add(
                        EditableSplitRow(
                            categoryId = it.categoryId,
                            amountText = MoneyFormatting.minorToMajor(it.amountMinor, exp).stripTrailingZeros().toPlainString(),
                        )
                    )
                }
            } else {
                val half = totalAmountMinor / 2L
                val rest = totalAmountMinor - half
                add(
                    EditableSplitRow(
                        categoryId = categories.firstOrNull()?.id.orEmpty(),
                        amountText = MoneyFormatting.minorToMajor(half, exp).stripTrailingZeros().toPlainString(),
                    )
                )
                add(
                    EditableSplitRow(
                        categoryId = categories.getOrNull(1)?.id ?: categories.firstOrNull()?.id.orEmpty(),
                        amountText = MoneyFormatting.minorToMajor(rest, exp).stripTrailingZeros().toPlainString(),
                    )
                )
            }
        }
    }

    val allocatedMinor = rows.sumOf { MoneyFormatting.parseMajorToMinor(it.amountText, exp) ?: 0L }
    val remainingMinor = totalAmountMinor - allocatedMinor
    val isBalanced = rows.size >= 2 &&
        remainingMinor == 0L &&
        rows.all { (MoneyFormatting.parseMajorToMinor(it.amountText, exp) ?: 0L) > 0L && it.categoryId.isNotBlank() }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AppTheme.SpacingMd, vertical = AppTheme.SpacingSm),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.tx_splits_title), style = MaterialTheme.typography.titleLarge)
                MoneyText(
                    amountMinor = totalAmountMinor,
                    currencyCode = currencyCode,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                )
            }

            Text(
                text = if (isBalanced) {
                    stringResource(R.string.tx_splits_balanced)
                } else {
                    "${stringResource(R.string.tx_splits_remaining)}: ${MoneyFormatter.format(remainingMinor, currencyCode)}"
                },
                style = MaterialTheme.typography.labelLarge,
                color = if (isBalanced) AppTheme.incomeColor() else AppTheme.warningColor(),
            )

            rows.forEachIndexed { idx, row ->
                val selectedCat = categories.firstOrNull { it.id == row.categoryId }
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = row.amountText,
                                onValueChange = { rows[idx] = row.copy(amountText = it) },
                                suffix = { Text(CurrencyCode.symbolFor(currencyCode)) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            if (rows.size > 2) {
                                IconButton(onClick = { rows.removeAt(idx) }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.action_delete))
                                }
                            }
                        }
                        QuickAddSelectorRow(
                            label = stringResource(R.string.tx_category_label),
                            valueText = selectedCat?.name ?: stringResource(R.string.quick_add_select_category),
                            leadingContent = {
                                if (selectedCat != null) {
                                    CategoryIconBadge(selectedCat.iconName, selectedCat.colorHex, size = 30.dp)
                                }
                            },
                            onClick = { categoryPickerRowIndex = idx },
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = {
                    val remText = if (remainingMinor > 0L) {
                        MoneyFormatting.minorToMajor(remainingMinor, exp).stripTrailingZeros().toPlainString()
                    } else ""
                    rows.add(EditableSplitRow(categories.firstOrNull()?.id.orEmpty(), remText))
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.tx_splits_add_row))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = { onApply(emptyList()) }) {
                    Text(stringResource(R.string.tx_splits_clear), color = MaterialTheme.colorScheme.error)
                }
                Button(
                    onClick = {
                        val result = rows.map {
                            SplitInput(
                                categoryId = it.categoryId,
                                amountMinor = MoneyFormatting.parseMajorToMinor(it.amountText, exp) ?: 0L,
                            )
                        }
                        onApply(result)
                    },
                    enabled = isBalanced,
                    modifier = Modifier.testTag("split_apply_btn"),
                ) {
                    Text(stringResource(R.string.action_apply))
                }
            }
            Spacer(modifier = Modifier.height(AppTheme.SpacingMd))
        }
    }

    categoryPickerRowIndex?.let { rowIdx ->
        CategoryListPickerSheet(
            title = stringResource(R.string.quick_add_select_category),
            categories = categories,
            selectedId = rows.getOrNull(rowIdx)?.categoryId,
            onSelect = { catId ->
                rows.getOrNull(rowIdx)?.let { cur ->
                    rows[rowIdx] = cur.copy(categoryId = catId)
                }
                categoryPickerRowIndex = null
            },
            onDismiss = { categoryPickerRowIndex = null },
        )
    }
}
