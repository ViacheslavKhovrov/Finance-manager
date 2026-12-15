package com.moneymanager.core.domain

import kotlinx.serialization.Serializable

@Serializable
enum class AccountType(val dbValue: String) {
    CASH("cash"),
    DEBIT_CARD("debit_card"),
    CREDIT_CARD("credit_card"),
    SAVINGS("savings"),
    DEPOSIT("deposit"),
    INVESTMENT("investment"),
    CRYPTO("crypto"),
    REAL_ESTATE("real_estate"),
    VEHICLE("vehicle");

    companion object {
        fun fromDb(value: String): AccountType =
            entries.firstOrNull { it.dbValue == value } ?: DEBIT_CARD

        val CRYPTO_CURRENCIES = setOf("BTC", "ETH", "USDT")
    }
}

@Serializable
data class AccountAssetMetadata(
    val accountId: String,
    val depositTermMonths: Int? = null,
    val isNonWithdrawable: Boolean = false,
    val hasLoan: Boolean = false,
    val loanRemainingMinor: Long = 0L,
    val loanTermMonths: Int? = null,
)

@Serializable
enum class ReportTimeRange(val monthsCount: Int?) {
    MONTH_1(1),
    MONTH_3(3),
    MONTH_6(6),
    YEAR_1(12),
    ALL_TIME(null),
    CUSTOM(null),
}

@Serializable
enum class ChartGranularity {
    DAYS,
    MONTHS,
    YEARS;

    companion object {
        fun forDateRange(startDate: java.time.LocalDate, endDate: java.time.LocalDate): ChartGranularity {
            val s = if (startDate.isAfter(endDate)) endDate else startDate
            val e = if (startDate.isAfter(endDate)) startDate else endDate
            val totalDays = java.time.temporal.ChronoUnit.DAYS.between(s, e) + 1L
            return when {
                totalDays <= 62L -> DAYS
                totalDays <= 731L -> MONTHS
                else -> YEARS
            }
        }
    }
}

@Serializable
enum class BankProvider(val dbValue: String, val brandColorHex: String) {
    NONE("none", "#30D158"),
    KASPI("kaspi", "#F14635"),
    FREEDOM("freedom", "#2EAB3F"),
    HALYK("halyk", "#00805F"),
    OTHER("other", "#0A84FF");

    companion object {
        fun fromDb(value: String): BankProvider =
            entries.firstOrNull { it.dbValue == value } ?: NONE
    }
}

@Serializable
enum class CategoryKind(val dbValue: String) {
    EXPENSE("expense"),
    INCOME("income");

    companion object {
        fun fromDb(value: String): CategoryKind =
            entries.firstOrNull { it.dbValue == value } ?: EXPENSE
    }
}

@Serializable
enum class DebtKind(val dbValue: String) {
    LOAN("loan"),
    INSTALLMENT("installment");

    companion object {
        fun fromDb(value: String): DebtKind =
            entries.firstOrNull { it.dbValue == value } ?: LOAN
    }
}

@Serializable
enum class DebtDirection(val dbValue: String) {
    I_OWE("i_owe"),
    OWED_TO_ME("owed_to_me");

    companion object {
        fun fromDb(value: String): DebtDirection =
            entries.firstOrNull { it.dbValue == value } ?: I_OWE
    }
}

@Serializable
enum class DebtStatus(val dbValue: String) {
    ACTIVE("active"),
    SETTLED("settled"),
    FORGIVEN("forgiven");

    companion object {
        fun fromDb(value: String): DebtStatus =
            entries.firstOrNull { it.dbValue == value } ?: ACTIVE
    }
}

@Serializable
enum class RecurringFrequency(val dbValue: String) {
    DAILY("daily"),
    WEEKLY("weekly"),
    MONTHLY("monthly"),
    YEARLY("yearly"),
    CUSTOM_DAYS("custom_days");

    companion object {
        fun fromDb(value: String): RecurringFrequency =
            entries.firstOrNull { it.dbValue == value } ?: MONTHLY
    }
}

@Serializable
enum class TransactionType(val dbValue: String) {
    EXPENSE("expense"),
    INCOME("income"),
    TRANSFER("transfer"),
    ADJUSTMENT_IN("adjustment_in"),
    ADJUSTMENT_OUT("adjustment_out");

    companion object {
        fun fromDb(value: String): TransactionType =
            entries.firstOrNull { it.dbValue == value } ?: EXPENSE
    }
}

@Serializable
enum class TransactionStatus(val dbValue: String) {
    POSTED("posted"),
    PENDING_REVIEW("pending_review"),
    SCHEDULED("scheduled");

    companion object {
        fun fromDb(value: String): TransactionStatus =
            entries.firstOrNull { it.dbValue == value } ?: POSTED
    }
}

@Serializable
enum class DebtEffect(val dbValue: String) {
    PRINCIPAL_INCREASE("principal_increase"),
    REPAYMENT("repayment"),
    INTEREST("interest");

