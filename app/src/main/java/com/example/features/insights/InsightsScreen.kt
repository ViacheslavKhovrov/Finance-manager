package com.example.features.insights

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.designsystem.AppTheme
import com.example.designsystem.EmptyStateCard
import com.example.designsystem.MoneyFormatter
import com.example.designsystem.MoneyText
import com.example.designsystem.SectionHeader
import com.example.features.MainUiState
import com.example.features.quickadd.AccountListPickerSheet
import com.moneymanager.core.ai.AiInsightItem
import com.moneymanager.core.ai.InsightSeverity
import com.moneymanager.core.ai.SavedAiReport
import com.moneymanager.core.domain.AccountWithBalance
import com.moneymanager.core.domain.BudgetProgress
import com.moneymanager.core.domain.CategoryKind
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.ChartGranularity
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.DateRange
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.ReportTimeRange
import com.moneymanager.core.services.AccountBalanceHistory
import com.moneymanager.core.services.MonthlyCashFlowPoint
import com.moneymanager.core.services.NetWorthPoint
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InsightsScreen(
    state: MainUiState,
    onSelectSegment: (Int) -> Unit,
    onAskAi: () -> Unit,
    onGenerateAiReport: () -> Unit,
    onDeleteAiReport: (String) -> Unit,
    onGenerateAiBudgets: () -> Unit,
    onSelectCashFlowRange: (ReportTimeRange) -> Unit,
    onSelectCashFlowCustomRange: (LocalDate, LocalDate) -> Unit,
    onSelectNetWorthRange: (ReportTimeRange) -> Unit,
    onSelectNetWorthCustomRange: (LocalDate, LocalDate) -> Unit,
    onSelectReportAccount: (String) -> Unit,
    onSelectAccountHistoryRange: (ReportTimeRange) -> Unit,
    onSelectAccountHistoryCustomRange: (LocalDate, LocalDate) -> Unit,
    onCreateBudget: (name: String, categoryId: String?, limitMinor: Long, rollover: Boolean) -> Unit,
    onDeleteBudget: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedSegment = state.selectedInsightsSegment
    var showAddBudgetSheet by remember { mutableStateOf(false) }
    var selectedAiReport by remember { mutableStateOf<SavedAiReport?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = AppTheme.SpacingMd),
    ) {
        Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("insights_segmented_switcher"),
        ) {
            SegmentedButton(
                selected = selectedSegment == 0,
                onClick = { onSelectSegment(0) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                modifier = Modifier.testTag("insights_tab_reports"),
            ) {
                Text(stringResource(R.string.insights_tab_reports))
            }
            SegmentedButton(
                selected = selectedSegment == 1,
                onClick = { onSelectSegment(1) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                modifier = Modifier.testTag("insights_tab_budgets"),
            ) {
                Text(stringResource(R.string.insights_tab_budgets))
            }
        }

        Spacer(modifier = Modifier.height(AppTheme.SpacingSm))

        if (selectedSegment == 0) {
            ReportsContent(
                state = state,
                onAskAi = onAskAi,
                onGenerateAiReport = onGenerateAiReport,
                onOpenAiReport = { selectedAiReport = it },
                onDeleteAiReport = onDeleteAiReport,
                onSelectCashFlowRange = onSelectCashFlowRange,
                onSelectCashFlowCustomRange = onSelectCashFlowCustomRange,
                onSelectNetWorthRange = onSelectNetWorthRange,
                onSelectNetWorthCustomRange = onSelectNetWorthCustomRange,
                onSelectReportAccount = onSelectReportAccount,
                onSelectAccountHistoryRange = onSelectAccountHistoryRange,
                onSelectAccountHistoryCustomRange = onSelectAccountHistoryCustomRange,
            )
        } else {
            BudgetsContent(
                state = state,
                onOpenAddBudget = { showAddBudgetSheet = true },
                onGenerateAiBudgets = onGenerateAiBudgets,
                onDeleteBudget = onDeleteBudget,
            )
        }
    }

    if (showAddBudgetSheet) {
        AddBudgetSheet(
            currencyCode = state.baseCurrency,
            expenseCategories = state.categories.filter { it.kind == CategoryKind.EXPENSE },
            onDismiss = { showAddBudgetSheet = false },
            onSave = { name, catId, limitMinor, rollover ->
                onCreateBudget(name, catId, limitMinor, rollover)
                showAddBudgetSheet = false
            },
        )
    }

    selectedAiReport?.let { report ->
        SavedAiReportDetailSheet(
            report = report,
            masked = state.maskAmounts,
            onDelete = {
                onDeleteAiReport(report.id)
                selectedAiReport = null
            },
            onDismiss = { selectedAiReport = null },
        )
    }
}

