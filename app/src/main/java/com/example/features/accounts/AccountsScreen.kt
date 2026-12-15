package com.example.features.accounts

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.designsystem.AppTheme
import com.example.designsystem.BankBadge
import com.example.designsystem.EmptyStateCard
import com.example.designsystem.MoneyFormatter
import com.example.designsystem.MoneyText
import com.example.designsystem.SectionHeader
import com.example.features.MainUiState
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.AccountWithBalance
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CreditCardDetailsRecord
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.DebtDirection
import com.moneymanager.core.domain.DebtKind
import com.moneymanager.core.domain.DebtStatus
import com.moneymanager.core.domain.DebtWithBalance
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.RecurringFrequency
import com.moneymanager.core.domain.RecurringRuleRecord
import com.moneymanager.core.services.AccountService
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlin.math.abs

@Composable
fun AccountsScreen(
    state: MainUiState,
    onToggleMask: () -> Unit,
    onCreateAccount: (
        name: String,
        type: AccountType,
        bank: BankProvider,
        currency: String,
        openingMinor: Long,
        lastFour: String?,
        ccDetails: CreditCardDetailsRecord?,
    ) -> Unit,
    onUpdateAccount: (accountId: String, newName: String, targetMinor: Long, recordInHistory: Boolean) -> Unit,
    onCreateInstallment: (title: String, totalMinor: Long, months: Int, accountId: String, currency: String) -> Unit,
    onRecordInstallmentPayment: (debtId: String) -> Unit,
    onCreateDebt: (counterparty: String, direction: DebtDirection, principalMinor: Long, currency: String, note: String?) -> Unit,
    onRecordDebtRepayment: (debtId: String, accountId: String, amountMinor: Long) -> Unit,
    onSettleDebt: (debtId: String) -> Unit,
    onCreateSubscription: (title: String, accountId: String, amountMinor: Long, currency: String, freq: RecurringFrequency, nextDue: LocalDate) -> Unit,
    onLogSubscriptionPayment: (ruleId: String) -> Unit,
    onDeleteSubscription: (ruleId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedAccountForBalance by remember { mutableStateOf<AccountWithBalance?>(null) }
    var selectedDebtForRepayment by remember { mutableStateOf<DebtWithBalance?>(null) }
    var showAddAccountSheet by remember { mutableStateOf(false) }
    var showAddInstallmentSheet by remember { mutableStateOf(false) }
    var showAddDebtSheet by remember { mutableStateOf(false) }
    var showAddSubscriptionSheet by remember { mutableStateOf(false) }

    val debitAndCash = state.accounts.filter { it.account.type != AccountType.CREDIT_CARD }
    val creditCards = state.accounts.filter { it.account.type == AccountType.CREDIT_CARD }
    val activeDebts = state.debts.filter { it.debt.status == DebtStatus.ACTIVE }
    val baseCurrency = state.analytics?.baseCurrencyCode ?: state.baseCurrency

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = AppTheme.SpacingMd,
            end = AppTheme.SpacingMd,
            top = AppTheme.SpacingSm,
            bottom = 96.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
    ) {
        // 0. Net Worth Hero Card (tap to mask/unmask)
        item {
            AccountsNetWorthHeroCard(
                netWorthMinor = state.analytics?.netWorthMinor ?: 0L,
                currencyCode = baseCurrency,
                masked = state.maskAmounts,
                onToggleMask = onToggleMask,
            )
        }

        // 1. Debit & Cash
        item {
            SectionHeader(
                title = stringResource(R.string.accounts_section_debit_cash),
                trailing = {
                    TextButton(
                        onClick = { showAddAccountSheet = true },
                        modifier = Modifier.testTag("add_account_button"),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.accounts_add_account))
                    }
                },
            )
        }
        if (debitAndCash.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Rounded.AccountBalanceWallet,
                    title = stringResource(R.string.accounts_section_debit_cash),
                    subtitle = stringResource(R.string.overview_no_accounts),
                )
            }
        } else {
            items(debitAndCash, key = { it.account.id }) { item ->
                AccountRowCard(
                    item = item,
                    masked = state.maskAmounts,
                    onClick = { selectedAccountForBalance = item },
                )
            }
        }

        // 2. Credit Cards
        item {
            SectionHeader(title = stringResource(R.string.accounts_section_credit))
        }
        if (creditCards.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAddAccountSheet = true }
                            .padding(AppTheme.SpacingMd),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                    ) {
                        Icon(Icons.Rounded.CreditCard, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = stringResource(R.string.accounts_add_account),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(creditCards, key = { it.account.id }) { item ->
                CreditCardRowCard(
                    item = item,
                    masked = state.maskAmounts,
                    onClick = { selectedAccountForBalance = item },
                )
            }
        }

        // 3. Debts & Installments
        item {
            SectionHeader(
                title = stringResource(R.string.accounts_section_debts),
                trailing = {
                    Row {
                        TextButton(
                            onClick = { showAddInstallmentSheet = true },
                            modifier = Modifier.testTag("add_installment_button"),
                        ) {
                            Text(stringResource(R.string.accounts_add_installment))
                        }
                        TextButton(
                            onClick = { showAddDebtSheet = true },
                            modifier = Modifier.testTag("add_debt_button"),
                        ) {
                            Text(stringResource(R.string.accounts_add_debt))
                        }
                    }
                },
            )
        }
        items(activeDebts, key = { it.debt.id }) { debtItem ->
            DebtInstallmentCard(
                item = debtItem,
                masked = state.maskAmounts,
                onLogPayment = {
                    if (debtItem.debt.kind == DebtKind.INSTALLMENT) {
                        onRecordInstallmentPayment(debtItem.debt.id)
                    } else {
                        selectedDebtForRepayment = debtItem
                    }
                },
                onSettle = { onSettleDebt(debtItem.debt.id) },
            )
        }

        // 4. Subscriptions
        item {
            SectionHeader(
                title = stringResource(R.string.accounts_section_subscriptions),
                trailing = {
                    TextButton(
                        onClick = { showAddSubscriptionSheet = true },
                        modifier = Modifier.testTag("add_subscription_button"),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.accounts_add_subscription))
                    }
                },
            )
        }

        if (state.subscriptionSummary.activeCount > 0) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(AppTheme.SpacingMd),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val mStr = MoneyFormatter.format(state.subscriptionSummary.monthlyTotalBaseMinor, state.subscriptionSummary.baseCurrencyCode, masked = state.maskAmounts)
                        val yStr = MoneyFormatter.format(state.subscriptionSummary.yearlyTotalBaseMinor, state.subscriptionSummary.baseCurrencyCode, masked = state.maskAmounts)
                        Text(
                            text = stringResource(R.string.sub_monthly_total, mStr),
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = stringResource(R.string.sub_yearly_total, yStr),
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }

        items(state.subscriptions, key = { it.id }) { sub ->
            SubscriptionCard(
                sub = sub,
                masked = state.maskAmounts,
                onLogPayment = { onLogSubscriptionPayment(sub.id) },
                onDelete = { onDeleteSubscription(sub.id) },
            )
        }
    }

    selectedAccountForBalance?.let { acc ->
        EditAccountSheet(
            account = acc,
            onDismiss = { selectedAccountForBalance = null },
            onSave = { newName, targetMinor, recordInHistory ->
                onUpdateAccount(acc.account.id, newName, targetMinor, recordInHistory)
                selectedAccountForBalance = null
            },
        )
    }

    selectedDebtForRepayment?.let { debt ->
        RecordDebtRepaymentSheet(
            debt = debt,
            accounts = state.accounts,
            onDismiss = { selectedDebtForRepayment = null },
            onSave = { accountId, amountMinor ->
                onRecordDebtRepayment(debt.debt.id, accountId, amountMinor)
                selectedDebtForRepayment = null
            },
        )
    }

    if (showAddAccountSheet) {
        AddAccountSheet(
            defaultCurrency = state.baseCurrency,
            onDismiss = { showAddAccountSheet = false },
            onSave = { name, type, bank, curr, opening, lastFour, cc ->
                onCreateAccount(name, type, bank, curr, opening, lastFour, cc)
                showAddAccountSheet = false
            },
        )
    }

    if (showAddInstallmentSheet) {
        AddInstallmentSheet(
            accounts = state.accounts,
            defaultCurrency = state.baseCurrency,
            onDismiss = { showAddInstallmentSheet = false },
            onSave = { title, totalMinor, months, accId, curr ->
                onCreateInstallment(title, totalMinor, months, accId, curr)
                showAddInstallmentSheet = false
            },
        )
    }

    if (showAddDebtSheet) {
        AddDebtSheet(
            defaultCurrency = state.baseCurrency,
            onDismiss = { showAddDebtSheet = false },
            onSave = { counterparty, dir, principal, curr, note ->
                onCreateDebt(counterparty, dir, principal, curr, note)
                showAddDebtSheet = false
            },
        )
    }

    if (showAddSubscriptionSheet) {
        AddSubscriptionSheet(
            accounts = state.accounts,
            defaultCurrency = state.baseCurrency,
            onDismiss = { showAddSubscriptionSheet = false },
            onSave = { title, accId, amt, curr, freq, due ->
                onCreateSubscription(title, accId, amt, curr, freq, due)
                showAddSubscriptionSheet = false
            },
        )
    }
}