    companion object {
        fun fromDb(value: String?): DebtEffect? =
            value?.let { v -> entries.firstOrNull { it.dbValue == v } }
    }
}

@Serializable
enum class ImportSource(val dbValue: String) {
    MANUAL("manual"),
    APPLE_PAY("apple_pay"),
    NOTIFICATION_CAPTURE("notification_capture"),
    SMS_SHORTCUT("sms_shortcut"),
    OCR("ocr"),
    RECURRING("recurring"),
    KASPI_PDF("kaspi_pdf"),
    FREEDOM_PDF("freedom_pdf"),
    FREEDOM_CSV("freedom_csv"),
    HALYK_PDF("halyk_pdf"),
    HALYK_CSV("halyk_csv"),
    GENERIC_CSV("generic_csv"),
    OFX("ofx"),
    QIF("qif"),
    JSON_BACKUP("json_backup"),
    MMBACKUP("mmbackup");

    companion object {
        fun fromDb(value: String): ImportSource =
            entries.firstOrNull { it.dbValue == value } ?: MANUAL
    }
}

@Serializable
enum class MatchType(val dbValue: String) {
    EXACT("exact"),
    PREFIX("prefix"),
    CONTAINS("contains"),
    REGEX("regex");

    companion object {
        fun fromDb(value: String): MatchType =
            entries.firstOrNull { it.dbValue == value } ?: CONTAINS
    }
}

@Serializable
enum class BudgetPeriodType(val dbValue: String) {
    WEEKLY("weekly"),
    MONTHLY("monthly"),
    CUSTOM("custom");

    companion object {
        fun fromDb(value: String): BudgetPeriodType =
            entries.firstOrNull { it.dbValue == value } ?: MONTHLY
    }
}

@Serializable
enum class RateSource(val dbValue: String) {
    MANUAL("manual"),
    NBK("nbk"),
    ECB("ecb"),
    INFERRED("inferred");

    companion object {
        fun fromDb(value: String): RateSource =
            entries.firstOrNull { it.dbValue == value } ?: MANUAL
    }
}

@Serializable
data class ExchangeRateRecord(
    val baseCurrency: String,
    val quoteCurrency: String,
    val rateMicros: Long,
    val effectiveDate: String,
    val source: RateSource = RateSource.MANUAL,
    val updatedAt: String,
)

@Serializable
data class AccountRecord(
    val id: String,
    val name: String,
    val type: AccountType,
    val bankProvider: BankProvider = BankProvider.NONE,
    val currencyCode: String,
    val openingBalanceMinor: Long = 0L,
    val iconName: String = "credit_card",
    val colorHex: String = "#0A84FF",
    val lastFourDigits: String? = null,
    val walletCardAlias: String? = null,
    val includeInNetWorth: Boolean = true,
    val isArchived: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: String,
    val updatedAt: String,
)

@Serializable
data class CreditCardDetailsRecord(
    val accountId: String,
    val creditLimitMinor: Long,
    val statementDay: Int,
    val paymentDueDay: Int,
    val gracePeriodDays: Int = 30,
    val aprBps: Int = 0,
    val minPaymentPctBps: Int = 500,
)

data class AccountWithBalance(
    val account: AccountRecord,
    val currentBalanceMinor: Long,
    val creditCardDetails: CreditCardDetailsRecord? = null,
)

@Serializable
data class CategoryRecord(
    val id: String,
    val parentId: String? = null,
    val name: String,
    val kind: CategoryKind,
    val iconName: String,
    val colorHex: String,
    val isSystem: Boolean = false,
    val isArchived: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: String,
)

@Serializable
data class TagRecord(
    val id: String,
    val name: String,
    val colorHex: String = "#8E8E93",
)

@Serializable
data class DebtRecord(
    val id: String,
    val counterpartyName: String,
    val kind: DebtKind = DebtKind.LOAN,
    val direction: DebtDirection,
    val currencyCode: String,
    val principalMinor: Long,
    val interestRateBps: Int = 0,
    val installmentsTotal: Int? = null,
    val monthlyPaymentMinor: Long? = null,
    val categoryId: String? = null,
    val startDate: String,
    val dueDate: String? = null,
    val status: DebtStatus = DebtStatus.ACTIVE,
    val note: String? = null,
    val createdAt: String,
    val updatedAt: String,
)

data class DebtWithBalance(
    val debt: DebtRecord,
    val remainingMinor: Long,
    val linkedRule: RecurringRuleRecord? = null,
)