@Composable
private fun ReportsContent(
    state: MainUiState,
    onAskAi: () -> Unit,
    onGenerateAiReport: () -> Unit,
    onOpenAiReport: (SavedAiReport) -> Unit,
    onDeleteAiReport: (String) -> Unit,
    onSelectCashFlowRange: (ReportTimeRange) -> Unit,
    onSelectCashFlowCustomRange: (LocalDate, LocalDate) -> Unit,
    onSelectNetWorthRange: (ReportTimeRange) -> Unit,
    onSelectNetWorthCustomRange: (LocalDate, LocalDate) -> Unit,
    onSelectReportAccount: (String) -> Unit,
    onSelectAccountHistoryRange: (ReportTimeRange) -> Unit,
    onSelectAccountHistoryCustomRange: (LocalDate, LocalDate) -> Unit,
) {
    val snap = state.analytics
    val cashFlow = state.cashFlowPoints.ifEmpty { snap?.cashFlow6Months.orEmpty() }
    val nwPoints = state.netWorthHistoryPoints.ifEmpty { snap?.netWorthHistory6Months.orEmpty() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
    ) {
        if (state.aiInsights.isNotEmpty()) {
            item {
                CompactAiInsightsCard(
                    insights = state.aiInsights,
                    onAskAi = onAskAi,
                )
            }
        }

        // Saved AI Reports Section
        item(key = "saved_ai_reports_header") {
            SavedAiReportsHeader(
                isGenerating = state.isGeneratingAiReport,
                onGenerateReport = onGenerateAiReport,
            )
        }
        if (state.savedAiReports.isEmpty()) {
            item(key = "saved_ai_reports_empty") {
                SavedAiReportsEmptyCard(
                    isGenerating = state.isGeneratingAiReport,
                    onGenerateReport = onGenerateAiReport,
                    onAskAi = onAskAi,
                )
            }
        } else {
            items(state.savedAiReports, key = { "ai_report_${it.id}" }) { report ->
                SavedAiReportCard(
                    report = report,
                    onOpen = { onOpenAiReport(report) },
                    onDelete = { onDeleteAiReport(report.id) },
                )
            }
        }

        item {
            SectionHeader(title = stringResource(R.string.insights_cash_flow))
            CashFlowBarChartCard(
                points = cashFlow,
                selectedRange = state.cashFlowRange,
                customRange = state.cashFlowCustomRange,
                onSelectRange = onSelectCashFlowRange,
                onSelectCustomRange = onSelectCashFlowCustomRange,
                currencyCode = state.baseCurrency,
                masked = state.maskAmounts,
            )
        }

        item {
            SectionHeader(title = stringResource(R.string.insights_net_worth_trend))
            NetWorthLineChartCard(
                points = nwPoints,
                selectedRange = state.netWorthRange,
                customRange = state.netWorthCustomRange,
                onSelectRange = onSelectNetWorthRange,
                onSelectCustomRange = onSelectNetWorthCustomRange,
                currencyCode = state.baseCurrency,
                masked = state.maskAmounts,
            )
        }

        if (state.accounts.isNotEmpty()) {
            item {
                SectionHeader(title = stringResource(R.string.insights_account_history))
                AccountHistoryChartCard(
                    accounts = state.accounts,
                    selectedAccountId = state.selectedReportAccountId,
                    history = state.accountBalanceHistory,
                    selectedRange = state.accountHistoryRange,
                    customRange = state.accountHistoryCustomRange,
                    onSelectAccount = onSelectReportAccount,
                    onSelectRange = onSelectAccountHistoryRange,
                    onSelectCustomRange = onSelectAccountHistoryCustomRange,
                    masked = state.maskAmounts,
                )
            }
        }
    }
}

