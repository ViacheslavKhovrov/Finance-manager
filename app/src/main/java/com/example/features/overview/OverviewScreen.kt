package com.example.features.overview

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.designsystem.AppTheme
import com.example.designsystem.EmptyStateCard
import com.example.designsystem.MoneyFormatter
import com.example.designsystem.MoneyText
import com.example.designsystem.SectionHeader
import com.example.features.MainUiState
import com.example.features.importexport.AiCategorizationBannerCard
import com.example.features.quickadd.AccountListPickerSheet
import com.moneymanager.core.ai.AiCategorizationProgress
import com.moneymanager.core.ai.InsightSeverity
import com.moneymanager.core.domain.AccountWithBalance
import com.moneymanager.core.domain.CategoryKind
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.SpendingPeriodMode
import com.moneymanager.core.domain.TransactionRecord
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.services.CategoryBreakdownItem
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun OverviewScreen(
    uiState: MainUiState,
    onSelectPeriodMode: (SpendingPeriodMode) -> Unit,
    onShiftPeriod: (Int) -> Unit,
    onSelectAnchorDate: (LocalDate) -> Unit,
    onOpenInbox: () -> Unit,
    onOpenAiChat: () -> Unit,
    contentPadding: PaddingValues,
) {
    val analytics = uiState.analytics
    val spendingSummary = uiState.overviewSpendingSummary ?: analytics?.currentPeriod
    val base = spendingSummary?.baseCurrencyCode ?: analytics?.baseCurrencyCode ?: uiState.baseCurrency

    var selectedCategoryId by remember(uiState.overviewPeriodMode, uiState.overviewAnchorDate) {
        mutableStateOf<String?>(null)
    }
    var showPeriodPicker by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = AppTheme.SpacingMd,
            end = AppTheme.SpacingMd,
            top = contentPadding.calculateTopPadding() + AppTheme.SpacingSm,
            bottom = contentPadding.calculateBottomPadding() + AppTheme.SpacingLg,
        ),
        verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
    ) {
        // 1. Inbox pending_review Banner
        if (uiState.pendingReviewTransactions.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenInbox)
                        .testTag("overview_inbox_banner"),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                ) {
                    Row(
                        modifier = Modifier.padding(AppTheme.SpacingMd),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Inbox,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(28.dp),
                        )
                        Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = pluralStringResource(
                                    R.plurals.inbox_pending_count,
                                    uiState.pendingReviewTransactions.size,
                                    uiState.pendingReviewTransactions.size,
                                ),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                            Text(
                                text = stringResource(R.string.overview_inbox_banner_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
            }
        }

        // 2. Spending by Category with Day / Week / Month / Year / All Time + Picker
        item {
            OverviewSpendingByCategorySection(
                mode = uiState.overviewPeriodMode,
                anchorDate = uiState.overviewAnchorDate,
                items = spendingSummary?.categoryBreakdown.orEmpty(),
                totalExpenseMinor = spendingSummary?.expenseMinor ?: 0L,
                currencyCode = base,
                masked = uiState.maskAmounts,
                selectedCategoryId = selectedCategoryId,
                onSelectCategory = { id ->
                    selectedCategoryId = if (selectedCategoryId == id) null else id
                },
                onSelectPeriodMode = onSelectPeriodMode,
                onShiftPeriod = onShiftPeriod,
                onOpenPeriodPicker = { showPeriodPicker = true },
            )
        }

        // 3. AI Insights Card
        if (uiState.aiInsights.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenAiChat)
                        .testTag("overview_ai_insights_card"),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(AppTheme.SpacingMd),
                        verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                                Text(
                                    text = stringResource(R.string.overview_ai_insights),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                            Text(
                                text = stringResource(R.string.action_ask_ai),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        uiState.aiInsights.take(3).forEach { insight ->
                            val badgeColor = when (insight.severity) {
                                InsightSeverity.WARNING -> AppTheme.warningColor()
                                InsightSeverity.POSITIVE -> AppTheme.incomeColor()
                                InsightSeverity.INFO -> MaterialTheme.colorScheme.primary
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = insight.title, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = insight.body,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (insight.metricBadge != null) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = insight.metricBadge!!,
                                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                        color = badgeColor,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Upcoming Bills (14 days)
        item {
            SectionHeader(title = stringResource(R.string.overview_upcoming_bills))
            Spacer(modifier = Modifier.height(AppTheme.SpacingXs))
            val upcoming = analytics?.upcomingBills14Days.orEmpty()
            if (upcoming.isEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Text(
                        text = stringResource(R.string.overview_no_upcoming),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(AppTheme.SpacingMd),
                    )
                }
            } else {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(AppTheme.SpacingMd),
                        verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                    ) {
                        upcoming.take(5).forEach { bill ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Rounded.Event,
                                    contentDescription = null,
                                    tint = if (bill.isCreditCard) AppTheme.warningColor() else MaterialTheme.colorScheme.primary,
                                )
                                Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = bill.title, style = MaterialTheme.typography.titleSmall)
                                    val daysInt = bill.daysUntilDue.toInt().coerceAtLeast(0)
                                    Text(
                                        text = "${DateFormatting.formatLocalDate(bill.dueDate)} · ${
                                            pluralStringResource(R.plurals.days_until_due, daysInt, daysInt)
                                        }",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                MoneyText(
                                    amountMinor = bill.amountMinor,
                                    currencyCode = bill.currencyCode,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    masked = uiState.maskAmounts,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPeriodPicker) {
        when (uiState.overviewPeriodMode) {
            SpendingPeriodMode.DAY, SpendingPeriodMode.WEEK -> {
                DayOrWeekPickerDialog(
                    initialDate = uiState.overviewAnchorDate,
                    onSelectDate = { picked ->
                        onSelectAnchorDate(picked)
                        showPeriodPicker = false
                    },
                    onDismiss = { showPeriodPicker = false },
                )
            }

            SpendingPeriodMode.MONTH -> {
                MonthPickerDialog(
                    initialDate = uiState.overviewAnchorDate,
                    onSelectMonth = { year, month ->
                        onSelectAnchorDate(LocalDate.of(year, month, 1))
                        showPeriodPicker = false
                    },
                    onDismiss = { showPeriodPicker = false },
                )
            }

            SpendingPeriodMode.YEAR -> {
                YearPickerDialog(
                    initialYear = uiState.overviewAnchorDate.year,
                    onSelectYear = { year ->
                        onSelectAnchorDate(LocalDate.of(year, 1, 1))
                        showPeriodPicker = false
                    },
                    onDismiss = { showPeriodPicker = false },
                )
            }

            SpendingPeriodMode.ALL_TIME -> {
                showPeriodPicker = false
            }
        }
    }
}

@Composable
private fun OverviewSpendingByCategorySection(
    mode: SpendingPeriodMode,
    anchorDate: LocalDate,
    items: List<CategoryBreakdownItem>,
    totalExpenseMinor: Long,
    currencyCode: String,
    masked: Boolean,
    selectedCategoryId: String?,
    onSelectCategory: (String?) -> Unit,
    onSelectPeriodMode: (SpendingPeriodMode) -> Unit,
    onShiftPeriod: (Int) -> Unit,
    onOpenPeriodPicker: () -> Unit,
) {
    val configuration = LocalConfiguration.current
    val locale = remember(configuration) {
        configuration.locales[0] ?: Locale.getDefault()
    }
    val allTimeLabel = stringResource(R.string.period_all_time)
    val periodLabel = remember(mode, anchorDate, locale, allTimeLabel) {
        formatPeriodLabel(mode, anchorDate, locale, allTimeLabel)
    }

    val selectedItem = items.firstOrNull { it.categoryId == selectedCategoryId }
    val surfaceTrack = MaterialTheme.colorScheme.surfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("overview_spending_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppTheme.SpacingMd),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.insights_spending_by_category),
                    style = MaterialTheme.typography.titleMedium,
                )
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))

            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingXs),
            ) {
                items(SpendingPeriodMode.entries) { entry ->
                    val labelRes = when (entry) {
                        SpendingPeriodMode.DAY -> R.string.period_day
                        SpendingPeriodMode.WEEK -> R.string.period_week
                        SpendingPeriodMode.MONTH -> R.string.period_month
                        SpendingPeriodMode.YEAR -> R.string.period_year
                        SpendingPeriodMode.ALL_TIME -> R.string.period_all_time
                    }
                    FilterChip(
                        selected = mode == entry,
                        onClick = { onSelectPeriodMode(entry) },
                        label = { Text(stringResource(labelRes)) },
                        modifier = Modifier.testTag("overview_period_${entry.name.lowercase()}"),
                    )
                }
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingXs))

            if (mode != SpendingPeriodMode.ALL_TIME) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(
                        onClick = { onShiftPeriod(-1) },
                        modifier = Modifier.testTag("overview_period_prev"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = stringResource(R.string.period_previous),
                        )
                    }

                    Surface(
                        onClick = onOpenPeriodPicker,
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = AppTheme.SpacingXs)
                            .heightIn(min = 48.dp)
                            .testTag("overview_period_picker_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CalendarMonth,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = periodLabel,
                                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    IconButton(
                        onClick = { onShiftPeriod(+1) },
                        modifier = Modifier.testTag("overview_period_next"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = stringResource(R.string.period_next),
                        )
                    }
                }
            } else {
                Text(
                    text = allTimeLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = AppTheme.SpacingXs),
                )
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingMd))

            if (items.isEmpty() || totalExpenseMinor <= 0L) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = AppTheme.SpacingMd),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PieChart,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
                    Text(
                        text = stringResource(R.string.insights_no_expenses),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Box(
                    modifier = Modifier.size(196.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokeWidth = 28.dp.toPx()
                        val diameter = size.minDimension - strokeWidth
                        val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
                        val arcSize = Size(diameter, diameter)

                        drawArc(
                            color = surfaceTrack,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokeWidth),
                        )

                        var startAngle = -90f
                        val totalBd = BigDecimal(totalExpenseMinor.coerceAtLeast(1L))
                        for (item in items) {
                            val sweep = BigDecimal(item.amountMinor)
                                .multiply(BigDecimal(360))
                                .divide(totalBd, 4, RoundingMode.HALF_EVEN)
                                .toFloat()
                            if (sweep > 0.5f) {
                                val baseColor = AppTheme.parseColorHex(item.colorHex, primaryColor)
                                val drawColor = if (selectedCategoryId == null || selectedCategoryId == item.categoryId) {
                                    baseColor
                                } else {
                                    baseColor.copy(alpha = 0.25f)
                                }
                                drawArc(
                                    color = drawColor,
                                    startAngle = startAngle,
                                    sweepAngle = (sweep - 1.5f).coerceAtLeast(0.5f),
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = strokeWidth, cap = StrokeCap.Butt),
                                )
                            }
                            startAngle += sweep
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    ) {
                        Text(
                            text = selectedItem?.categoryName ?: stringResource(R.string.overview_expense),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        MoneyText(
                            amountMinor = selectedItem?.amountMinor ?: totalExpenseMinor,
                            currencyCode = currencyCode,
                            style = MaterialTheme.typography.titleLarge,
                            masked = masked,
                        )
                        if (selectedItem != null) {
                            Text(
                                text = "${selectedItem.sharePct}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(AppTheme.SpacingMd))

                items.forEach { item ->
                    val isSelected = selectedCategoryId == item.categoryId
                    val color = AppTheme.parseColorHex(item.colorHex, primaryColor)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                else Color.Transparent,
                            )
                            .clickable { onSelectCategory(item.categoryId) }
                            .padding(horizontal = AppTheme.SpacingSm, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(color),
                        )
                        Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                        Text(
                            text = item.categoryName,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${item.sharePct}%",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                        MoneyText(
                            amountMinor = item.amountMinor,
                            currencyCode = currencyCode,
                            style = MaterialTheme.typography.titleSmall,
                            masked = masked,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayOrWeekPickerDialog(
    initialDate: LocalDate,
    onSelectDate: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialMillis = remember(initialDate) {
        initialDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }
    val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val millis = datePickerState.selectedDateMillis
                    val picked = if (millis != null) {
                        Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                    } else {
                        initialDate
                    }
                    onSelectDate(picked)
                },
                modifier = Modifier.testTag("period_date_picker_confirm"),
            ) {
                Text(stringResource(R.string.action_apply))
            }
        },
        dismissButton = {
            Row {
                TextButton(
                    onClick = { onSelectDate(DateFormatting.todayUtc()) },
                    modifier = Modifier.testTag("period_date_picker_today"),
                ) {
                    Text(stringResource(R.string.period_today))
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        },
    ) {
        DatePicker(state = datePickerState)
    }
}

@Composable
private fun MonthPickerDialog(
    initialDate: LocalDate,
    onSelectMonth: (year: Int, month: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val configuration = LocalConfiguration.current
    val locale = remember(configuration) {
        configuration.locales[0] ?: Locale.getDefault()
    }
    var displayYear by remember(initialDate) { mutableIntStateOf(initialDate.year) }
    val today = remember { DateFormatting.todayUtc() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.period_pick_month)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = { displayYear -= 1 }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = stringResource(R.string.period_previous),
                        )
                    }
                    Text(
                        text = displayYear.toString(),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                    IconButton(onClick = { displayYear += 1 }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = stringResource(R.string.period_next),
                        )
                    }
                }

                Month.entries.chunked(3).forEach { rowMonths ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingXs),
                    ) {
                        rowMonths.forEach { month ->
                            val isSelected = displayYear == initialDate.year && month.value == initialDate.monthValue
                            val label = month.getDisplayName(TextStyle.SHORT_STANDALONE, locale)
                                .replaceFirstChar { it.titlecase(locale) }
                            Surface(
                                onClick = { onSelectMonth(displayYear, month.value) },
                                shape = MaterialTheme.shapes.small,
                                color = if (isSelected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("month_picker_${displayYear}_${month.value}"),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelectMonth(today.year, today.monthValue) }) {
                Text(stringResource(R.string.period_today))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun YearPickerDialog(
    initialYear: Int,
    onSelectYear: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val today = remember { DateFormatting.todayUtc() }
    var blockStartYear by remember(initialYear) { mutableIntStateOf(initialYear - 7) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.period_pick_year)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = { blockStartYear -= 12 }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = stringResource(R.string.period_previous),
                        )
                    }
                    Text(
                        text = "$blockStartYear – ${blockStartYear + 11}",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                    IconButton(onClick = { blockStartYear += 12 }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = stringResource(R.string.period_next),
                        )
                    }
                }

                (blockStartYear until blockStartYear + 12).toList().chunked(3).forEach { rowYears ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingXs),
                    ) {
                        rowYears.forEach { year ->
                            val isSelected = year == initialYear
                            Surface(
                                onClick = { onSelectYear(year) },
                                shape = MaterialTheme.shapes.small,
                                color = if (isSelected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("year_picker_$year"),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = year.toString(),
                                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelectYear(today.year) }) {
                Text(stringResource(R.string.period_today))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

private fun formatPeriodLabel(
    mode: SpendingPeriodMode,
    anchorDate: LocalDate,
    locale: Locale,
    allTimeLabel: String,
): String = when (mode) {
    SpendingPeriodMode.DAY -> {
        DateTimeFormatter.ofPattern("d MMM yyyy", locale).format(anchorDate)
    }

    SpendingPeriodMode.WEEK -> {
        val range = DateFormatting.spendingPeriodRange(anchorDate, SpendingPeriodMode.WEEK)
        val sameYear = range.startDate.year == range.endDate.year
        val sameMonth = sameYear && range.startDate.month == range.endDate.month
        val startFmt = when {
            sameMonth -> DateTimeFormatter.ofPattern("d", locale)
            sameYear -> DateTimeFormatter.ofPattern("d MMM", locale)
            else -> DateTimeFormatter.ofPattern("d MMM yyyy", locale)
        }
        val endFmt = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
        "${startFmt.format(range.startDate)} – ${endFmt.format(range.endDate)}"
    }

    SpendingPeriodMode.MONTH -> {
        val monthName = anchorDate.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
            .replaceFirstChar { it.titlecase(locale) }
        "$monthName ${anchorDate.year}"
    }

    SpendingPeriodMode.YEAR -> anchorDate.year.toString()

    SpendingPeriodMode.ALL_TIME -> allTimeLabel
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxReviewSheet(
    pendingTransactions: List<TransactionRecord>,
    accounts: List<AccountWithBalance>,
    categories: List<CategoryRecord>,
    aiCategorizationProgress: AiCategorizationProgress,
    onApprove: (tx: TransactionRecord, categoryId: String, merchantName: String, learnRule: Boolean) -> Unit,
    onConvertToTransfer: (tx: TransactionRecord, fromAccountId: String, toAccountId: String, merchantName: String?) -> Unit,
    onDelete: (String) -> Unit,
    onCategorizeWithHelium: () -> Unit,
    onCancelAiCategorization: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val accountsById = remember(accounts) { accounts.associateBy { it.account.id } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppTheme.SpacingMd, vertical = AppTheme.SpacingSm),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
        ) {
            Text(
                text = stringResource(R.string.inbox_title),
                style = MaterialTheme.typography.titleLarge,
            )

            if (pendingTransactions.isNotEmpty() || aiCategorizationProgress.isRunning) {
                AiCategorizationBannerCard(
                    uncategorizedCount = pendingTransactions.size,
                    progress = aiCategorizationProgress,
                    onStartCategorization = onCategorizeWithHelium,
                    onStopCategorization = onCancelAiCategorization,
                )
            }

            if (pendingTransactions.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Rounded.CheckCircle,
                    title = stringResource(R.string.inbox_title),
                    subtitle = stringResource(R.string.inbox_empty),
                )
            } else {
                Text(
                    text = stringResource(R.string.inbox_swipe_delete_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
                    modifier = Modifier.heightIn(max = 500.dp),
                ) {
                    items(pendingTransactions, key = { it.id }) { tx ->
                        val dismissState = rememberSwipeToDismissBoxState(
                            confirmValueChange = { value ->
                                if (value == SwipeToDismissBoxValue.StartToEnd ||
                                    value == SwipeToDismissBoxValue.EndToStart
                                ) {
                                    onDelete(tx.id)
                                    true
                                } else {
                                    false
                                }
                            },
                        )
                        SwipeToDismissBox(
                            state = dismissState,
                            backgroundContent = {
                                val alignment = when (dismissState.dismissDirection) {
                                    SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
                                    else -> Alignment.CenterEnd
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(MaterialTheme.shapes.medium)
                                        .background(MaterialTheme.colorScheme.errorContainer)
                                        .padding(horizontal = 20.dp),
                                    contentAlignment = alignment,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Delete,
                                            contentDescription = stringResource(R.string.action_delete),
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                        )
                                        Text(
                                            text = stringResource(R.string.action_delete),
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.testTag("inbox_swipe_${tx.id}"),
                        ) {
                            InboxItemEditorCard(
                                tx = tx,
                                accounts = accounts,
                                sourceAccount = accountsById[tx.accountId],
                                categories = categories.filter {
                                    it.kind == if (tx.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                                },
                                onApprove = { catId, name, learn ->
                                    onApprove(tx, catId, name, learn)
                                },
                                onConvertToTransfer = { fromId, toId, name ->
                                    onConvertToTransfer(tx, fromId, toId, name)
                                },
                                onDelete = { onDelete(tx.id) },
                            )
                        }
                    }
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.action_close))
            }
            Spacer(modifier = Modifier.height(AppTheme.SpacingMd))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InboxItemEditorCard(
    tx: TransactionRecord,
    accounts: List<AccountWithBalance>,
    sourceAccount: AccountWithBalance?,
    categories: List<CategoryRecord>,
    onApprove: (categoryId: String, merchantName: String, learnRule: Boolean) -> Unit,
    onConvertToTransfer: (fromAccountId: String, toAccountId: String, merchantName: String?) -> Unit,
    onDelete: () -> Unit,
) {
    var merchantName by remember(tx.id) { mutableStateOf(tx.merchant ?: tx.rawMerchant.orEmpty()) }
    var selectedCatId by remember(tx.id, tx.categoryId) {
        mutableStateOf(tx.categoryId ?: categories.firstOrNull()?.id.orEmpty())
    }
    var learnRule by remember(tx.id) { mutableStateOf(true) }
    var isTransferMode by remember(tx.id) { mutableStateOf(false) }

    val otherAccounts = remember(accounts, tx.accountId) {
        accounts.filter { it.account.id != tx.accountId }
    }
    var counterAccountId by remember(tx.id, otherAccounts) {
        mutableStateOf(otherAccounts.firstOrNull()?.account?.id.orEmpty())
    }
    // Outgoing expense push defaults to tx.accountId -> counter; incoming push defaults to counter -> tx.accountId
    var isTxAccountSource by remember(tx.id) { mutableStateOf(tx.type != TransactionType.INCOME) }
    var showCounterPicker by remember(tx.id) { mutableStateOf(false) }

    val counterAccount = otherAccounts.firstOrNull { it.account.id == counterAccountId }
    val fromAccount = if (isTxAccountSource) sourceAccount else counterAccount
    val toAccount = if (isTxAccountSource) counterAccount else sourceAccount
    val isIncome = tx.type == TransactionType.INCOME

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(AppTheme.SpacingMd),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
        ) {
            // Header row: Timestamp + Account name + Amount + Quick X Delete button (48.dp touch target)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = DateFormatting.formatTimestampForDisplay(tx.occurredAt),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (sourceAccount != null) {
                        Text(
                            text = sourceAccount.account.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                MoneyText(
                    amountMinor = if (isIncome) tx.amountMinor else -tx.amountMinor,
                    currencyCode = tx.currencyCode,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = if (isIncome) AppTheme.incomeColor() else MaterialTheme.colorScheme.onSurface,
                    showPlusSign = isIncome,
                )
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("inbox_delete_${tx.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.inbox_remove_item),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // Operation vs Transfer toggle (when at least 2 accounts exist)
            if (otherAccounts.isNotEmpty()) {
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("inbox_mode_switch_${tx.id}"),
                ) {
                    SegmentedButton(
                        selected = !isTransferMode,
                        onClick = { isTransferMode = false },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                    ) {
                        Text(
                            text = if (isIncome) {
                                stringResource(R.string.quick_add_income)
                            } else {
                                stringResource(R.string.quick_add_expense)
                            },
                            maxLines = 1,
                        )
                    }
                    SegmentedButton(
                        selected = isTransferMode,
                        onClick = { isTransferMode = true },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    ) {
                        Text(
                            text = stringResource(R.string.inbox_mode_transfer),
                            maxLines = 1,
                        )
                    }
                }
            }

            if (!isTransferMode) {
                OutlinedTextField(
                    value = merchantName,
                    onValueChange = { merchantName = it },
                    label = { Text(stringResource(R.string.tx_merchant_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(categories, key = { it.id }) { cat ->
                        FilterChip(
                            selected = selectedCatId == cat.id,
                            onClick = { selectedCatId = cat.id },
                            label = { Text(cat.name) },
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(checked = learnRule, onCheckedChange = { learnRule = it })
                    Text(
                        text = stringResource(R.string.inbox_learn_rule),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = { if (selectedCatId.isNotBlank()) onApprove(selectedCatId, merchantName, learnRule) },
                        modifier = Modifier.testTag("inbox_approve_${tx.id}"),
                    ) {
                        Text(stringResource(R.string.inbox_approve))
                    }
                }
            } else {
                // Convert-to-Transfer flow right inside Inbox
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        InboxTransferAccountPill(
                            label = stringResource(R.string.quick_add_from_account),
                            account = fromAccount,
                            clickable = !isTxAccountSource,
                            onClick = { showCounterPicker = true },
                        )
                        InboxTransferAccountPill(
                            label = stringResource(R.string.quick_add_to_account),
                            account = toAccount,
                            clickable = isTxAccountSource,
                            onClick = { showCounterPicker = true },
                        )
                    }
                    IconButton(
                        onClick = { isTxAccountSource = !isTxAccountSource },
                        modifier = Modifier.testTag("inbox_swap_dir_${tx.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SwapVert,
                            contentDescription = stringResource(R.string.inbox_swap_direction),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Button(
                    onClick = {
                        val fId = fromAccount?.account?.id
                        val tId = toAccount?.account?.id
                        if (!fId.isNullOrBlank() && !tId.isNullOrBlank() && fId != tId) {
                            onConvertToTransfer(fId, tId, merchantName)
                        }
                    },
                    enabled = fromAccount != null && toAccount != null && fromAccount.account.id != toAccount.account.id,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("inbox_convert_transfer_${tx.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapHoriz,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.inbox_save_transfer))
                }
            }
        }
    }

    if (showCounterPicker) {
        AccountListPickerSheet(
            title = if (isTxAccountSource) {
                stringResource(R.string.quick_add_to_account)
            } else {
                stringResource(R.string.quick_add_from_account)
            },
            accounts = otherAccounts,
            selectedId = counterAccountId,
            onSelect = { selected ->
                counterAccountId = selected
                showCounterPicker = false
            },
            onDismiss = { showCounterPicker = false },
        )
    }
}

@Composable
private fun InboxTransferAccountPill(
    label: String,
    account: AccountWithBalance?,
    clickable: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = clickable,
        shape = RoundedCornerShape(12.dp),
        color = if (clickable) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
        border = BorderStroke(
            width = 1.dp,
            color = if (clickable) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AccountBalanceWallet,
                contentDescription = null,
                tint = if (clickable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = account?.let {
                        "${it.account.name} · ${MoneyFormatter.format(it.currentBalanceMinor, it.account.currencyCode)}"
                    } ?: stringResource(R.string.quick_add_select_account),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (clickable) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = label,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
