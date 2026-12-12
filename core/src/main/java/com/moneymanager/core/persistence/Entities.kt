package com.moneymanager.core.persistence

import androidx.room.ColumnInfo
import androidx.room.DatabaseView
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey
import com.moneymanager.core.domain.AccountRecord
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.AppSettingRecord
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.BudgetPeriodType
import com.moneymanager.core.domain.BudgetRecord
import com.moneymanager.core.domain.CategoryKind
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.CreditCardDetailsRecord
import com.moneymanager.core.domain.CurrencyRecord
import com.moneymanager.core.domain.DebtDirection
import com.moneymanager.core.domain.DebtEffect
import com.moneymanager.core.domain.DebtKind
import com.moneymanager.core.domain.DebtRecord
import com.moneymanager.core.domain.DebtStatus
import com.moneymanager.core.domain.ExchangeRateRecord
import com.moneymanager.core.domain.ImportBatchRecord
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.MatchType
import com.moneymanager.core.domain.MerchantRuleRecord
import com.moneymanager.core.domain.RateSource
import com.moneymanager.core.domain.RecurringFrequency
import com.moneymanager.core.domain.RecurringRuleRecord
import com.moneymanager.core.domain.TagRecord
import com.moneymanager.core.domain.TransactionRecord
import com.moneymanager.core.domain.TransactionSplitRecord
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.domain.TransactionType

@Entity(tableName = "currencies")
data class CurrencyEntity(
    @PrimaryKey val code: String,
    val symbol: String,
    val name: String,
    @ColumnInfo(name = "minor_unit_exponent") val minorUnitExponent: Int = 2,
)