@Composable
private fun CompactAiInsightsCard(
    insights: List<AiInsightItem>,
    onAskAi: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onAskAi)
            .testTag("insights_ai_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
        ),
    ) {
        Column(modifier = Modifier.padding(AppTheme.SpacingMd)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                )
                Text(
                    text = stringResource(R.string.overview_ai_insights),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
            insights.take(2).forEach { item ->
                val accent = when (item.severity) {
                    InsightSeverity.WARNING -> AppTheme.warningColor()
                    InsightSeverity.POSITIVE -> AppTheme.incomeColor()
                    InsightSeverity.INFO -> MaterialTheme.colorScheme.secondary
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(accent),
                    )
                    Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Text(
                            text = item.body,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportRangeSelectorRow(
    ranges: List<ReportTimeRange>,
    selectedRange: ReportTimeRange,
    customRange: DateRange?,
    onSelectRange: (ReportTimeRange) -> Unit,
    onOpenCustomPicker: () -> Unit,
    tagPrefix: String,
) {
    val compactDateFmt = remember { DateTimeFormatter.ofPattern("dd.MM.yy") }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(ranges) { range ->
                FilterChip(
                    selected = selectedRange == range,
                    onClick = { onSelectRange(range) },
                    label = { Text(reportRangeLabel(range), style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.testTag("${tagPrefix}_${range.name.lowercase()}"),
                )
            }
            item {
                val isCustom = selectedRange == ReportTimeRange.CUSTOM
                val customLabel = if (isCustom && customRange != null) {
                    "${compactDateFmt.format(customRange.startDate)} – ${compactDateFmt.format(customRange.endDate)}"
                } else {
                    stringResource(R.string.report_range_custom)
                }
                FilterChip(
                    selected = isCustom,
                    onClick = onOpenCustomPicker,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.DateRange,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text(customLabel, style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.testTag("${tagPrefix}_custom"),
                )
            }
        }
        if (selectedRange == ReportTimeRange.CUSTOM && customRange != null) {
            val granularity = ChartGranularity.forDateRange(customRange.startDate, customRange.endDate)
            Text(
                text = granularityLabel(granularity),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun granularityLabel(granularity: ChartGranularity): String = when (granularity) {
    ChartGranularity.DAYS -> stringResource(R.string.report_xaxis_days)
    ChartGranularity.MONTHS -> stringResource(R.string.report_xaxis_months)
    ChartGranularity.YEARS -> stringResource(R.string.report_xaxis_years)
}

@Composable
private fun reportRangeLabel(range: ReportTimeRange): String = when (range) {
    ReportTimeRange.MONTH_1 -> stringResource(R.string.report_range_1m)
    ReportTimeRange.MONTH_3 -> stringResource(R.string.report_range_3m)
    ReportTimeRange.MONTH_6 -> stringResource(R.string.report_range_6m)
    ReportTimeRange.YEAR_1 -> stringResource(R.string.report_range_1y)
    ReportTimeRange.ALL_TIME -> stringResource(R.string.report_range_all)
    ReportTimeRange.CUSTOM -> stringResource(R.string.report_range_custom)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomDateRangeSheet(
    initialRange: DateRange?,
    onApply: (LocalDate, LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val today = remember { DateFormatting.todayUtc() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var startDate by remember(initialRange) { mutableStateOf(initialRange?.startDate ?: today.minusDays(29)) }
    var endDate by remember(initialRange) { mutableStateOf(initialRange?.endDate ?: today) }
    var pickingStart by remember { mutableStateOf<Boolean?>(null) }

    val displayFmt = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy") }
    val normalizedStart = if (startDate.isAfter(endDate)) endDate else startDate
    val normalizedEnd = if (startDate.isAfter(endDate)) startDate else endDate
    val granularity = ChartGranularity.forDateRange(normalizedStart, normalizedEnd)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppTheme.SpacingMd)
                .padding(bottom = AppTheme.SpacingLg),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
        ) {
            Text(
                text = stringResource(R.string.report_custom_range_title),
                style = MaterialTheme.typography.titleLarge,
            )

            // Quick date range presets
            LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingXs)) {
                item {
                    AssistChip(
                        onClick = {
                            startDate = today.minusDays(6)
                            endDate = today
                        },
                        label = { Text(stringResource(R.string.report_custom_preset_7d)) },
                    )
                }
                item {
                    AssistChip(
                        onClick = {
                            startDate = today.minusDays(29)
                            endDate = today
                        },
                        label = { Text(stringResource(R.string.report_custom_preset_30d)) },
                    )
                }
                item {
                    AssistChip(
                        onClick = {
                            startDate = LocalDate.of(today.year, 1, 1)
                            endDate = today
                        },
                        label = { Text(stringResource(R.string.report_custom_preset_this_year)) },
                    )
                }
                item {
                    AssistChip(
                        onClick = {
                            val prevYear = today.year - 1
                            startDate = LocalDate.of(prevYear, 1, 1)
                            endDate = LocalDate.of(prevYear, 12, 31)
                        },
                        label = { Text(stringResource(R.string.report_custom_preset_last_year)) },
                    )
                }
            }

            // Two tappable exact-day buttons (Start / End)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
            ) {
                DateEndpointCard(
                    label = stringResource(R.string.report_custom_start_date),
                    value = displayFmt.format(normalizedStart),
                    onClick = { pickingStart = true },
                    tag = "custom_range_start_button",
                    modifier = Modifier.weight(1f),
                )
                DateEndpointCard(
                    label = stringResource(R.string.report_custom_end_date),
                    value = displayFmt.format(normalizedEnd),
                    onClick = { pickingStart = false },
                    tag = "custom_range_end_button",
                    modifier = Modifier.weight(1f),
                )
            }

            // Live X-axis granularity preview
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CalendarMonth,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = granularityLabel(granularity),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }

            Button(
                onClick = { onApply(normalizedStart, normalizedEnd) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("custom_range_apply_button"),
            ) {
                Text(stringResource(R.string.report_custom_apply))
            }
        }
    }

    pickingStart?.let { isStart ->
        val initialDate = if (isStart) normalizedStart else normalizedEnd
        val initialMillis = initialDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { pickingStart = null },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                            if (isStart) {
                                startDate = picked
                                if (picked.isAfter(endDate)) endDate = picked
                            } else {
                                endDate = picked
                                if (picked.isBefore(startDate)) startDate = picked
                            }
                        }
                        pickingStart = null
                    },
                ) {
                    Text(stringResource(R.string.action_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pickingStart = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

@Composable
private fun DateEndpointCard(
    label: String,
    value: String,
    onClick: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .heightIn(min = 60.dp)
            .testTag(tag),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DateRange,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                )
            }
        }
    }
}

@Composable
private fun CashFlowBarChartCard(
    points: List<MonthlyCashFlowPoint>,
    selectedRange: ReportTimeRange,
    customRange: DateRange?,
    onSelectRange: (ReportTimeRange) -> Unit,
    onSelectCustomRange: (LocalDate, LocalDate) -> Unit,
    currencyCode: String,
    masked: Boolean,
) {
    val incomeColor = AppTheme.incomeColor()
    val expenseColor = MaterialTheme.colorScheme.error
    val deltaColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant

    var showIncome by remember { mutableStateOf(true) }
    var showExpenses by remember { mutableStateOf(true) }
    var showDelta by remember { mutableStateOf(true) }
    var showCustomPicker by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(AppTheme.SpacingMd)) {
            ReportRangeSelectorRow(
                ranges = listOf(
                    ReportTimeRange.MONTH_3,
                    ReportTimeRange.MONTH_6,
                    ReportTimeRange.YEAR_1,
                    ReportTimeRange.ALL_TIME,
                ),
                selectedRange = selectedRange,
                customRange = customRange,
                onSelectRange = onSelectRange,
                onOpenCustomPicker = { showCustomPicker = true },
                tagPrefix = "cashflow_range",
            )

            Spacer(modifier = Modifier.height(AppTheme.SpacingXs))

            // Interactive Checkboxes: Income / Expenses / Net Delta (Saldo)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SeriesCheckboxItem(
                    checked = showIncome,
                    onCheckedChange = { showIncome = it },
                    color = incomeColor,
                    label = stringResource(R.string.overview_income),
                    tag = "cashflow_cb_income",
                    modifier = Modifier.weight(1f),
                )
                SeriesCheckboxItem(
                    checked = showExpenses,
                    onCheckedChange = { showExpenses = it },
                    color = expenseColor,
                    label = stringResource(R.string.overview_expense),
                    tag = "cashflow_cb_expense",
                    modifier = Modifier.weight(1f),
                )
                SeriesCheckboxItem(
                    checked = showDelta,
                    onCheckedChange = { showDelta = it },
                    color = deltaColor,
                    label = stringResource(R.string.insights_net_delta),
                    tag = "cashflow_cb_delta",
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))

            val anySeriesSelected = showIncome || showExpenses || showDelta
            val visibleValues = buildList {
                add(0L)
                points.forEach { pt ->
                    if (showIncome) add(pt.incomeMinor)
                    if (showExpenses) add(pt.expenseMinor)
                    if (showDelta) add(pt.netMinor)
                }
            }
            val rawMin = visibleValues.minOrNull() ?: 0L
            val rawMax = visibleValues.maxOrNull() ?: 1L
            val yMin = if (rawMin < 0L) rawMin else 0L
            val yMax = if (rawMax <= yMin) yMin + 100L else rawMax
            val spanMinor = (yMax - yMin).coerceAtLeast(1L)
            val spanBd = BigDecimal(spanMinor)
            val yMid = yMin + spanMinor / 2L

            val yAxisLabels = listOf(
                formatCompactYAxisValue(yMax, currencyCode, masked),
                formatCompactYAxisValue(yMid, currencyCode, masked),
                formatCompactYAxisValue(yMin, currencyCode, masked),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp),
            ) {
                YAxisColumn(labels = yAxisLabels)
                Spacer(modifier = Modifier.width(6.dp))
                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    val padY = 10.dp.toPx()
                    val usableH = (size.height - padY * 2).coerceAtLeast(1f)
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)

                    fun yFor(valueMinor: Long): Float {
                        val ratio = BigDecimal(valueMinor - yMin)
                            .divide(spanBd, 4, RoundingMode.HALF_EVEN)
                            .toFloat()
                        return padY + usableH * (1f - ratio)
                    }

                    // 3 horizontal gridlines aligned with Y-axis labels
                    repeat(3) { idx ->
                        val y = padY + usableH * (idx / 2f)
                        drawLine(
                            color = gridColor.copy(alpha = 0.65f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = if (idx == 2) null else dashEffect,
                        )
                    }

                    val zeroY = yFor(0L)
                    if (yMin < 0L) {
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, zeroY),
                            end = Offset(size.width, zeroY),
                            strokeWidth = 1.5.dp.toPx(),
                        )
                    }

                    if (points.isNotEmpty() && anySeriesSelected) {
                        val count = points.size
                        val groupWidth = size.width / count
                        val barCount = (if (showIncome) 1 else 0) + (if (showExpenses) 1 else 0)
                        val dense = count > 18
                        val barWidth = (groupWidth * if (barCount == 2) 0.34f else 0.50f)
                            .coerceIn(1.5.dp.toPx(), 22.dp.toPx())
                        val gap = if (dense) 1.dp.toPx() else 3.dp.toPx()
                        val corner = if (dense) 2.dp.toPx() else 5.dp.toPx()

                        points.forEachIndexed { idx, pt ->
                            val centerX = idx * groupWidth + groupWidth / 2f

                            if (showIncome && pt.incomeMinor > 0L) {
                                val topY = yFor(pt.incomeMinor)
                                val barH = (zeroY - topY).coerceAtLeast(3.dp.toPx())
                                val leftX = if (barCount == 2) centerX - barWidth - gap / 2f else centerX - barWidth / 2f
                                drawRoundRect(
                                    color = incomeColor,
                                    topLeft = Offset(leftX, zeroY - barH),
                                    size = Size(barWidth, barH),
                                    cornerRadius = CornerRadius(corner, corner),
                                )
                            }

                            if (showExpenses && pt.expenseMinor > 0L) {
                                val topY = yFor(pt.expenseMinor)
                                val barH = (zeroY - topY).coerceAtLeast(3.dp.toPx())
                                val leftX = if (barCount == 2) centerX + gap / 2f else centerX - barWidth / 2f
                                drawRoundRect(
                                    color = expenseColor,
                                    topLeft = Offset(leftX, zeroY - barH),
                                    size = Size(barWidth, barH),
                                    cornerRadius = CornerRadius(corner, corner),
                                )
                            }
                        }

                        if (showDelta) {
                            val deltaCoords = points.mapIndexed { idx, pt ->
                                val x = idx * groupWidth + groupWidth / 2f
                                Offset(x, yFor(pt.netMinor))
                            }
                            if (deltaCoords.size >= 2) {
                                val path = Path()
                                deltaCoords.forEachIndexed { idx, pos ->
                                    if (idx == 0) path.moveTo(pos.x, pos.y) else path.lineTo(pos.x, pos.y)
                                }
                                drawPath(
                                    path = path,
                                    color = deltaColor,
                                    style = Stroke(width = if (dense) 2.dp.toPx() else 2.5.dp.toPx(), cap = StrokeCap.Round),
                                )
                            }
                            if (!dense) {
                                deltaCoords.forEach { pos ->
                                    drawCircle(color = deltaColor, radius = 4.dp.toPx(), center = pos)
                                }
                            } else if (deltaCoords.isNotEmpty()) {
                                drawCircle(color = deltaColor, radius = 3.5.dp.toPx(), center = deltaCoords.last())
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            ChartXAxisLabels(
                labels = points.map { it.label },
                leadingSpacerDp = 54.dp,
            )

            if (points.isNotEmpty()) {
                val totalIncome = points.sumOf { it.incomeMinor }
                val totalExpense = points.sumOf { it.expenseMinor }
                val totalDelta = Math.subtractExact(totalIncome, totalExpense)
                Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (showIncome) {
                        Column {
                            Text(
                                text = stringResource(R.string.overview_income),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            MoneyText(
                                amountMinor = totalIncome,
                                currencyCode = currencyCode,
                                color = incomeColor,
                                showPlusSign = true,
                                style = MaterialTheme.typography.labelLarge,
                                masked = masked,
                            )
                        }
                    }
                    if (showExpenses) {
                        Column(horizontalAlignment = if (showIncome && showDelta) Alignment.CenterHorizontally else Alignment.Start) {
                            Text(
                                text = stringResource(R.string.overview_expense),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            MoneyText(
                                amountMinor = -totalExpense,
                                currencyCode = currencyCode,
                                color = expenseColor,
                                style = MaterialTheme.typography.labelLarge,
                                masked = masked,
                            )
                        }
                    }
                    if (showDelta) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = stringResource(R.string.insights_net_delta),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            MoneyText(
                                amountMinor = totalDelta,
                                currencyCode = currencyCode,
                                color = deltaColor,
                                showPlusSign = totalDelta > 0L,
                                style = MaterialTheme.typography.labelLarge,
                                masked = masked,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCustomPicker) {
        CustomDateRangeSheet(
            initialRange = customRange,
            onApply = { start, end ->
                onSelectCustomRange(start, end)
                showCustomPicker = false
            },
            onDismiss = { showCustomPicker = false },
        )
    }
}

@Composable
private fun SeriesCheckboxItem(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    color: Color,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = CheckboxDefaults.colors(checkedColor = color),
            modifier = Modifier.size(34.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (checked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NetWorthLineChartCard(
    points: List<NetWorthPoint>,
    selectedRange: ReportTimeRange,
    customRange: DateRange?,
    onSelectRange: (ReportTimeRange) -> Unit,
    onSelectCustomRange: (LocalDate, LocalDate) -> Unit,
    currencyCode: String,
    masked: Boolean,
) {
    val lineColor = MaterialTheme.colorScheme.primary
    var showCustomPicker by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(AppTheme.SpacingMd)) {
            ReportRangeSelectorRow(
                ranges = listOf(
                    ReportTimeRange.MONTH_3,
                    ReportTimeRange.MONTH_6,
                    ReportTimeRange.YEAR_1,
                    ReportTimeRange.ALL_TIME,
                ),
                selectedRange = selectedRange,
                customRange = customRange,
                onSelectRange = onSelectRange,
                onOpenCustomPicker = { showCustomPicker = true },
                tagPrefix = "networth_range",
            )
            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))

            val latest = points.lastOrNull()
            if (latest != null) {
                val first = points.firstOrNull()
                val delta = if (first != null) Math.subtractExact(latest.netWorthMinor, first.netWorthMinor) else 0L
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    MoneyText(
                        amountMinor = latest.netWorthMinor,
                        currencyCode = currencyCode,
                        style = MaterialTheme.typography.headlineSmall,
                        masked = masked,
                    )
                    if (points.size >= 2) {
                        MoneyText(
                            amountMinor = delta,
                            currencyCode = currencyCode,
                            color = if (delta >= 0L) AppTheme.incomeColor() else MaterialTheme.colorScheme.error,
                            showPlusSign = delta > 0L,
                            style = MaterialTheme.typography.labelLarge,
                            masked = masked,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
            }

            if (points.size >= 2) {
                LineChartWithYAxis(
                    values = points.map { it.netWorthMinor },
                    labels = points.map { it.label },
                    currencyCode = currencyCode,
                    lineColor = lineColor,
                    masked = masked,
                )
            }
        }
    }

    if (showCustomPicker) {
        CustomDateRangeSheet(
            initialRange = customRange,
            onApply = { start, end ->
                onSelectCustomRange(start, end)
                showCustomPicker = false
            },
            onDismiss = { showCustomPicker = false },
        )
    }
}

@Composable
private fun AccountHistoryChartCard(
    accounts: List<AccountWithBalance>,
    selectedAccountId: String?,
    history: AccountBalanceHistory?,
    selectedRange: ReportTimeRange,
    customRange: DateRange?,
    onSelectAccount: (String) -> Unit,
    onSelectRange: (ReportTimeRange) -> Unit,
    onSelectCustomRange: (LocalDate, LocalDate) -> Unit,
    masked: Boolean,
) {
    var showAccountPicker by remember { mutableStateOf(false) }
    var showCustomPicker by remember { mutableStateOf(false) }
    val selectedAccount = accounts.firstOrNull { it.account.id == selectedAccountId } ?: accounts.firstOrNull()
    val accentColor = AppTheme.parseColorHex(selectedAccount?.account?.colorHex, MaterialTheme.colorScheme.secondary)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(AppTheme.SpacingMd)) {
            // Vertical Account Picker Trigger
            Surface(
                onClick = { showAccountPicker = true },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("report_account_picker"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(accentColor.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AccountBalanceWallet,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.tx_account_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = selectedAccount?.account?.name ?: stringResource(R.string.quick_add_select_account),
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.quick_add_select_account),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))

            ReportRangeSelectorRow(
                ranges = listOf(
                    ReportTimeRange.MONTH_1,
                    ReportTimeRange.MONTH_3,
                    ReportTimeRange.MONTH_6,
                    ReportTimeRange.YEAR_1,
                    ReportTimeRange.ALL_TIME,
                ),
                selectedRange = selectedRange,
                customRange = customRange,
                onSelectRange = onSelectRange,
                onOpenCustomPicker = { showCustomPicker = true },
                tagPrefix = "acc_history_range",
            )

            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))

            if (history != null && history.points.size >= 2) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    MoneyText(
                        amountMinor = history.currentBalanceMinor,
                        currencyCode = history.currencyCode,
                        style = MaterialTheme.typography.headlineSmall,
                        masked = masked,
                    )
                    MoneyText(
                        amountMinor = history.periodChangeMinor,
                        currencyCode = history.currencyCode,
                        color = if (history.periodChangeMinor >= 0L) AppTheme.incomeColor() else MaterialTheme.colorScheme.error,
                        showPlusSign = history.periodChangeMinor > 0L,
                        style = MaterialTheme.typography.labelLarge,
                        masked = masked,
                    )
                }
                Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
                LineChartWithYAxis(
                    values = history.points.map { it.balanceMinor },
                    labels = history.points.map { it.label },
                    currencyCode = history.currencyCode,
                    lineColor = accentColor,
                    masked = masked,
                )
            }
        }
    }

    if (showAccountPicker) {
        AccountListPickerSheet(
            title = stringResource(R.string.quick_add_select_account),
            accounts = accounts,
            selectedId = selectedAccount?.account?.id,
            onSelect = { accId ->
                onSelectAccount(accId)
                showAccountPicker = false
            },
            onDismiss = { showAccountPicker = false },
        )
    }

    if (showCustomPicker) {
        CustomDateRangeSheet(
            initialRange = customRange,
            onApply = { start, end ->
                onSelectCustomRange(start, end)
                showCustomPicker = false
            },
            onDismiss = { showCustomPicker = false },
        )
    }
}

@Composable
private fun LineChartWithYAxis(
    values: List<Long>,
    labels: List<String>,
    currencyCode: String,
    lineColor: Color,
    masked: Boolean,
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val rawMin = values.minOrNull() ?: 0L
    val rawMax = values.maxOrNull() ?: 0L
    val minMinor: Long
    val maxMinor: Long
    if (rawMax == rawMin) {
        val pad = abs(rawMax).coerceAtLeast(10_000L) / 10L
        minMinor = rawMin - pad
        maxMinor = rawMax + pad
    } else {
        minMinor = rawMin
        maxMinor = rawMax
    }
    val spanMinor = (maxMinor - minMinor).coerceAtLeast(1L)
    val spanBd = BigDecimal(spanMinor)
    val midMinor = minMinor + spanMinor / 2L

    val yAxisLabels = listOf(
        formatCompactYAxisValue(maxMinor, currencyCode, masked),
        formatCompactYAxisValue(midMinor, currencyCode, masked),
        formatCompactYAxisValue(minMinor, currencyCode, masked),
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp),
    ) {
        YAxisColumn(labels = yAxisLabels)
        Spacer(modifier = Modifier.width(6.dp))
        Canvas(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        ) {
            val padY = 10.dp.toPx()
            val padX = 6.dp.toPx()
            val usableH = (size.height - padY * 2).coerceAtLeast(1f)
            val usableW = (size.width - padX * 2).coerceAtLeast(1f)
            val stepX = usableW / (values.size - 1).coerceAtLeast(1)
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)

            repeat(3) { idx ->
                val y = padY + usableH * (idx / 2f)
                drawLine(
                    color = gridColor.copy(alpha = 0.65f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = if (idx == 2) null else dashEffect,
                )
            }

            val coords = values.mapIndexed { idx, v ->
                val ratio = BigDecimal(v - minMinor)
                    .divide(spanBd, 4, RoundingMode.HALF_EVEN)
                    .toFloat()
                Offset(
                    x = padX + idx * stepX,
                    y = padY + usableH * (1f - ratio),
                )
            }

            val linePath = Path()
            val fillPath = Path()
            coords.forEachIndexed { idx, pos ->
                if (idx == 0) {
                    linePath.moveTo(pos.x, pos.y)
                    fillPath.moveTo(pos.x, size.height - padY)
                    fillPath.lineTo(pos.x, pos.y)
                } else {
                    linePath.lineTo(pos.x, pos.y)
                    fillPath.lineTo(pos.x, pos.y)
                }
            }
            if (coords.isNotEmpty()) {
                fillPath.lineTo(coords.last().x, size.height - padY)
                fillPath.close()
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(lineColor.copy(alpha = 0.24f), lineColor.copy(alpha = 0.02f)),
                        startY = padY,
                        endY = size.height - padY,
                    ),
                )
            }

            drawPath(
                path = linePath,
                color = lineColor,
                style = Stroke(width = if (coords.size > 18) 2.2.dp.toPx() else 2.8.dp.toPx(), cap = StrokeCap.Round),
            )
            if (coords.size <= 16) {
                coords.forEach { pos ->
                    drawCircle(color = lineColor, radius = 3.8.dp.toPx(), center = pos)
                }
            } else if (coords.isNotEmpty()) {
                drawCircle(color = lineColor, radius = 4.dp.toPx(), center = coords.last())
            }
        }
    }

    Spacer(modifier = Modifier.height(4.dp))
    ChartXAxisLabels(
        labels = labels,
        leadingSpacerDp = 54.dp,
    )
}

