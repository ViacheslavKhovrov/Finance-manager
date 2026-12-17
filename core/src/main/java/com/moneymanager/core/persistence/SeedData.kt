package com.moneymanager.core.persistence

import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.RateSource

object SystemCategoryIds {
    const val GROCERIES = "cat_groceries"
    const val DINING = "cat_dining"
    const val TRANSPORT = "cat_transport"
    const val HOUSING = "cat_housing"
    const val SHOPPING = "cat_shopping"
    const val HEALTH = "cat_health"
    const val ENTERTAINMENT = "cat_entertainment"
    const val SUBSCRIPTIONS = "cat_subscriptions"
    const val TRAVEL = "cat_travel"
    const val EDUCATION = "cat_education"
    const val PERSONAL_CARE = "cat_personal_care"
    const val OTHER_EXPENSE = "cat_other_expense"

    const val SALARY = "cat_salary"
    const val FREELANCE = "cat_freelance"
    const val CASHBACK = "cat_cashback"
    const val INVESTMENTS = "cat_investments"
    const val OTHER_INCOME = "cat_other_income"

    val INCOME_IDS: Set<String> = setOf(
        SALARY,
        FREELANCE,
        CASHBACK,
        INVESTMENTS,
        OTHER_INCOME,
    )
}

object SeedData {
    fun systemCategories(nowIso: String = DateFormatting.nowUtcIso()): List<CategoryEntity> = listOf(
        // 12 Expense categories
        CategoryEntity(SystemCategoryIds.GROCERIES, null, "Groceries", "expense", "shopping_cart", "#34C759", 1, 0, 1, nowIso),
        CategoryEntity(SystemCategoryIds.DINING, null, "Dining & Cafes", "expense", "restaurant", "#FF9500", 1, 0, 2, nowIso),
        CategoryEntity(SystemCategoryIds.TRANSPORT, null, "Transport", "expense", "directions_car", "#0A84FF", 1, 0, 3, nowIso),
        CategoryEntity(SystemCategoryIds.HOUSING, null, "Housing & Utilities", "expense", "home", "#5856D6", 1, 0, 4, nowIso),
        CategoryEntity(SystemCategoryIds.SHOPPING, null, "Shopping", "expense", "shopping_bag", "#FF2D55", 1, 0, 5, nowIso),
        CategoryEntity(SystemCategoryIds.HEALTH, null, "Health & Pharmacy", "expense", "medical_services", "#FF3B30", 1, 0, 6, nowIso),
        CategoryEntity(SystemCategoryIds.ENTERTAINMENT, null, "Entertainment", "expense", "movie", "#AF52DE", 1, 0, 7, nowIso),
        CategoryEntity(SystemCategoryIds.SUBSCRIPTIONS, null, "Subscriptions", "expense", "autorenew", "#5AC8FA", 1, 0, 8, nowIso),
        CategoryEntity(SystemCategoryIds.TRAVEL, null, "Travel", "expense", "flight", "#00C7BE", 1, 0, 9, nowIso),
        CategoryEntity(SystemCategoryIds.EDUCATION, null, "Education", "expense", "school", "#FFCC00", 1, 0, 10, nowIso),
        CategoryEntity(SystemCategoryIds.PERSONAL_CARE, null, "Personal Care", "expense", "spa", "#FF6482", 1, 0, 11, nowIso),
        CategoryEntity(SystemCategoryIds.OTHER_EXPENSE, null, "Other Expense", "expense", "category", "#8E8E93", 1, 0, 12, nowIso),

        // 5 Income categories
        CategoryEntity(SystemCategoryIds.SALARY, null, "Salary", "income", "payments", "#30D158", 1, 0, 1, nowIso),
        CategoryEntity(SystemCategoryIds.FREELANCE, null, "Freelance & Side Income", "income", "work", "#32ADE6", 1, 0, 2, nowIso),
        CategoryEntity(SystemCategoryIds.CASHBACK, null, "Cashback", "income", "redeem", "#FFD60A", 1, 0, 3, nowIso),
        CategoryEntity(SystemCategoryIds.INVESTMENTS, null, "Investments & Interest", "income", "trending_up", "#64D2FF", 1, 0, 4, nowIso),
        CategoryEntity(SystemCategoryIds.OTHER_INCOME, null, "Other Income", "income", "account_balance_wallet", "#8E8E93", 1, 0, 5, nowIso),
    )

