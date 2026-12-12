package com.example.features.quickadd

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DocumentScanner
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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

    val fromAccount = accounts.firstOrNull { it.account.id == selectedAccountId }?.account
    val toAccount = accounts.firstOrNull { it.account.id == counterAccountId }?.account
    val activeCurrency = fromAccount?.currencyCode ?: CurrencyCode.KZT
    val activeExponent = CurrencyCode.exponentFor(activeCurrency)
    val evaluatedMinor = remember(expression, activeExponent) {
        MoneyFormatting.evaluateCalculatorExpression(expression, activeExponent) ?: 0L
    }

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

            // Account Picker Row
            Text(
                text = if (tabIndex == 2) stringResource(R.string.quick_add_from_account) else stringResource(R.string.tx_account_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(accounts, key = { it.account.id }) { item ->
                    FilterChip(
                        selected = selectedAccountId == item.account.id,
                        onClick = { selectedAccountId = item.account.id },
                        label = { Text("${item.account.name} (${CurrencyCode.symbolFor(item.account.currencyCode)})") },
                    )
                }
            }

            if (tabIndex == 2) {
                Text(
                    text = stringResource(R.string.quick_add_to_account),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(accounts.filter { it.account.id != selectedAccountId }, key = { it.account.id }) { item ->
                        FilterChip(
                            selected = counterAccountId == item.account.id,
                            onClick = { counterAccountId = item.account.id },
                            label = { Text("${item.account.name} (${CurrencyCode.symbolFor(item.account.currencyCode)})") },
                        )
                    }
                }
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
                // Category Chips Grid (Top categories in horizontal scroll)
                val catList = categories.filter {
                    it.kind == if (tabIndex == 1) CategoryKind.INCOME else CategoryKind.EXPENSE
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(catList, key = { it.id }) { cat ->
                        val selected = selectedCategoryId == cat.id
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surface
                                )
                                .clickable { selectedCategoryId = cat.id }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("quick_add_cat_${cat.id}"),
                        ) {
                            CategoryIconBadge(cat.iconName, cat.colorHex, size = 34.dp)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = cat.name.take(12),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                        }
                    }
                }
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
                                occurredAtIso = DateFormatting.nowUtcIso(),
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
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(categories, key = { it.id }) { cat ->
                                FilterChip(
                                    selected = row.categoryId == cat.id,
                                    onClick = { rows[idx] = row.copy(categoryId = cat.id) },
                                    label = { Text(cat.name) },
                                )
                            }
                        }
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
}