@Entity(
    tableName = "exchange_rates",
    primaryKeys = ["base_currency", "quote_currency", "effective_date"],
    foreignKeys = [
        ForeignKey(
            entity = CurrencyEntity::class,
            parentColumns = ["code"],
            childColumns = ["base_currency"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CurrencyEntity::class,
            parentColumns = ["code"],
            childColumns = ["quote_currency"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["quote_currency"], name = "idx_exchange_rates_quote"),
    ],
)
data class ExchangeRateEntity(
    @ColumnInfo(name = "base_currency") val baseCurrency: String,
    @ColumnInfo(name = "quote_currency") val quoteCurrency: String,
    @ColumnInfo(name = "rate_micros") val rateMicros: Long,
    @ColumnInfo(name = "effective_date") val effectiveDate: String,
    val source: String = "manual",
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(
    tableName = "accounts",
    foreignKeys = [
        ForeignKey(
            entity = CurrencyEntity::class,
            parentColumns = ["code"],
            childColumns = ["currency_code"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["currency_code"], name = "idx_accounts_currency"),
        Index(value = ["is_archived", "sort_order"], name = "idx_accounts_active_order"),
    ],
)
data class AccountEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: String,
    @ColumnInfo(name = "bank_provider") val bankProvider: String = "none",
    @ColumnInfo(name = "currency_code") val currencyCode: String,
    @ColumnInfo(name = "opening_balance_minor") val openingBalanceMinor: Long = 0L,
    @ColumnInfo(name = "icon_name") val iconName: String = "credit_card",
    @ColumnInfo(name = "color_hex") val colorHex: String = "#0A84FF",
    @ColumnInfo(name = "last_four_digits") val lastFourDigits: String? = null,
    @ColumnInfo(name = "wallet_card_alias") val walletCardAlias: String? = null,
    @ColumnInfo(name = "include_in_net_worth") val includeInNetWorth: Int = 1,
    @ColumnInfo(name = "is_archived") val isArchived: Int = 0,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(
    tableName = "credit_card_details",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class CreditCardDetailsEntity(
    @PrimaryKey @ColumnInfo(name = "account_id") val accountId: String,
    @ColumnInfo(name = "credit_limit_minor") val creditLimitMinor: Long,
    @ColumnInfo(name = "statement_day") val statementDay: Int,
    @ColumnInfo(name = "payment_due_day") val paymentDueDay: Int,
    @ColumnInfo(name = "grace_period_days") val gracePeriodDays: Int = 30,
    @ColumnInfo(name = "apr_bps") val aprBps: Int = 0,
    @ColumnInfo(name = "min_payment_pct_bps") val minPaymentPctBps: Int = 500,
)

@Entity(
    tableName = "categories",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["parent_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["parent_id"], name = "idx_categories_parent"),
        Index(value = ["kind", "is_archived", "sort_order"], name = "idx_categories_kind_order"),
    ],
)
data class CategoryEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "parent_id") val parentId: String? = null,
    val name: String,
    val kind: String,
    @ColumnInfo(name = "icon_name") val iconName: String,
    @ColumnInfo(name = "color_hex") val colorHex: String,
    @ColumnInfo(name = "is_system") val isSystem: Int = 0,
    @ColumnInfo(name = "is_archived") val isArchived: Int = 0,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: String,
)

@Entity(
    tableName = "tags",
    indices = [
        Index(value = ["name"], unique = true, name = "idx_tags_name_unique"),
    ],
)
data class TagEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "color_hex") val colorHex: String = "#8E8E93",
)

@Entity(
    tableName = "debts",
    foreignKeys = [
        ForeignKey(
            entity = CurrencyEntity::class,
            parentColumns = ["code"],
            childColumns = ["currency_code"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["currency_code"], name = "idx_debts_currency"),
        Index(value = ["category_id"], name = "idx_debts_category"),
        Index(value = ["status", "kind", "due_date"], name = "idx_debts_status_due"),
    ],
)
data class DebtEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "counterparty_name") val counterpartyName: String,
    val kind: String = "loan",
    val direction: String,
    @ColumnInfo(name = "currency_code") val currencyCode: String,
    @ColumnInfo(name = "principal_minor") val principalMinor: Long,
    @ColumnInfo(name = "interest_rate_bps") val interestRateBps: Int = 0,
    @ColumnInfo(name = "installments_total") val installmentsTotal: Int? = null,
    @ColumnInfo(name = "monthly_payment_minor") val monthlyPaymentMinor: Long? = null,
    @ColumnInfo(name = "category_id") val categoryId: String? = null,
    @ColumnInfo(name = "start_date") val startDate: String,
    @ColumnInfo(name = "due_date") val dueDate: String? = null,
    val status: String = "active",
    val note: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(
    tableName = "recurring_rules",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["counter_account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = DebtEntity::class,
            parentColumns = ["id"],
            childColumns = ["debt_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = CurrencyEntity::class,
            parentColumns = ["code"],
            childColumns = ["currency_code"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["is_active", "next_due_date"], name = "idx_recurring_next_due"),
        Index(value = ["account_id"], name = "idx_recurring_account"),
        Index(value = ["counter_account_id"], name = "idx_recurring_counter_account"),
        Index(value = ["category_id"], name = "idx_recurring_category"),
        Index(value = ["debt_id"], name = "idx_recurring_debt"),
        Index(value = ["currency_code"], name = "idx_recurring_currency"),
    ],
)
data class RecurringRuleEntity(
    @PrimaryKey val id: String,
    val title: String,
    val type: String,
    @ColumnInfo(name = "account_id") val accountId: String,
    @ColumnInfo(name = "counter_account_id") val counterAccountId: String? = null,
    @ColumnInfo(name = "category_id") val categoryId: String? = null,
    @ColumnInfo(name = "debt_id") val debtId: String? = null,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    @ColumnInfo(name = "currency_code") val currencyCode: String,
    val frequency: String,
    @ColumnInfo(name = "interval_count") val intervalCount: Int = 1,
    @ColumnInfo(name = "day_of_month") val dayOfMonth: Int? = null,
    @ColumnInfo(name = "start_date") val startDate: String,
    @ColumnInfo(name = "end_date") val endDate: String? = null,
    @ColumnInfo(name = "next_due_date") val nextDueDate: String,
    @ColumnInfo(name = "remaining_occurrences") val remainingOccurrences: Int? = null,
    @ColumnInfo(name = "auto_post") val autoPost: Int = 0,
    @ColumnInfo(name = "notify_days_before") val notifyDaysBefore: Int = 1,
    @ColumnInfo(name = "is_subscription") val isSubscription: Int = 0,
    @ColumnInfo(name = "is_active") val isActive: Int = 1,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(tableName = "import_batches")
data class ImportBatchEntity(
    @PrimaryKey val id: String,
    val source: String,
    @ColumnInfo(name = "file_name") val fileName: String? = null,
    @ColumnInfo(name = "imported_count") val importedCount: Int = 0,
    @ColumnInfo(name = "skipped_count") val skippedCount: Int = 0,
    @ColumnInfo(name = "reconciled_count") val reconciledCount: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: String,
)

@Entity(
    tableName = "merchant_rules",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["is_active", "priority"], name = "idx_merchant_rules_active"),
        Index(value = ["category_id"], name = "idx_merchant_rules_category"),
        Index(value = ["account_id"], name = "idx_merchant_rules_account"),
    ],
)
data class MerchantRuleEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "match_pattern") val matchPattern: String,
    @ColumnInfo(name = "match_type") val matchType: String = "contains",
    @ColumnInfo(name = "normalized_merchant") val normalizedMerchant: String? = null,
    @ColumnInfo(name = "category_id") val categoryId: String? = null,
    @ColumnInfo(name = "account_id") val accountId: String? = null,
    val priority: Int = 100,
    @ColumnInfo(name = "hit_count") val hitCount: Int = 0,
    @ColumnInfo(name = "is_active") val isActive: Int = 1,
    @ColumnInfo(name = "created_at") val createdAt: String,
)

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CurrencyEntity::class,
            parentColumns = ["code"],
            childColumns = ["currency_code"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["counter_account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CurrencyEntity::class,
            parentColumns = ["code"],
            childColumns = ["counter_currency_code"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CurrencyEntity::class,
            parentColumns = ["code"],
            childColumns = ["base_currency_code"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = DebtEntity::class,
            parentColumns = ["id"],
            childColumns = ["debt_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = RecurringRuleEntity::class,
            parentColumns = ["id"],
            childColumns = ["recurring_rule_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = ImportBatchEntity::class,
            parentColumns = ["id"],
            childColumns = ["import_batch_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["occurred_at"], name = "idx_tx_occurred_at"),
        Index(value = ["account_id", "status", "occurred_at"], name = "idx_tx_account_status"),
        Index(value = ["counter_account_id", "status", "occurred_at"], name = "idx_tx_counter_account"),
        Index(value = ["category_id", "occurred_at"], name = "idx_tx_category_date"),
        Index(value = ["status", "occurred_at"], name = "idx_tx_status_review"),
        Index(value = ["debt_id"], name = "idx_tx_debt"),
        Index(value = ["recurring_rule_id"], name = "idx_tx_recurring_rule"),
        Index(value = ["import_batch_id"], name = "idx_tx_import_batch"),
        Index(value = ["currency_code"], name = "idx_tx_currency"),
        Index(value = ["base_currency_code"], name = "idx_tx_base_currency"),
        Index(value = ["counter_currency_code"], name = "idx_tx_counter_currency"),
        Index(value = ["import_hash"], unique = true, name = "idx_tx_import_hash"),
    ],
)
data class TransactionEntity(
    @PrimaryKey val id: String,
    val type: String,
    val status: String = "posted",
    @ColumnInfo(name = "account_id") val accountId: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    @ColumnInfo(name = "currency_code") val currencyCode: String,
    @ColumnInfo(name = "counter_account_id") val counterAccountId: String? = null,
    @ColumnInfo(name = "counter_amount_minor") val counterAmountMinor: Long? = null,
    @ColumnInfo(name = "counter_currency_code") val counterCurrencyCode: String? = null,
    @ColumnInfo(name = "fee_minor") val feeMinor: Long = 0L,
    @ColumnInfo(name = "base_currency_code") val baseCurrencyCode: String,
    @ColumnInfo(name = "base_amount_minor") val baseAmountMinor: Long,
    @ColumnInfo(name = "fx_rate_micros") val fxRateMicros: Long = 1_000_000L,
    @ColumnInfo(name = "category_id") val categoryId: String? = null,
    val merchant: String? = null,
    @ColumnInfo(name = "raw_merchant") val rawMerchant: String? = null,
    val note: String? = null,
    @ColumnInfo(name = "occurred_at") val occurredAt: String,
    @ColumnInfo(name = "debt_id") val debtId: String? = null,
    @ColumnInfo(name = "debt_effect") val debtEffect: String? = null,
    @ColumnInfo(name = "recurring_rule_id") val recurringRuleId: String? = null,
    @ColumnInfo(name = "import_batch_id") val importBatchId: String? = null,
    val source: String = "manual",
    @ColumnInfo(name = "is_reconciled") val isReconciled: Int = 0,
    @ColumnInfo(name = "import_hash") val importHash: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Fts4(
    contentEntity = TransactionEntity::class,
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
)
@Entity(tableName = "transactions_fts")
data class TransactionFtsEntity(
    val merchant: String?,
    @ColumnInfo(name = "raw_merchant") val rawMerchant: String?,
    val note: String?,
)

@Entity(
    tableName = "transaction_splits",
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["transaction_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["transaction_id"], name = "idx_tx_splits_tx"),
        Index(value = ["category_id"], name = "idx_tx_splits_category"),
    ],
)
data class TransactionSplitEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "transaction_id") val transactionId: String,
    @ColumnInfo(name = "category_id") val categoryId: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    val note: String? = null,
)

@Entity(
    tableName = "transaction_tags",
    primaryKeys = ["transaction_id", "tag_id"],
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["transaction_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tag_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["tag_id"], name = "idx_tx_tags_tag"),
    ],
)
data class TransactionTagEntity(
    @ColumnInfo(name = "transaction_id") val transactionId: String,
    @ColumnInfo(name = "tag_id") val tagId: String,
)

@Entity(
    tableName = "budgets",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = CurrencyEntity::class,
            parentColumns = ["code"],
            childColumns = ["currency_code"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["category_id"], name = "idx_budgets_category"),
        Index(value = ["currency_code"], name = "idx_budgets_currency"),
        Index(value = ["is_active", "period_type"], name = "idx_budgets_active"),
    ],
)
data class BudgetEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "category_id") val categoryId: String? = null,
    @ColumnInfo(name = "currency_code") val currencyCode: String,
    @ColumnInfo(name = "limit_minor") val limitMinor: Long,
    @ColumnInfo(name = "period_type") val periodType: String = "monthly",
    @ColumnInfo(name = "start_date") val startDate: String,
    @ColumnInfo(name = "end_date") val endDate: String? = null,
    @ColumnInfo(name = "rollover_enabled") val rolloverEnabled: Int = 0,
    @ColumnInfo(name = "alert_threshold_pct") val alertThresholdPct: Int = 80,
    @ColumnInfo(name = "is_active") val isActive: Int = 1,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(tableName = "app_settings")
data class AppSettingEntity(
    @PrimaryKey val key: String,
    val value: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@DatabaseView(
    viewName = "v_account_balances",
    value = """
        SELECT
            a.id AS account_id,
            a.currency_code AS currency_code,
            a.opening_balance_minor
            + COALESCE((
                SELECT SUM(
                    CASE
                        WHEN t.type = 'income' THEN t.amount_minor
                        WHEN t.type = 'expense' THEN -t.amount_minor
                        WHEN t.type = 'transfer' THEN -(t.amount_minor + t.fee_minor)
                        WHEN t.type = 'adjustment_in' THEN t.amount_minor
                        WHEN t.type = 'adjustment_out' THEN -t.amount_minor
                        ELSE 0
                    END
                )
                FROM transactions t
                WHERE t.account_id = a.id AND t.status IN ('posted', 'pending_review')
            ), 0)
            + COALESCE((
                SELECT SUM(t.counter_amount_minor)
                FROM transactions t
                WHERE t.counter_account_id = a.id AND t.type = 'transfer' AND t.status IN ('posted', 'pending_review')
            ), 0) AS current_balance_minor
        FROM accounts a
    """,
)
data class AccountBalanceView(
    @ColumnInfo(name = "account_id") val accountId: String,
    @ColumnInfo(name = "currency_code") val currencyCode: String,
    @ColumnInfo(name = "current_balance_minor") val currentBalanceMinor: Long,
)

@DatabaseView(
    viewName = "v_debt_balances",
    value = """
        SELECT
            d.id AS debt_id,
            d.kind AS kind,
            d.principal_minor
            + COALESCE((
                SELECT SUM(CASE WHEN t.debt_effect = 'principal_increase' THEN t.amount_minor ELSE 0 END)
                FROM transactions t WHERE t.debt_id = d.id AND t.status IN ('posted', 'pending_review')
            ), 0)
            - COALESCE((
                SELECT SUM(CASE WHEN t.debt_effect = 'repayment' THEN t.amount_minor ELSE 0 END)
                FROM transactions t WHERE t.debt_id = d.id AND t.status IN ('posted', 'pending_review')
            ), 0) AS remaining_minor
        FROM debts d
    """,
)
data class DebtBalanceView(
    @ColumnInfo(name = "debt_id") val debtId: String,
    val kind: String,
    @ColumnInfo(name = "remaining_minor") val remainingMinor: Long,
)

// --- Domain <-> Entity Mappers ---

fun CurrencyEntity.toDomain() = CurrencyRecord(code, symbol, name, minorUnitExponent)
fun CurrencyRecord.toEntity() = CurrencyEntity(code, symbol, name, minorUnitExponent)

fun ExchangeRateEntity.toDomain() = ExchangeRateRecord(
    baseCurrency = baseCurrency,
    quoteCurrency = quoteCurrency,
    rateMicros = rateMicros,
    effectiveDate = effectiveDate,
    source = RateSource.fromDb(source),
    updatedAt = updatedAt,
)

fun ExchangeRateRecord.toEntity() = ExchangeRateEntity(
    baseCurrency = baseCurrency,
    quoteCurrency = quoteCurrency,
    rateMicros = rateMicros,
    effectiveDate = effectiveDate,
    source = source.dbValue,
    updatedAt = updatedAt,
)

fun AccountEntity.toDomain() = AccountRecord(
    id = id,
    name = name,
    type = AccountType.fromDb(type),
    bankProvider = BankProvider.fromDb(bankProvider),
    currencyCode = currencyCode,
    openingBalanceMinor = openingBalanceMinor,
    iconName = iconName,
    colorHex = colorHex,
    lastFourDigits = lastFourDigits,
    walletCardAlias = walletCardAlias,
    includeInNetWorth = includeInNetWorth == 1,
    isArchived = isArchived == 1,
    sortOrder = sortOrder,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun AccountRecord.toEntity() = AccountEntity(
    id = id,
    name = name,
    type = type.dbValue,
    bankProvider = bankProvider.dbValue,
    currencyCode = currencyCode,
    openingBalanceMinor = openingBalanceMinor,
    iconName = iconName,
    colorHex = colorHex,
    lastFourDigits = lastFourDigits,
    walletCardAlias = walletCardAlias,
    includeInNetWorth = if (includeInNetWorth) 1 else 0,
    isArchived = if (isArchived) 1 else 0,
    sortOrder = sortOrder,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun CreditCardDetailsEntity.toDomain() = CreditCardDetailsRecord(
    accountId = accountId,
    creditLimitMinor = creditLimitMinor,
    statementDay = statementDay,
    paymentDueDay = paymentDueDay,
    gracePeriodDays = gracePeriodDays,
    aprBps = aprBps,
    minPaymentPctBps = minPaymentPctBps,
)

fun CreditCardDetailsRecord.toEntity() = CreditCardDetailsEntity(
    accountId = accountId,
    creditLimitMinor = creditLimitMinor,
    statementDay = statementDay,
    paymentDueDay = paymentDueDay,
    gracePeriodDays = gracePeriodDays,
    aprBps = aprBps,
    minPaymentPctBps = minPaymentPctBps,
)

fun CategoryEntity.toDomain() = CategoryRecord(
    id = id,
    parentId = parentId,
    name = name,
    kind = CategoryKind.fromDb(kind),
    iconName = iconName,
    colorHex = colorHex,
    isSystem = isSystem == 1,
    isArchived = isArchived == 1,
    sortOrder = sortOrder,
    createdAt = createdAt,
)

fun CategoryRecord.toEntity() = CategoryEntity(
    id = id,
    parentId = parentId,
    name = name,
    kind = kind.dbValue,
    iconName = iconName,
    colorHex = colorHex,
    isSystem = if (isSystem) 1 else 0,
    isArchived = if (isArchived) 1 else 0,
    sortOrder = sortOrder,
    createdAt = createdAt,
)

fun TagEntity.toDomain() = TagRecord(id, name, colorHex)
fun TagRecord.toEntity() = TagEntity(id, name, colorHex)

fun DebtEntity.toDomain() = DebtRecord(
    id = id,
    counterpartyName = counterpartyName,
    kind = DebtKind.fromDb(kind),
    direction = DebtDirection.fromDb(direction),
    currencyCode = currencyCode,
    principalMinor = principalMinor,
    interestRateBps = interestRateBps,
    installmentsTotal = installmentsTotal,
    monthlyPaymentMinor = monthlyPaymentMinor,
    categoryId = categoryId,
    startDate = startDate,
    dueDate = dueDate,
    status = DebtStatus.fromDb(status),
    note = note,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun DebtRecord.toEntity() = DebtEntity(
    id = id,
    counterpartyName = counterpartyName,
    kind = kind.dbValue,
    direction = direction.dbValue,
    currencyCode = currencyCode,
    principalMinor = principalMinor,
    interestRateBps = interestRateBps,
    installmentsTotal = installmentsTotal,
    monthlyPaymentMinor = monthlyPaymentMinor,
    categoryId = categoryId,
    startDate = startDate,
    dueDate = dueDate,
    status = status.dbValue,
    note = note,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun RecurringRuleEntity.toDomain() = RecurringRuleRecord(
    id = id,
    title = title,
    type = TransactionType.fromDb(type),
    accountId = accountId,
    counterAccountId = counterAccountId,
    categoryId = categoryId,
    debtId = debtId,
    amountMinor = amountMinor,
    currencyCode = currencyCode,
    frequency = RecurringFrequency.fromDb(frequency),
    intervalCount = intervalCount,
    dayOfMonth = dayOfMonth,
    startDate = startDate,
    endDate = endDate,
    nextDueDate = nextDueDate,
    remainingOccurrences = remainingOccurrences,
    autoPost = autoPost == 1,
    notifyDaysBefore = notifyDaysBefore,
    isSubscription = isSubscription == 1,
    isActive = isActive == 1,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun RecurringRuleRecord.toEntity() = RecurringRuleEntity(
    id = id,
    title = title,
    type = type.dbValue,
    accountId = accountId,
    counterAccountId = counterAccountId,
    categoryId = categoryId,
    debtId = debtId,
    amountMinor = amountMinor,
    currencyCode = currencyCode,
    frequency = frequency.dbValue,
    intervalCount = intervalCount,
    dayOfMonth = dayOfMonth,
    startDate = startDate,
    endDate = endDate,
    nextDueDate = nextDueDate,
    remainingOccurrences = remainingOccurrences,
    autoPost = if (autoPost) 1 else 0,
    notifyDaysBefore = notifyDaysBefore,
    isSubscription = if (isSubscription) 1 else 0,
    isActive = if (isActive) 1 else 0,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun ImportBatchEntity.toDomain() = ImportBatchRecord(
    id = id,
    source = ImportSource.fromDb(source),
    fileName = fileName,
    importedCount = importedCount,
    skippedCount = skippedCount,
    reconciledCount = reconciledCount,
    createdAt = createdAt,
)

fun ImportBatchRecord.toEntity() = ImportBatchEntity(
    id = id,
    source = source.dbValue,
    fileName = fileName,
    importedCount = importedCount,
    skippedCount = skippedCount,
    reconciledCount = reconciledCount,
    createdAt = createdAt,
)

fun MerchantRuleEntity.toDomain() = MerchantRuleRecord(
    id = id,
    matchPattern = matchPattern,
    matchType = MatchType.fromDb(matchType),
    normalizedMerchant = normalizedMerchant,
    categoryId = categoryId,
    accountId = accountId,
    priority = priority,
    hitCount = hitCount,
    isActive = isActive == 1,
    createdAt = createdAt,
)

fun MerchantRuleRecord.toEntity() = MerchantRuleEntity(
    id = id,
    matchPattern = matchPattern,
    matchType = matchType.dbValue,
    normalizedMerchant = normalizedMerchant,
    categoryId = categoryId,
    accountId = accountId,
    priority = priority,
    hitCount = hitCount,
    isActive = if (isActive) 1 else 0,
    createdAt = createdAt,
)

fun TransactionEntity.toDomain() = TransactionRecord(
    id = id,
    type = TransactionType.fromDb(type),
    status = TransactionStatus.fromDb(status),
    accountId = accountId,
    amountMinor = amountMinor,
    currencyCode = currencyCode,
    counterAccountId = counterAccountId,
    counterAmountMinor = counterAmountMinor,
    counterCurrencyCode = counterCurrencyCode,
    feeMinor = feeMinor,
    baseCurrencyCode = baseCurrencyCode,
    baseAmountMinor = baseAmountMinor,
    fxRateMicros = fxRateMicros,
    categoryId = categoryId,
    merchant = merchant,
    rawMerchant = rawMerchant,
    note = note,
    occurredAt = occurredAt,
    debtId = debtId,
    debtEffect = DebtEffect.fromDb(debtEffect),
    recurringRuleId = recurringRuleId,
    importBatchId = importBatchId,
    source = ImportSource.fromDb(source),
    isReconciled = isReconciled == 1,
    importHash = importHash,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun TransactionRecord.toEntity() = TransactionEntity(
    id = id,
    type = type.dbValue,
    status = status.dbValue,
    accountId = accountId,
    amountMinor = amountMinor,
    currencyCode = currencyCode,
    counterAccountId = counterAccountId,
    counterAmountMinor = counterAmountMinor,
    counterCurrencyCode = counterCurrencyCode,
    feeMinor = feeMinor,
    baseCurrencyCode = baseCurrencyCode,
    baseAmountMinor = baseAmountMinor,
    fxRateMicros = fxRateMicros,
    categoryId = categoryId,
    merchant = merchant,
    rawMerchant = rawMerchant,
    note = note,
    occurredAt = occurredAt,
    debtId = debtId,
    debtEffect = debtEffect?.dbValue,
    recurringRuleId = recurringRuleId,
    importBatchId = importBatchId,
    source = source.dbValue,
    isReconciled = if (isReconciled) 1 else 0,
    importHash = importHash,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun TransactionSplitEntity.toDomain() = TransactionSplitRecord(
    id = id,
    transactionId = transactionId,
    categoryId = categoryId,
    amountMinor = amountMinor,
    note = note,
)

fun TransactionSplitRecord.toEntity() = TransactionSplitEntity(
    id = id,
    transactionId = transactionId,
    categoryId = categoryId,
    amountMinor = amountMinor,
    note = note,
)

fun BudgetEntity.toDomain() = BudgetRecord(
    id = id,
    name = name,
    categoryId = categoryId,
    currencyCode = currencyCode,
    limitMinor = limitMinor,
    periodType = BudgetPeriodType.fromDb(periodType),
    startDate = startDate,
    endDate = endDate,
    rolloverEnabled = rolloverEnabled == 1,
    alertThresholdPct = alertThresholdPct,
    isActive = isActive == 1,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun BudgetRecord.toEntity() = BudgetEntity(
    id = id,
    name = name,
    categoryId = categoryId,
    currencyCode = currencyCode,
    limitMinor = limitMinor,
    periodType = periodType.dbValue,
    startDate = startDate,
    endDate = endDate,
    rolloverEnabled = if (rolloverEnabled) 1 else 0,
    alertThresholdPct = alertThresholdPct,
    isActive = if (isActive) 1 else 0,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun AppSettingEntity.toDomain() = AppSettingRecord(key, value, updatedAt)
fun AppSettingRecord.toEntity() = AppSettingEntity(key, value, updatedAt)