@Composable
private fun YAxisColumn(labels: List<String>) {
    Column(
        modifier = Modifier
            .width(48.dp)
            .fillMaxHeight()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.End,
    ) {
        labels.forEach { lbl ->
            Text(
                text = lbl,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.End,
            )
        }
    }
}

@Composable
private fun ChartXAxisLabels(
    labels: List<String>,
    leadingSpacerDp: androidx.compose.ui.unit.Dp,
) {
    if (labels.isEmpty()) return
    // Thin labels cleanly if > 6 items so text never collides on narrow screens
    val maxTicks = 6
    val displayIndices = if (labels.size <= maxTicks) {
        labels.indices.toList()
    } else {
        val step = (labels.size - 1).toFloat() / (maxTicks - 1).toFloat()
        (0 until maxTicks).map { i -> kotlin.math.round(i * step).toInt().coerceIn(0, labels.lastIndex) }.distinct()
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = leadingSpacerDp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        displayIndices.forEach { idx ->
            Text(
                text = labels[idx],
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

internal fun formatCompactYAxisValue(
    amountMinor: Long,
    currencyCode: String,
    masked: Boolean,
): String {
    if (masked) return "•••"
    val exp = CurrencyCode.exponentFor(currencyCode)
    val major = MoneyFormatting.minorToMajor(amountMinor, exp)
    val absMajor = major.abs()
    val sign = if (major.signum() < 0) "−" else ""
    val billion = BigDecimal("1000000000")
    val million = BigDecimal("1000000")
    val thousand = BigDecimal("1000")

    return when {
        absMajor >= billion -> "${sign}${absMajor.divide(billion, 1, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString()}B"
        absMajor >= million -> "${sign}${absMajor.divide(million, 1, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString()}M"
        absMajor >= thousand -> "${sign}${absMajor.divide(thousand, if (absMajor >= BigDecimal("100000")) 0 else 1, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString()}K"
        absMajor.compareTo(BigDecimal.ZERO) == 0 -> "0"
        exp > 2 && absMajor < BigDecimal.ONE -> "${sign}${absMajor.setScale(4, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString()}"
        else -> "${sign}${absMajor.setScale(0, RoundingMode.HALF_EVEN).toPlainString()}"
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BudgetsContent(
    state: MainUiState,
    onOpenAddBudget: () -> Unit,
    onGenerateAiBudgets: () -> Unit,
    onDeleteBudget: (String) -> Unit,
) {
    val budgets = state.analytics?.budgets.orEmpty()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = onGenerateAiBudgets,
                    enabled = !state.isGeneratingAiBudgets,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("generate_ai_budgets_button"),
                ) {
                    if (state.isGeneratingAiBudgets) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (state.isGeneratingAiBudgets) {
                            stringResource(R.string.insights_ai_generating)
                        } else {
                            stringResource(R.string.insights_ai_create_budgets)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onOpenAddBudget,
                    modifier = Modifier.testTag("add_budget_button"),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(AppTheme.SpacingXs))
                    Text(stringResource(R.string.budget_add))
                }
            }
        }

        if (budgets.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Rounded.Savings,
                    title = stringResource(R.string.insights_tab_budgets),
                    subtitle = stringResource(R.string.budget_empty),
                )
            }
        } else {
            items(budgets, key = { it.budget.id }) { progress ->
                BudgetProgressCard(
                    progress = progress,
                    masked = state.maskAmounts,
                    onDelete = { onDeleteBudget(progress.budget.id) },
                )
            }
        }
    }
}