    fun defaultExchangeRates(
        effectiveDate: String = DateFormatting.formatLocalDate(DateFormatting.todayUtc()),
        nowIso: String = DateFormatting.nowUtcIso(),
    ): List<ExchangeRateEntity> = listOf(
        // Baseline NBK-like KZT rates (1 base = rateMicros / 1_000_000 quote)
        ExchangeRateEntity(CurrencyCode.USD, CurrencyCode.KZT, 500_000_000L, effectiveDate, RateSource.MANUAL.dbValue, nowIso),
        ExchangeRateEntity(CurrencyCode.EUR, CurrencyCode.KZT, 540_000_000L, effectiveDate, RateSource.MANUAL.dbValue, nowIso),
        ExchangeRateEntity(CurrencyCode.RUB, CurrencyCode.KZT, 5_400_000L, effectiveDate, RateSource.MANUAL.dbValue, nowIso),
        ExchangeRateEntity(CurrencyCode.TRY, CurrencyCode.KZT, 14_500_000L, effectiveDate, RateSource.MANUAL.dbValue, nowIso),
        ExchangeRateEntity(CurrencyCode.AED, CurrencyCode.KZT, 136_100_000L, effectiveDate, RateSource.MANUAL.dbValue, nowIso),
        ExchangeRateEntity(CurrencyCode.CNY, CurrencyCode.KZT, 69_000_000L, effectiveDate, RateSource.MANUAL.dbValue, nowIso),
        ExchangeRateEntity(CurrencyCode.GBP, CurrencyCode.KZT, 635_000_000L, effectiveDate, RateSource.MANUAL.dbValue, nowIso),
        ExchangeRateEntity(CurrencyCode.JPY, CurrencyCode.KZT, 3_300_000L, effectiveDate, RateSource.MANUAL.dbValue, nowIso),
        ExchangeRateEntity(CurrencyCode.THB, CurrencyCode.KZT, 14_800_000L, effectiveDate, RateSource.MANUAL.dbValue, nowIso),
        // Baseline crypto USD pairs (triangulated against USD -> base currency)
        ExchangeRateEntity(CurrencyCode.USDT, CurrencyCode.USD, 1_000_000L, effectiveDate, RateSource.MANUAL.dbValue, nowIso),
        ExchangeRateEntity(CurrencyCode.BTC, CurrencyCode.USD, 95_000_000_000L, effectiveDate, RateSource.MANUAL.dbValue, nowIso),
        ExchangeRateEntity(CurrencyCode.ETH, CurrencyCode.USD, 3_200_000_000L, effectiveDate, RateSource.MANUAL.dbValue, nowIso),
    )

    fun defaultSettings(nowIso: String = DateFormatting.nowUtcIso()): List<AppSettingEntity> = listOf(
        AppSettingEntity(AppSettingKeys.BASE_CURRENCY, CurrencyCode.KZT, nowIso),
        AppSettingEntity(AppSettingKeys.FIRST_DAY_OF_MONTH, "1", nowIso),
        AppSettingEntity(AppSettingKeys.FX_AUTO_REFRESH, "true", nowIso),
        AppSettingEntity(AppSettingKeys.BIOMETRIC_LOCK, "false", nowIso),
        AppSettingEntity(AppSettingKeys.AI_MODE, "builtin_gemini", nowIso),
        AppSettingEntity(AppSettingKeys.AI_GEMINI_MODEL, "gemini-4-hydrogen", nowIso),
        AppSettingEntity(AppSettingKeys.AI_GEMINI_EFFORT, "low", nowIso),
        AppSettingEntity(AppSettingKeys.ONBOARDING_COMPLETED, "false", nowIso),
        AppSettingEntity(AppSettingKeys.NOTIFICATION_CAPTURE_ENABLED, "false", nowIso),
        AppSettingEntity(AppSettingKeys.BUDGET_ALERTS_ENABLED, "true", nowIso),
        AppSettingEntity(AppSettingKeys.BILL_ALERTS_ENABLED, "true", nowIso),
        AppSettingEntity(AppSettingKeys.MASK_AMOUNTS, "false", nowIso),
    )

    suspend fun ensureSeeded(db: MoneyManagerDatabase) {
        val nowIso = DateFormatting.nowUtcIso()
        val allCurrencies = CurrencyCode.defaultCurrencies + CurrencyCode.extraKnownCurrencies
        db.currencyDao().upsertAll(allCurrencies.map { it.toEntity() })
        if (db.categoryDao().getAll().isEmpty()) {
            db.categoryDao().upsertAll(systemCategories(nowIso))
        }
        val existingPairs = db.exchangeRateDao().getAll()
            .map { it.baseCurrency.uppercase() to it.quoteCurrency.uppercase() }
            .toSet()
        val missingRates = defaultExchangeRates(nowIso = nowIso).filter { rate ->
            val pair = rate.baseCurrency.uppercase() to rate.quoteCurrency.uppercase()
            val reversePair = rate.quoteCurrency.uppercase() to rate.baseCurrency.uppercase()
            pair !in existingPairs && reversePair !in existingPairs
        }
        if (missingRates.isNotEmpty()) {
            db.exchangeRateDao().upsertAll(missingRates)
        }
        val existingKeys = db.appSettingDao().getAll().map { it.key }.toSet()
        val missingSettings = defaultSettings(nowIso).filter { it.key !in existingKeys }
        if (missingSettings.isNotEmpty()) {
            db.appSettingDao().upsertAll(missingSettings)
        }
    }
}