@Composable
private fun AccountRowCard(
    item: AccountWithBalance,
    masked: Boolean,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("account_card_${item.account.id}"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppTheme.SpacingMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BankBadge(provider = item.account.bankProvider)
            Spacer(modifier = Modifier.width(AppTheme.SpacingMd))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.account.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = buildString {
                    append(item.account.currencyCode)
                    item.account.lastFourDigits?.let { append(" •••• $it") }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MoneyText(
                amountMinor = item.currentBalanceMinor,
                currencyCode = item.account.currencyCode,
                style = MaterialTheme.typography.titleMedium,
                masked = masked,
            )
            Spacer(modifier = Modifier.width(AppTheme.SpacingXs))
            Icon(
                imageVector = Icons.Rounded.Edit,
                contentDescription = stringResource(R.string.account_edit_balance),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CreditCardRowCard(
    item: AccountWithBalance,
    masked: Boolean,
    onClick: () -> Unit,
) {
    val cc = item.creditCardDetails
    val limit = cc?.creditLimitMinor ?: 0L
    val used = abs(item.currentBalanceMinor.coerceAtMost(0L))
    val utilizationPct = if (limit > 0L) {
        BigDecimal(used).multiply(BigDecimal(100))
            .divide(BigDecimal(limit), 0, RoundingMode.HALF_EVEN)
            .toInt()
            .coerceIn(0, 100)
    } else 0
    val barColor = when {
        utilizationPct >= 80 -> MaterialTheme.colorScheme.error
        utilizationPct >= 50 -> AppTheme.warningColor()
        else -> MaterialTheme.colorScheme.primary
    }
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("credit_card_${item.account.id}"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(AppTheme.SpacingMd)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BankBadge(provider = item.account.bankProvider)
                Spacer(modifier = Modifier.width(AppTheme.SpacingMd))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = item.account.name, style = MaterialTheme.typography.titleMedium)
                    if (cc != null) {
                        Text(
                            text = "${stringResource(R.string.credit_due_day, cc.paymentDueDay)} • ${stringResource(R.string.credit_grace_days, cc.gracePeriodDays)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                MoneyText(
                    amountMinor = item.currentBalanceMinor,
                    currencyCode = item.account.currencyCode,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (item.currentBalanceMinor < 0L) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    masked = masked,
                )
            }
            if (limit > 0L) {
                Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                ) {
                    val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    drawRoundRect(color = trackColor, size = size, cornerRadius = corner)
                    val fraction = BigDecimal(utilizationPct)
                        .divide(BigDecimal(100), 4, RoundingMode.HALF_EVEN)
                        .toFloat()
                    if (fraction > 0f) {
                        drawRoundRect(
                            color = barColor,
                            size = Size(size.width * fraction, size.height),
                            cornerRadius = corner,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.credit_utilization, utilizationPct),
                        style = MaterialTheme.typography.labelMedium,
                        color = barColor,
                    )
                    Text(
                        text = "${stringResource(R.string.credit_limit_label)}: ${MoneyFormatter.format(limit, item.account.currencyCode, masked = masked)}",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun DebtInstallmentCard(
    item: DebtWithBalance,
    masked: Boolean,
    onLogPayment: () -> Unit,
    onSettle: () -> Unit,
) {
    val debt = item.debt
    val remainingStr = MoneyFormatter.format(item.remainingMinor, debt.currencyCode, masked = masked)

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
                        Text(text = debt.counterpartyName, style = MaterialTheme.typography.titleMedium)
                        val badgeLabel = when {
                            debt.kind == DebtKind.INSTALLMENT -> stringResource(R.string.debt_installment_badge)
                            debt.direction == DebtDirection.I_OWE -> stringResource(R.string.debt_i_owe)
                            else -> stringResource(R.string.debt_owed_to_me)
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (debt.direction == DebtDirection.OWED_TO_ME) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.tertiaryContainer
                            },
                        ) {
                            Text(
                                text = badgeLabel,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.debt_remaining, remainingStr),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (debt.kind == DebtKind.INSTALLMENT && debt.installmentsTotal != null) {
                        val totalCount = debt.installmentsTotal!!
                        val left = (item.linkedRule?.remainingOccurrences ?: totalCount).coerceIn(0, totalCount)
                        val paid = (totalCount - left).coerceAtLeast(0)
                        Text(
                            text = "$paid/$totalCount • ${pluralStringResource(R.plurals.installments_remaining, left, left)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
            Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                OutlinedButton(
                    onClick = onLogPayment,
                    modifier = Modifier.testTag("debt_pay_${debt.id}"),
                ) {
                    Icon(Icons.Rounded.Payments, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.debt_record_payment))
                }
                TextButton(
                    onClick = onSettle,
                    modifier = Modifier.testTag("debt_settle_${debt.id}"),
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.debt_settle))
                }
            }
        }
    }
}

@Composable
private fun SubscriptionCard(
    sub: RecurringRuleRecord,
    masked: Boolean,
    onLogPayment: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppTheme.SpacingMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Autorenew,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.width(AppTheme.SpacingMd))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = sub.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = stringResource(R.string.sub_next_due, sub.nextDueDate),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                MoneyText(
                    amountMinor = sub.amountMinor,
                    currencyCode = sub.currencyCode,
                    style = MaterialTheme.typography.titleSmall,
                    masked = masked,
                )
                Row {
                    TextButton(
                        onClick = onLogPayment,
                        modifier = Modifier.testTag("sub_pay_${sub.id}"),
                    ) {
                        Text(stringResource(R.string.sub_log_payment))
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("sub_delete_${sub.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.action_delete),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditAccountSheet(
    account: AccountWithBalance,
    onDismiss: () -> Unit,
    onSave: (newName: String, targetMinor: Long, recordInHistory: Boolean) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val exp = CurrencyCode.exponentFor(account.account.currencyCode)
    var accountName by remember(account.account.id) { mutableStateOf(account.account.name) }
    var balanceText by remember(account.account.id) {
        mutableStateOf(MoneyFormatting.minorToMajor(account.currentBalanceMinor, exp).stripTrailingZeros().toPlainString())
    }
    var recordInHistory by remember { mutableStateOf(false) }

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
                text = stringResource(R.string.account_edit_title),
                style = MaterialTheme.typography.titleLarge,
            )
            OutlinedTextField(
                value = accountName,
                onValueChange = { accountName = it },
                label = { Text(stringResource(R.string.account_name_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edit_account_name_input"),
            )
            OutlinedTextField(
                value = balanceText,
                onValueChange = { balanceText = it },
                label = { Text("${stringResource(R.string.account_target_balance)} (${account.account.currencyCode})") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("manual_balance_input"),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.account_record_adjustment),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = stringResource(R.string.account_adjustment_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = recordInHistory,
                    onCheckedChange = { recordInHistory = it },
                    modifier = Modifier.testTag("manual_balance_record_switch"),
                )
            }
            val parsed = MoneyFormatting.parseMajorToMinor(balanceText, exp)
            Button(
                onClick = {
                    if (accountName.isNotBlank() && parsed != null) {
                        onSave(accountName.trim(), parsed, recordInHistory)
                    }
                },
                enabled = accountName.isNotBlank() && parsed != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("manual_balance_save"),
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

@Composable
private fun accountTypeLabel(type: AccountType): String = when (type) {
    AccountType.CASH -> stringResource(R.string.account_type_cash)
    AccountType.DEBIT_CARD -> stringResource(R.string.account_type_debit_card)
    AccountType.CREDIT_CARD -> stringResource(R.string.account_type_credit_card)
    AccountType.SAVINGS -> stringResource(R.string.account_type_savings)
    AccountType.INVESTMENT -> stringResource(R.string.account_type_investment)
}

@Composable
private fun frequencyLabel(frequency: RecurringFrequency): String = when (frequency) {
    RecurringFrequency.MONTHLY -> stringResource(R.string.freq_monthly)
    RecurringFrequency.YEARLY -> stringResource(R.string.freq_yearly)
    RecurringFrequency.WEEKLY -> stringResource(R.string.freq_weekly)
    else -> frequency.dbValue
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddAccountSheet(
    defaultCurrency: String,
    onDismiss: () -> Unit,
    onSave: (String, AccountType, BankProvider, String, Long, String?, CreditCardDetailsRecord?) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(AccountType.DEBIT_CARD) }
    var currency by remember { mutableStateOf(defaultCurrency) }
    var openingText by remember { mutableStateOf("0") }
    var lastFour by remember { mutableStateOf("") }
    var creditLimitText by remember { mutableStateOf("") }
    var dueDayText by remember { mutableStateOf("25") }
    var graceDaysText by remember { mutableStateOf("55") }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppTheme.SpacingMd)
                .padding(bottom = AppTheme.SpacingLg),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
        ) {
            Text(text = stringResource(R.string.accounts_add_account), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.account_name_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("new_account_name"),
            )
            Text(text = stringResource(R.string.account_type), style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                items(AccountType.entries) { t ->
                    FilterChip(
                        selected = type == t,
                        onClick = { type = t },
                        label = { Text(accountTypeLabel(t)) },
                    )
                }
            }
            Text(text = stringResource(R.string.account_currency_label), style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                items(CurrencyCode.defaultCurrencies, key = { it.code }) { c ->
                    FilterChip(
                        selected = currency == c.code,
                        onClick = { currency = c.code },
                        label = { Text(c.code) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                OutlinedTextField(
                    value = openingText,
                    onValueChange = { openingText = it },
                    label = { Text(stringResource(R.string.onboarding_opening_balance_hint)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = lastFour,
                    onValueChange = { if (it.length <= 4) lastFour = it.filter(Char::isDigit) },
                    label = { Text(stringResource(R.string.account_last_four)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            if (type == AccountType.CREDIT_CARD) {
                Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                    OutlinedTextField(
                        value = creditLimitText,
                        onValueChange = { creditLimitText = it },
                        label = { Text(stringResource(R.string.credit_limit_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1.4f),
                    )
                    OutlinedTextField(
                        value = dueDayText,
                        onValueChange = { dueDayText = it.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.credit_due_day_input)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(0.8f),
                    )
                    OutlinedTextField(
                        value = graceDaysText,
                        onValueChange = { graceDaysText = it.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.credit_grace_days_input)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(0.8f),
                    )
                }
            }

            val exp = CurrencyCode.exponentFor(currency)
            val openingMinor = MoneyFormatting.parseMajorToMinor(openingText.ifBlank { "0" }, exp) ?: 0L
            Button(
                onClick = {
                    val trimmedName = name.trim()
                    val inferredBank = AccountService.inferBankProvider(trimmedName, type)
                    val cc = if (type == AccountType.CREDIT_CARD) {
                        val limit = MoneyFormatting.parseMajorToMinor(creditLimitText.ifBlank { "500000" }, exp) ?: 50_000_000L
                        CreditCardDetailsRecord(
                            accountId = "",
                            creditLimitMinor = limit,
                            statementDay = 10,
                            paymentDueDay = (dueDayText.toIntOrNull() ?: 25).coerceIn(1, 28),
                            gracePeriodDays = (graceDaysText.toIntOrNull() ?: 55).coerceIn(1, 180),
                        )
                    } else null
                    onSave(
                        trimmedName,
                        type,
                        inferredBank,
                        currency,
                        openingMinor,
                        lastFour.takeIf { it.length == 4 },
                        cc,
                    )
                },
                enabled = name.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp).testTag("new_account_save"),
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddInstallmentSheet(
    accounts: List<AccountWithBalance>,
    defaultCurrency: String,
    onDismiss: () -> Unit,
    onSave: (String, Long, Int, String, String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember { mutableStateOf("") }
    var totalText by remember { mutableStateOf("") }
    var monthsText by remember { mutableStateOf("12") }
    var selectedAccountId by remember { mutableStateOf(accounts.firstOrNull()?.account?.id.orEmpty()) }
    val selectedCurrency = accounts.firstOrNull { it.account.id == selectedAccountId }?.account?.currencyCode ?: defaultCurrency

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppTheme.SpacingMd)
                .padding(bottom = AppTheme.SpacingLg),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
        ) {
            Text(text = stringResource(R.string.accounts_add_installment), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.installment_item_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("installment_title_input"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                OutlinedTextField(
                    value = totalText,
                    onValueChange = { totalText = it },
                    label = { Text("${stringResource(R.string.installment_total_amount)} ($selectedCurrency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1.4f),
                )
                OutlinedTextField(
                    value = monthsText,
                    onValueChange = { monthsText = it.filter(Char::isDigit) },
                    label = { Text(stringResource(R.string.installment_months_count)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(0.9f),
                )
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                items(accounts, key = { it.account.id }) { acc ->
                    FilterChip(
                        selected = selectedAccountId == acc.account.id,
                        onClick = { selectedAccountId = acc.account.id },
                        label = { Text(acc.account.name) },
                    )
                }
            }
            val parsedTotal = MoneyFormatting.parseMajorToMinor(totalText, CurrencyCode.exponentFor(selectedCurrency))
            val months = monthsText.toIntOrNull() ?: 0
            Button(
                onClick = {
                    if (parsedTotal != null && parsedTotal > 0L && months in 1..60 && selectedAccountId.isNotBlank()) {
                        onSave(title.trim(), parsedTotal, months, selectedAccountId, selectedCurrency)
                    }
                },
                enabled = title.isNotBlank() && parsedTotal != null && parsedTotal > 0L && months in 1..60 && selectedAccountId.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp).testTag("installment_save_button"),
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddDebtSheet(
    defaultCurrency: String,
    onDismiss: () -> Unit,
    onSave: (String, DebtDirection, Long, String, String?) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var counterparty by remember { mutableStateOf("") }
    var direction by remember { mutableStateOf(DebtDirection.OWED_TO_ME) }
    var amountText by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppTheme.SpacingMd)
                .padding(bottom = AppTheme.SpacingLg),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
        ) {
            Text(text = stringResource(R.string.accounts_add_debt), style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                FilterChip(
                    selected = direction == DebtDirection.OWED_TO_ME,
                    onClick = { direction = DebtDirection.OWED_TO_ME },
                    label = { Text(stringResource(R.string.debt_owed_to_me)) },
                )
                FilterChip(
                    selected = direction == DebtDirection.I_OWE,
                    onClick = { direction = DebtDirection.I_OWE },
                    label = { Text(stringResource(R.string.debt_i_owe)) },
                )
            }
            OutlinedTextField(
                value = counterparty,
                onValueChange = { counterparty = it },
                label = { Text(stringResource(R.string.debt_counterparty_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it },
                label = { Text(stringResource(R.string.amount_with_currency, defaultCurrency)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text(stringResource(R.string.tx_note_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            val parsed = MoneyFormatting.parseMajorToMinor(amountText, CurrencyCode.exponentFor(defaultCurrency))
            Button(
                onClick = {
                    if (parsed != null && parsed > 0L) {
                        onSave(counterparty.trim(), direction, parsed, defaultCurrency, note.trim().ifBlank { null })
                    }
                },
                enabled = counterparty.isNotBlank() && parsed != null && parsed > 0L,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordDebtRepaymentSheet(
    debt: DebtWithBalance,
    accounts: List<AccountWithBalance>,
    onDismiss: () -> Unit,
    onSave: (accountId: String, amountMinor: Long) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val exp = CurrencyCode.exponentFor(debt.debt.currencyCode)
    var amountText by remember {
        mutableStateOf(MoneyFormatting.minorToMajor(debt.remainingMinor, exp).stripTrailingZeros().toPlainString())
    }
    var selectedAccountId by remember { mutableStateOf(accounts.firstOrNull()?.account?.id.orEmpty()) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppTheme.SpacingMd)
                .padding(bottom = AppTheme.SpacingLg),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
        ) {
            Text(
                text = "${stringResource(R.string.debt_record_payment)} — ${debt.debt.counterpartyName}",
                style = MaterialTheme.typography.titleLarge,
            )
            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it },
                label = { Text(stringResource(R.string.amount_with_currency, debt.debt.currencyCode)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                items(accounts, key = { it.account.id }) { acc ->
                    FilterChip(
                        selected = selectedAccountId == acc.account.id,
                        onClick = { selectedAccountId = acc.account.id },
                        label = { Text(acc.account.name) },
                    )
                }
            }
            val parsed = MoneyFormatting.parseMajorToMinor(amountText, exp)
            Button(
                onClick = {
                    if (parsed != null && parsed > 0L && selectedAccountId.isNotBlank()) {
                        onSave(selectedAccountId, parsed)
                    }
                },
                enabled = parsed != null && parsed > 0L && selectedAccountId.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Text(stringResource(R.string.action_confirm))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddSubscriptionSheet(
    accounts: List<AccountWithBalance>,
    defaultCurrency: String,
    onDismiss: () -> Unit,
    onSave: (String, String, Long, String, RecurringFrequency, LocalDate) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var frequency by remember { mutableStateOf(RecurringFrequency.MONTHLY) }
    var selectedAccountId by remember { mutableStateOf(accounts.firstOrNull()?.account?.id.orEmpty()) }
    val currency = accounts.firstOrNull { it.account.id == selectedAccountId }?.account?.currencyCode ?: defaultCurrency

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppTheme.SpacingMd)
                .padding(bottom = AppTheme.SpacingLg),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
        ) {
            Text(text = stringResource(R.string.accounts_add_subscription), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.sub_service_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it },
                label = { Text(stringResource(R.string.amount_with_currency, currency)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                listOf(RecurringFrequency.MONTHLY, RecurringFrequency.YEARLY, RecurringFrequency.WEEKLY).forEach { freq ->
                    FilterChip(
                        selected = frequency == freq,
                        onClick = { frequency = freq },
                        label = { Text(frequencyLabel(freq)) },
                    )
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                items(accounts, key = { it.account.id }) { acc ->
                    FilterChip(
                        selected = selectedAccountId == acc.account.id,
                        onClick = { selectedAccountId = acc.account.id },
                        label = { Text(acc.account.name) },
                    )
                }
            }
            val parsed = MoneyFormatting.parseMajorToMinor(amountText, CurrencyCode.exponentFor(currency))
            Button(
                onClick = {
                    if (parsed != null && parsed > 0L && selectedAccountId.isNotBlank()) {
                        onSave(title.trim(), selectedAccountId, parsed, currency, frequency, DateFormatting.todayUtc().plusDays(7))
                    }
                },
                enabled = title.isNotBlank() && parsed != null && parsed > 0L && selectedAccountId.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

@Composable
private fun AccountsNetWorthHeroCard(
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