@Serializable
data class RecurringRuleRecord(
    val id: String,
    val title: String,
    val type: TransactionType,
    val accountId: String,
    val counterAccountId: String? = null,
    val categoryId: String? = null,
    val debtId: String? = null,
    val amountMinor: Long,
    val currencyCode: String,
    val frequency: RecurringFrequency = RecurringFrequency.MONTHLY,
    val intervalCount: Int = 1,
    val dayOfMonth: Int? = null,
    val startDate: String,
    val endDate: String? = null,
    val nextDueDate: String,
    val remainingOccurrences: Int? = null,
    val autoPost: Boolean = false,
    val notifyDaysBefore: Int = 1,
    val isSubscription: Boolean = false,
    val isActive: Boolean = true,
    val createdAt: String,
    val updatedAt: String,
)

@Serializable
data class ImportBatchRecord(
    val id: String,
    val source: ImportSource,
    val fileName: String? = null,
    val importedCount: Int = 0,
    val skippedCount: Int = 0,
    val reconciledCount: Int = 0,
    val createdAt: String,
)

@Serializable
data class MerchantRuleRecord(
    val id: String,
    val matchPattern: String,
    val matchType: MatchType = MatchType.CONTAINS,
    val normalizedMerchant: String? = null,
    val categoryId: String? = null,
    val accountId: String? = null,
    val priority: Int = 100,
    val hitCount: Int = 0,
    val isActive: Boolean = true,
    val createdAt: String,
)

@Serializable
data class TransactionRecord(
    val id: String,
    val type: TransactionType,
    val status: TransactionStatus = TransactionStatus.POSTED,
    val accountId: String,
    val amountMinor: Long,
    val currencyCode: String,
    val counterAccountId: String? = null,
    val counterAmountMinor: Long? = null,
    val counterCurrencyCode: String? = null,
    val feeMinor: Long = 0L,
    val baseCurrencyCode: String,
    val baseAmountMinor: Long,
    val fxRateMicros: Long = 1_000_000L,
    val categoryId: String? = null,
    val merchant: String? = null,
    val rawMerchant: String? = null,
    val note: String? = null,
    val occurredAt: String,
    val debtId: String? = null,
    val debtEffect: DebtEffect? = null,
    val recurringRuleId: String? = null,
    val importBatchId: String? = null,
    val source: ImportSource = ImportSource.MANUAL,
    val isReconciled: Boolean = false,
    val importHash: String? = null,
    val createdAt: String,
    val updatedAt: String,
)

@Serializable
data class TransactionSplitRecord(
    val id: String,
    val transactionId: String,
    val categoryId: String,
    val amountMinor: Long,
    val note: String? = null,
)

@Serializable
data class BudgetRecord(
    val id: String,
    val name: String,
    val categoryId: String? = null,
    val currencyCode: String,
    val limitMinor: Long,
    val periodType: BudgetPeriodType = BudgetPeriodType.MONTHLY,
    val startDate: String,
    val endDate: String? = null,
    val rolloverEnabled: Boolean = false,
    val alertThresholdPct: Int = 80,
    val isActive: Boolean = true,
    val createdAt: String,
    val updatedAt: String,
)

data class BudgetProgress(
    val budget: BudgetRecord,
    val effectiveLimitMinor: Long,
    val rolloverMinor: Long,
    val spentMinor: Long,
    val remainingMinor: Long,
    val spentPct: Int,
    val pacePct: Int,
    val isWarning: Boolean,
    val isExceeded: Boolean,
    val periodKey: String,
)

@Serializable
data class AppSettingRecord(
    val key: String,
    val value: String,
    val updatedAt: String,
)

object AppSettingKeys {
    const val BASE_CURRENCY = "base_currency"
    const val FIRST_DAY_OF_MONTH = "first_day_of_month"
    const val FX_AUTO_REFRESH = "fx_auto_refresh"
    const val LAST_FX_SYNC_AT = "last_fx_sync_at"
    const val BIOMETRIC_LOCK = "biometric_lock"
    const val AI_MODE = "ai_mode"
    const val AI_GEMINI_MODEL = "ai_gemini_model"
    const val AI_GEMINI_EFFORT = "ai_gemini_effort"
    const val AI_CLOUD_PROVIDER = "ai_cloud_provider"
    const val AI_CLOUD_ENDPOINT = "ai_cloud_endpoint"
    const val AI_CLOUD_MODEL = "ai_cloud_model"
    const val ONBOARDING_COMPLETED = "onboarding_completed"
    const val NOTIFICATION_CAPTURE_ENABLED = "notification_capture_enabled"
    const val NOTIFICATION_ACCEPT_TEST_APPS = "notification_accept_test_apps"
    const val BUDGET_ALERTS_ENABLED = "budget_alerts_enabled"
    const val BILL_ALERTS_ENABLED = "bill_alerts_enabled"
    const val MASK_AMOUNTS = "mask_amounts"
    const val APP_LANGUAGE = "app_language"
    const val THEME_MODE = "theme_mode"
    const val ACCOUNT_ASSET_METADATA_JSON = "account_asset_metadata_json"
    const val AI_CHAT_SESSIONS_JSON = "ai_chat_sessions_json"
    const val SAVED_AI_REPORTS_JSON = "saved_ai_reports_json"
}