@Composable
private fun BudgetProgressCard(
    progress: BudgetProgress,
    masked: Boolean,
    onDelete: () -> Unit,
) {
    val barColor = when {
        progress.isExceeded -> MaterialTheme.colorScheme.error
        progress.isWarning -> AppTheme.warningColor()
        else -> MaterialTheme.colorScheme.primary
    }
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val markerColor = MaterialTheme.colorScheme.onSurface

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(AppTheme.SpacingMd)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                    ) {
                        Text(
                            text = progress.budget.name,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (progress.budget.rolloverEnabled) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = stringResource(R.string.budget_rollover_badge),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    val spentStr = MoneyFormatter.format(progress.spentMinor, progress.budget.currencyCode, masked = masked)
                    val limitStr = MoneyFormatter.format(progress.effectiveLimitMinor, progress.budget.currencyCode, masked = masked)
                    Text(
                        text = stringResource(R.string.budget_spent_of, spentStr, limitStr),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (progress.isExceeded) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = stringResource(R.string.budget_over_limit),
                        tint = MaterialTheme.colorScheme.error,
                    )
                } else if (progress.isWarning) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = stringResource(R.string.budget_near_limit),
                        tint = AppTheme.warningColor(),
                    )
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_budget_${progress.budget.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))

            // Progress bar with vertical pace marker
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(14.dp),
            ) {
                val barH = 8.dp.toPx()
                val topY = (size.height - barH) / 2f
                val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())

                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(0f, topY),
                    size = Size(size.width, barH),
                    cornerRadius = corner,
                )

                val fillFraction = BigDecimal(progress.spentPct.coerceIn(0, 100))
                    .divide(BigDecimal(100), 4, RoundingMode.HALF_EVEN)
                    .toFloat()
                if (fillFraction > 0f) {
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(0f, topY),
                        size = Size(size.width * fillFraction, barH),
                        cornerRadius = corner,
                    )
                }

                val paceFraction = BigDecimal(progress.pacePct.coerceIn(0, 100))
                    .divide(BigDecimal(100), 4, RoundingMode.HALF_EVEN)
                    .toFloat()
                val markerX = (size.width * paceFraction).coerceIn(2.dp.toPx(), size.width - 2.dp.toPx())
                drawLine(
                    color = markerColor,
                    start = Offset(markerX, 0f),
                    end = Offset(markerX, size.height),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingXs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${progress.spentPct}%",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = barColor,
                )
                Text(
                    text = stringResource(R.string.budget_pace_label, progress.pacePct),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddBudgetSheet(
    currencyCode: String,
    expenseCategories: List<CategoryRecord>,
    onDismiss: () -> Unit,
    onSave: (name: String, categoryId: String?, limitMinor: Long, rollover: Boolean) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember { mutableStateOf("") }
    var limitInput by remember { mutableStateOf("") }
    var selectedCategoryId by remember { mutableStateOf<String?>(null) }
    var rolloverEnabled by remember { mutableStateOf(true) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppTheme.SpacingMd)
                .padding(bottom = AppTheme.SpacingLg),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
        ) {
            Text(
                text = stringResource(R.string.budget_add),
                style = MaterialTheme.typography.titleLarge,
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.budget_name)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("budget_name_input"),
            )

            OutlinedTextField(
                value = limitInput,
                onValueChange = { limitInput = it },
                label = { Text("${stringResource(R.string.budget_limit)} ($currencyCode)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("budget_limit_input"),
            )

            Text(
                text = stringResource(R.string.tx_category_label),
                style = MaterialTheme.typography.labelLarge,
            )
            LazyColumn(
                modifier = Modifier.height(140.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item {
                    FilterChip(
                        selected = selectedCategoryId == null,
                        onClick = { selectedCategoryId = null },
                        label = { Text(stringResource(R.string.budget_all_categories)) },
                    )
                }
                items(expenseCategories, key = { it.id }) { cat ->
                    FilterChip(
                        selected = selectedCategoryId == cat.id,
                        onClick = {
                            selectedCategoryId = cat.id
                            if (name.isBlank()) name = cat.name
                        },
                        label = { Text(cat.name) },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.budget_rollover),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Switch(
                    checked = rolloverEnabled,
                    onCheckedChange = { rolloverEnabled = it },
                    modifier = Modifier.testTag("budget_rollover_switch"),
                )
            }

            val parsedLimit = MoneyFormatting.parseMajorToMinor(limitInput, CurrencyCode.exponentFor(currencyCode))
            Button(
                onClick = {
                    val finalName = name.trim().ifBlank {
                        expenseCategories.firstOrNull { it.id == selectedCategoryId }?.name ?: "Monthly Budget"
                    }
                    if (parsedLimit != null && parsedLimit > 0L) {
                        onSave(finalName, selectedCategoryId, parsedLimit, rolloverEnabled)
                    }
                },
                enabled = parsedLimit != null && parsedLimit > 0L,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("budget_save_button"),
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}
