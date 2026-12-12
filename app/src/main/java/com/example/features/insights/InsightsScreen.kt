package com.example.features.insights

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.WarningAmber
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.designsystem.AppTheme
import com.example.designsystem.EmptyStateCard
import com.example.designsystem.MoneyFormatter
import com.example.designsystem.MoneyText
import com.example.designsystem.SectionHeader
import com.example.features.MainUiState
import com.moneymanager.core.ai.AiInsightItem
import com.moneymanager.core.ai.InsightSeverity
import com.moneymanager.core.domain.BudgetProgress
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.CategoryKind
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.services.CategoryBreakdownItem
import com.moneymanager.core.services.MonthlyCashFlowPoint
import com.moneymanager.core.services.NetWorthPoint
import java.math.BigDecimal
import java.math.RoundingMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InsightsScreen(
    state: MainUiState,
    onAskAi: () -> Unit,
    onCreateBudget: (name: String, categoryId: String?, limitMinor: Long, rollover: Boolean) -> Unit,
    onDeleteBudget: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedSegment by remember { mutableIntStateOf(0) } // 0 = Reports, 1 = Budgets
    var showAddBudgetSheet by remember { mutableStateOf(false) }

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
                onClick = { selectedSegment = 0 },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                modifier = Modifier.testTag("insights_tab_reports"),
            ) {
                Text(stringResource(R.string.insights_tab_reports))
            }
            SegmentedButton(
                selected = selectedSegment == 1,
                onClick = { selectedSegment = 1 },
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
            )
        } else {
            BudgetsContent(
                state = state,
                onOpenAddBudget = { showAddBudgetSheet = true },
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
}

@Composable
private fun ReportsContent(
    state: MainUiState,
    onAskAi: () -> Unit,
) {
    val snap = state.analytics
    var selectedCategoryId by remember { mutableStateOf<String?>(null) }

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

        item {
            SectionHeader(title = stringResource(R.string.insights_spending_by_category))
            val breakdown = snap?.currentPeriod?.categoryBreakdown.orEmpty()
            val totalExpense = snap?.currentPeriod?.expenseMinor ?: 0L
            if (breakdown.isEmpty() || totalExpense <= 0L) {
                EmptyStateCard(
                    icon = Icons.Rounded.PieChart,
                    title = stringResource(R.string.insights_spending_by_category),
                    subtitle = stringResource(R.string.insights_no_expenses),
                )
            } else {
                DonutCategoryCard(
                    items = breakdown,
                    totalExpenseMinor = totalExpense,
                    currencyCode = state.baseCurrency,
                    masked = state.maskAmounts,
                    selectedCategoryId = selectedCategoryId,
                    onSelectCategory = { id ->
                        selectedCategoryId = if (selectedCategoryId == id) null else id
                    },
                )
            }
        }

        item {
            SectionHeader(title = stringResource(R.string.insights_cash_flow))
            val cashFlow = snap?.cashFlow6Months.orEmpty()
            CashFlowBarChartCard(
                points = cashFlow,
                currencyCode = state.baseCurrency,
                masked = state.maskAmounts,
            )
        }

        item {
            SectionHeader(title = stringResource(R.string.insights_net_worth_trend))
            val nwPoints = snap?.netWorthHistory6Months.orEmpty()
            NetWorthLineChartCard(
                points = nwPoints,
                currencyCode = state.baseCurrency,
                masked = state.maskAmounts,
            )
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
private fun DonutCategoryCard(
    items: List<CategoryBreakdownItem>,
    totalExpenseMinor: Long,
    currencyCode: String,
    masked: Boolean,
    selectedCategoryId: String?,
    onSelectCategory: (String?) -> Unit,
) {
    val selectedItem = items.firstOrNull { it.categoryId == selectedCategoryId }
    val surfaceTrack = MaterialTheme.colorScheme.surfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppTheme.SpacingMd),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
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

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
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

            items.take(8).forEach { item ->
                val isSelected = selectedCategoryId == item.categoryId
                val color = AppTheme.parseColorHex(item.colorHex, primaryColor)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            else Color.Transparent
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
                        style = MaterialTheme.typography.labelMedium,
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

@Composable
private fun CashFlowBarChartCard(
    points: List<MonthlyCashFlowPoint>,
    currencyCode: String,
    masked: Boolean,
) {
    val incomeColor = AppTheme.incomeColor()
    val expenseColor = MaterialTheme.colorScheme.error
    val gridColor = MaterialTheme.colorScheme.outlineVariant

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(AppTheme.SpacingMd)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LegendDot(color = incomeColor, label = stringResource(R.string.overview_income))
                LegendDot(color = expenseColor, label = stringResource(R.string.overview_expense))
            }
            Spacer(modifier = Modifier.height(AppTheme.SpacingMd))

            val maxMinor = points.maxOfOrNull { maxOf(it.incomeMinor, it.expenseMinor) }?.coerceAtLeast(1L) ?: 1L
            val maxBd = BigDecimal(maxMinor)

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(156.dp),
            ) {
                val count = points.size.coerceAtLeast(1)
                val groupWidth = size.width / count
                val barWidth = (groupWidth * 0.28f).coerceAtMost(24.dp.toPx())
                val gap = 4.dp.toPx()

                // Horizontal grid lines
                repeat(3) { idx ->
                    val y = size.height * (idx / 2f)
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx(),
                    )
                }

                points.forEachIndexed { idx, pt ->
                    val centerX = idx * groupWidth + groupWidth / 2f
                    val incRatio = BigDecimal(pt.incomeMinor).divide(maxBd, 4, RoundingMode.HALF_EVEN).toFloat()
                    val expRatio = BigDecimal(pt.expenseMinor).divide(maxBd, 4, RoundingMode.HALF_EVEN).toFloat()

                    val incH = (size.height * incRatio).coerceAtLeast(if (pt.incomeMinor > 0) 4.dp.toPx() else 0f)
                    val expH = (size.height * expRatio).coerceAtLeast(if (pt.expenseMinor > 0) 4.dp.toPx() else 0f)

                    if (incH > 0f) {
                        drawRoundRect(
                            color = incomeColor,
                            topLeft = Offset(centerX - barWidth - gap / 2f, size.height - incH),
                            size = Size(barWidth, incH),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                        )
                    }
                    if (expH > 0f) {
                        drawRoundRect(
                            color = expenseColor,
                            topLeft = Offset(centerX + gap / 2f, size.height - expH),
                            size = Size(barWidth, expH),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceAround,
            ) {
                points.forEach { pt ->
                    Text(
                        text = pt.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            val latest = points.lastOrNull()
            if (latest != null) {
                Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    MoneyText(
                        amountMinor = latest.incomeMinor,
                        currencyCode = currencyCode,
                        color = incomeColor,
                        showPlusSign = true,
                        style = MaterialTheme.typography.labelLarge,
                        masked = masked,
                    )
                    MoneyText(
                        amountMinor = -latest.expenseMinor,
                        currencyCode = currencyCode,
                        color = expenseColor,
                        style = MaterialTheme.typography.labelLarge,
                        masked = masked,
                    )
                }
            }
        }
    }
}

@Composable
private fun NetWorthLineChartCard(
    points: List<NetWorthPoint>,
    currencyCode: String,
    masked: Boolean,
) {
    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(AppTheme.SpacingMd)) {
            val latest = points.lastOrNull()
            if (latest != null) {
                MoneyText(
                    amountMinor = latest.netWorthMinor,
                    currencyCode = currencyCode,
                    style = MaterialTheme.typography.headlineSmall,
                    masked = masked,
                )
                Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
            }

            if (points.size >= 2) {
                val minMinor = points.minOf { it.netWorthMinor }
                val maxMinor = points.maxOf { it.netWorthMinor }
                val spanMinor = (maxMinor - minMinor).coerceAtLeast(1L)
                val spanBd = BigDecimal(spanMinor)

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                ) {
                    val padY = 12.dp.toPx()
                    val usableH = (size.height - padY * 2).coerceAtLeast(1f)
                    val stepX = size.width / (points.size - 1).coerceAtLeast(1)

                    repeat(3) { idx ->
                        val y = padY + usableH * (idx / 2f)
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }

                    val path = Path()
                    val coords = points.mapIndexed { idx, pt ->
                        val ratio = if (maxMinor == minMinor) {
                            0.5f
                        } else {
                            BigDecimal(pt.netWorthMinor - minMinor)
                                .divide(spanBd, 4, RoundingMode.HALF_EVEN)
                                .toFloat()
                        }
                        val x = idx * stepX
                        val y = padY + usableH * (1f - ratio)
                        Offset(x, y)
                    }

                    coords.forEachIndexed { idx, pos ->
                        if (idx == 0) path.moveTo(pos.x, pos.y) else path.lineTo(pos.x, pos.y)
                    }

                    drawPath(
                        path = path,
                        color = lineColor,
                        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                    )
                    coords.forEach { pos ->
                        drawCircle(color = lineColor, radius = 4.5.dp.toPx(), center = pos)
                    }
                }

                Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    points.forEach { pt ->
                        Text(
                            text = pt.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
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
                horizontalArrangement = Arrangement.End,
            ) {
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
