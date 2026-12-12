package com.example.features.overview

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.designsystem.AppTheme
import com.example.designsystem.BankBadge
import com.example.designsystem.EmptyStateCard
import com.example.designsystem.MoneyText
import com.example.designsystem.SectionHeader
import com.example.features.MainUiState
import com.moneymanager.core.ai.InsightSeverity
import com.moneymanager.core.domain.CategoryKind
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.TransactionRecord

@Composable
fun OverviewScreen(
    uiState: MainUiState,
    onToggleMask: () -> Unit,
    onOpenInbox: () -> Unit,
    onOpenAiChat: () -> Unit,
    onOpenAccount: (String) -> Unit,
    onLoadDemoData: () -> Unit,
    contentPadding: PaddingValues,
) {
    val analytics = uiState.analytics
    val base = analytics?.baseCurrencyCode ?: uiState.baseCurrency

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
        // 1. Net Worth Hero Card (tap amount -> mask/unmask)
        item {
            NetWorthHeroCard(
                netWorthMinor = analytics?.netWorthMinor ?: 0L,
                currencyCode = base,
                masked = uiState.maskAmounts,
                onToggleMask = onToggleMask,
            )
        }

        // 2. Inbox pending_review Banner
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

        // 3. Financial Month Summary
        if (analytics != null) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(modifier = Modifier.padding(AppTheme.SpacingMd)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.overview_financial_month),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "${analytics.currentPeriod.range.startDate} – ${analytics.currentPeriod.range.endDate}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.height(AppTheme.SpacingMd))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            MonthMetricColumn(
                                label = stringResource(R.string.overview_income),
                                amountMinor = analytics.currentPeriod.incomeMinor,
                                currency = base,
                                color = AppTheme.incomeColor(),
                                masked = uiState.maskAmounts,
                            )
                            MonthMetricColumn(
                                label = stringResource(R.string.overview_expense),
                                amountMinor = analytics.currentPeriod.expenseMinor,
                                currency = base,
                                color = MaterialTheme.colorScheme.onSurface,
                                masked = uiState.maskAmounts,
                            )
                            MonthMetricColumn(
                                label = stringResource(R.string.overview_net),
                                amountMinor = analytics.currentPeriod.netMinor,
                                currency = base,
                                color = if (analytics.currentPeriod.netMinor >= 0L) AppTheme.incomeColor() else MaterialTheme.colorScheme.error,
                                masked = uiState.maskAmounts,
                                showPlus = true,
                            )
                        }
                    }
                }
            }
        }

        // 4. Accounts Carousel
        item {
            SectionHeader(title = stringResource(R.string.overview_accounts))
            Spacer(modifier = Modifier.height(AppTheme.SpacingXs))
            if (uiState.accounts.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Rounded.AccountBalanceWallet,
                    title = stringResource(R.string.overview_accounts),
                    subtitle = stringResource(R.string.overview_no_accounts),
                    action = {
                        Button(
                            onClick = onLoadDemoData,
                            modifier = Modifier.testTag("overview_load_demo_btn"),
                        ) {
                            Text(stringResource(R.string.action_load_demo))
                        }
                    },
                )
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                ) {
                    items(uiState.accounts, key = { it.account.id }) { item ->
                        Card(
                            modifier = Modifier
                                .width(172.dp)
                                .clickable { onOpenAccount(item.account.id) }
                                .testTag("overview_account_card_${item.account.id}"),
                            shape = MaterialTheme.shapes.medium,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        ) {
                            Column(modifier = Modifier.padding(AppTheme.SpacingMd)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    BankBadge(provider = item.account.bankProvider, size = 32.dp)
                                    if (!item.account.lastFourDigits.isNullOrBlank()) {
                                        Text(
                                            text = "••${item.account.lastFourDigits}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(AppTheme.SpacingMd))
                                Text(
                                    text = item.account.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                MoneyText(
                                    amountMinor = item.currentBalanceMinor,
                                    currencyCode = item.account.currencyCode,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    masked = uiState.maskAmounts,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. AI Insights Card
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

        // 6. Upcoming Bills (14 days)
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
}

@Composable
private fun NetWorthHeroCard(
    netWorthMinor: Long,
    currencyCode: String,
    masked: Boolean,
    onToggleMask: () -> Unit,
) {
    val gradient = Brush.linearGradient(
        colors = listOf(Color(0xFF0B253A), Color(0xFF0E4D3D), Color(0xFF136F56)),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AppTheme.RadiusLg))
            .background(gradient)
            .clickable(onClick = onToggleMask)
            .padding(AppTheme.SpacingLg)
            .testTag("net_worth_card"),
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.overview_net_worth),
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White.copy(alpha = 0.8f),
                )
                Icon(
                    imageVector = if (masked) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = stringResource(R.string.overview_tap_to_mask),
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
            MoneyText(
                amountMinor = netWorthMinor,
                currencyCode = currencyCode,
                style = MaterialTheme.typography.displaySmall,
                color = Color.White,
                masked = masked,
                modifier = Modifier.testTag("net_worth_amount"),
            )
            Spacer(modifier = Modifier.height(AppTheme.SpacingXs))
            Text(
                text = stringResource(R.string.overview_tap_to_mask),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.65f),
            )
        }
    }
}

@Composable
private fun MonthMetricColumn(
    label: String,
    amountMinor: Long,
    currency: String,
    color: Color,
    masked: Boolean,
    showPlus: Boolean = false,
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(2.dp))
        MoneyText(
            amountMinor = amountMinor,
            currencyCode = currency,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = color,
            showPlusSign = showPlus,
            masked = masked,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxReviewSheet(
    pendingTransactions: List<TransactionRecord>,
    categories: List<CategoryRecord>,
    onApprove: (tx: TransactionRecord, categoryId: String, merchantName: String, learnRule: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppTheme.SpacingMd, vertical = AppTheme.SpacingSm),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
        ) {
            Text(
                text = stringResource(R.string.inbox_title),
                style = MaterialTheme.typography.titleLarge,
            )

            if (pendingTransactions.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Rounded.CheckCircle,
                    title = stringResource(R.string.inbox_title),
                    subtitle = stringResource(R.string.inbox_empty),
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
                    modifier = Modifier.height(420.dp),
                ) {
                    items(pendingTransactions, key = { it.id }) { tx ->
                        InboxItemEditorCard(
                            tx = tx,
                            categories = categories.filter { it.kind == CategoryKind.EXPENSE },
                            onApprove = { catId, name, learn ->
                                onApprove(tx, catId, name, learn)
                            },
                        )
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

@Composable
private fun InboxItemEditorCard(
    tx: TransactionRecord,
    categories: List<CategoryRecord>,
    onApprove: (categoryId: String, merchantName: String, learnRule: Boolean) -> Unit,
) {
    var merchantName by remember(tx.id) { mutableStateOf(tx.merchant ?: tx.rawMerchant.orEmpty()) }
    var selectedCatId by remember(tx.id) { mutableStateOf(categories.firstOrNull()?.id.orEmpty()) }
    var learnRule by remember(tx.id) { mutableStateOf(true) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier.padding(AppTheme.SpacingMd),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = DateFormatting.formatTimestampForDisplay(tx.occurredAt),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                MoneyText(
                    amountMinor = tx.amountMinor,
                    currencyCode = tx.currencyCode,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                )
            }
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
        }
    }
}
