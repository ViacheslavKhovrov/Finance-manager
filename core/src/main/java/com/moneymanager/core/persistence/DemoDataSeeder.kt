package com.moneymanager.core.persistence

import androidx.room.withTransaction
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.DebtDirection
import com.moneymanager.core.domain.DebtEffect
import com.moneymanager.core.domain.DebtKind
import com.moneymanager.core.domain.DebtStatus
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.RecurringFrequency
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.domain.TransactionType
import java.time.LocalDate

object DemoDataSeeder {
    const val ACC_KASPI_GOLD = "demo_acc_kaspi_gold"
    const val ACC_FREEDOM_SUPER = "demo_acc_freedom_super"
    const val ACC_HALYK_BLACK = "demo_acc_halyk_black"
    const val ACC_CASH_KZT = "demo_acc_cash_kzt"
    const val ACC_FREEDOM_USD = "demo_acc_freedom_usd"

    suspend fun seedDemoPortfolio(
        db: MoneyManagerDatabase,
        referenceDate: LocalDate = DateFormatting.todayUtc(),
    ) {
        SeedData.ensureSeeded(db)
        val nowIso = DateFormatting.nowUtcIso()

        db.withTransaction {
            clearUserDataInternal(db)

            val accounts = listOf(
                AccountEntity(
                    id = ACC_KASPI_GOLD,
                    name = "Kaspi Gold",
                    type = AccountType.DEBIT_CARD.dbValue,
                    bankProvider = BankProvider.KASPI.dbValue,
                    currencyCode = CurrencyCode.KZT,
                    openingBalanceMinor = 420_000_00L,
                    iconName = "credit_card",
                    colorHex = BankProvider.KASPI.brandColorHex,
                    lastFourDigits = "4821",
                    walletCardAlias = "Kaspi Gold",
                    includeInNetWorth = 1,
                    isArchived = 0,
                    sortOrder = 0,
                    createdAt = nowIso,
                    updatedAt = nowIso,
                ),
                AccountEntity(
                    id = ACC_FREEDOM_SUPER,
                    name = "Freedom SuperCard",
                    type = AccountType.DEBIT_CARD.dbValue,
                    bankProvider = BankProvider.FREEDOM.dbValue,
                    currencyCode = CurrencyCode.KZT,
                    openingBalanceMinor = 285_000_00L,
                    iconName = "credit_card",
                    colorHex = BankProvider.FREEDOM.brandColorHex,
                    lastFourDigits = "7742",
                    walletCardAlias = "Freedom SuperCard",
                    includeInNetWorth = 1,
                    isArchived = 0,
                    sortOrder = 1,
                    createdAt = nowIso,
                    updatedAt = nowIso,
                ),
                AccountEntity(
                    id = ACC_HALYK_BLACK,
                    name = "Halyk Bonus Credit",
                    type = AccountType.CREDIT_CARD.dbValue,
                    bankProvider = BankProvider.HALYK.dbValue,
                    currencyCode = CurrencyCode.KZT,
                    openingBalanceMinor = -65_000_00L,
                    iconName = "credit_score",
                    colorHex = BankProvider.HALYK.brandColorHex,
                    lastFourDigits = "9104",
                    walletCardAlias = "Halyk Black",
                    includeInNetWorth = 1,
                    isArchived = 0,
                    sortOrder = 2,
                    createdAt = nowIso,
                    updatedAt = nowIso,
                ),
                AccountEntity(
                    id = ACC_CASH_KZT,
                    name = "Cash KZT",
                    type = AccountType.CASH.dbValue,
                    bankProvider = BankProvider.NONE.dbValue,
                    currencyCode = CurrencyCode.KZT,
                    openingBalanceMinor = 48_500_00L,
                    iconName = "payments",
                    colorHex = BankProvider.NONE.brandColorHex,
                    lastFourDigits = null,
                    walletCardAlias = null,
                    includeInNetWorth = 1,
                    isArchived = 0,
                    sortOrder = 3,
                    createdAt = nowIso,
                    updatedAt = nowIso,
                ),
                AccountEntity(
                    id = ACC_FREEDOM_USD,
                    name = "Freedom Deposit USD",
                    type = AccountType.SAVINGS.dbValue,
                    bankProvider = BankProvider.FREEDOM.dbValue,
                    currencyCode = CurrencyCode.USD,
                    openingBalanceMinor = 2_450_00L,
                    iconName = "savings",
                    colorHex = BankProvider.FREEDOM.brandColorHex,
                    lastFourDigits = "3310",
                    walletCardAlias = null,
                    includeInNetWorth = 1,
                    isArchived = 0,
                    sortOrder = 4,
                    createdAt = nowIso,
                    updatedAt = nowIso,
                ),
            )
            accounts.forEach { db.accountDao().upsert(it) }

            db.accountDao().upsertCreditCardDetails(
                CreditCardDetailsEntity(
                    accountId = ACC_HALYK_BLACK,
                    creditLimitMinor = 500_000_00L,
                    statementDay = 5,
                    paymentDueDay = 25,
                    gracePeriodDays = 55,
                    aprBps = 2800,
                    minPaymentPctBps = 500,
                )
            )

            // Installment: Kaspi Red / 0-0-12 MacBook Air
            val installmentDebtId = "demo_debt_kaspi_macbook"
            val installmentStart = referenceDate.minusMonths(3)
            db.debtDao().upsert(
                DebtEntity(
                    id = installmentDebtId,
                    counterpartyName = "Kaspi 0-0-12 MacBook Air",
                    kind = DebtKind.INSTALLMENT.dbValue,
                    direction = DebtDirection.I_OWE.dbValue,
                    currencyCode = CurrencyCode.KZT,
                    principalMinor = 600_000_00L,
                    interestRateBps = 0,
                    installmentsTotal = 12,
                    monthlyPaymentMinor = 50_000_00L,
                    categoryId = SystemCategoryIds.SHOPPING,
                    startDate = DateFormatting.formatLocalDate(installmentStart),
                    dueDate = DateFormatting.formatLocalDate(installmentStart.plusMonths(12)),
                    status = DebtStatus.ACTIVE.dbValue,
                    note = "Kaspi Магазин 0-0-12",
                    createdAt = nowIso,
                    updatedAt = nowIso,
                )
            )
            db.recurringRuleDao().upsert(
                RecurringRuleEntity(
                    id = "demo_rule_kaspi_macbook",
                    title = "Kaspi 0-0-12 MacBook Air",
                    type = TransactionType.EXPENSE.dbValue,
                    accountId = ACC_KASPI_GOLD,
                    counterAccountId = null,
                    categoryId = SystemCategoryIds.SHOPPING,
                    debtId = installmentDebtId,
                    amountMinor = 50_000_00L,
                    currencyCode = CurrencyCode.KZT,
                    frequency = RecurringFrequency.MONTHLY.dbValue,
                    intervalCount = 1,
                    dayOfMonth = 15,
                    startDate = DateFormatting.formatLocalDate(installmentStart),
                    endDate = null,
                    nextDueDate = DateFormatting.formatLocalDate(referenceDate.plusDays(4)),
                    remainingOccurrences = 9,
                    autoPost = 0,
                    notifyDaysBefore = 2,
                    isSubscription = 0,
                    isActive = 1,
                    createdAt = nowIso,
                    updatedAt = nowIso,
                )
            )

            // Personal loan owed to me
            val loanDebtId = "demo_debt_friend_timur"
            db.debtDao().upsert(
                DebtEntity(
                    id = loanDebtId,
                    counterpartyName = "Timur K.",
                    kind = DebtKind.LOAN.dbValue,
                    direction = DebtDirection.OWED_TO_ME.dbValue,
                    currencyCode = CurrencyCode.KZT,
                    principalMinor = 120_000_00L,
                    interestRateBps = 0,
                    installmentsTotal = null,
                    monthlyPaymentMinor = null,
                    categoryId = null,
                    startDate = DateFormatting.formatLocalDate(referenceDate.minusDays(20)),
                    dueDate = DateFormatting.formatLocalDate(referenceDate.plusDays(30)),
                    status = DebtStatus.ACTIVE.dbValue,
                    note = "Concert tickets + hotel",
                    createdAt = nowIso,
                    updatedAt = nowIso,
                )
            )

            // Subscriptions
            val subs = listOf(
                RecurringRuleEntity(
                    id = "demo_sub_icloud",
                    title = "iCloud+ 2TB",
                    type = TransactionType.EXPENSE.dbValue,
                    accountId = ACC_FREEDOM_SUPER,
                    categoryId = SystemCategoryIds.SUBSCRIPTIONS,
                    amountMinor = 4_990_00L,
                    currencyCode = CurrencyCode.KZT,
                    frequency = RecurringFrequency.MONTHLY.dbValue,
                    intervalCount = 1,
                    dayOfMonth = 18,
                    startDate = DateFormatting.formatLocalDate(referenceDate.minusMonths(6)),
                    nextDueDate = DateFormatting.formatLocalDate(referenceDate.plusDays(3)),
                    autoPost = 0,
                    notifyDaysBefore = 1,
                    isSubscription = 1,
                    isActive = 1,
                    createdAt = nowIso,
                    updatedAt = nowIso,
                ),
                RecurringRuleEntity(
                    id = "demo_sub_youtube",
                    title = "YouTube Premium Family",
                    type = TransactionType.EXPENSE.dbValue,
                    accountId = ACC_KASPI_GOLD,
                    categoryId = SystemCategoryIds.SUBSCRIPTIONS,
                    amountMinor = 3_900_00L,
                    currencyCode = CurrencyCode.KZT,
                    frequency = RecurringFrequency.MONTHLY.dbValue,
                    intervalCount = 1,
                    dayOfMonth = 22,
                    startDate = DateFormatting.formatLocalDate(referenceDate.minusMonths(5)),
                    nextDueDate = DateFormatting.formatLocalDate(referenceDate.plusDays(7)),
                    autoPost = 0,
                    notifyDaysBefore = 1,
                    isSubscription = 1,
                    isActive = 1,
                    createdAt = nowIso,
                    updatedAt = nowIso,
                ),
                RecurringRuleEntity(
                    id = "demo_sub_beeline",
                    title = "Beeline Mobile + Home Internet",
                    type = TransactionType.EXPENSE.dbValue,
                    accountId = ACC_KASPI_GOLD,
                    categoryId = SystemCategoryIds.HOUSING,
                    amountMinor = 11_990_00L,
                    currencyCode = CurrencyCode.KZT,
                    frequency = RecurringFrequency.MONTHLY.dbValue,
                    intervalCount = 1,
                    dayOfMonth = 25,
                    startDate = DateFormatting.formatLocalDate(referenceDate.minusMonths(8)),
                    nextDueDate = DateFormatting.formatLocalDate(referenceDate.plusDays(10)),
                    autoPost = 0,
                    notifyDaysBefore = 2,
                    isSubscription = 1,
                    isActive = 1,
                    createdAt = nowIso,
                    updatedAt = nowIso,
                ),
            )
            subs.forEach { db.recurringRuleDao().upsert(it) }

            // Budgets
            val monthStart = DateFormatting.formatLocalDate(referenceDate.withDayOfMonth(1))
            val budgets = listOf(
                BudgetEntity(
                    id = "demo_budget_groceries",
                    name = "Groceries",
                    categoryId = SystemCategoryIds.GROCERIES,
                    currencyCode = CurrencyCode.KZT,
                    limitMinor = 120_000_00L,
                    periodType = "monthly",
                    startDate = monthStart,
                    endDate = null,
                    rolloverEnabled = 1,
                    alertThresholdPct = 80,
                    isActive = 1,
                    createdAt = nowIso,
                    updatedAt = nowIso,
                ),
                BudgetEntity(
                    id = "demo_budget_dining",
                    name = "Dining & Cafes",
                    categoryId = SystemCategoryIds.DINING,
                    currencyCode = CurrencyCode.KZT,
                    limitMinor = 70_000_00L,
                    periodType = "monthly",
                    startDate = monthStart,
                    endDate = null,
                    rolloverEnabled = 0,
                    alertThresholdPct = 80,
                    isActive = 1,
                    createdAt = nowIso,
                    updatedAt = nowIso,
                ),
                BudgetEntity(
                    id = "demo_budget_transport",
                    name = "Transport",
                    categoryId = SystemCategoryIds.TRANSPORT,
                    currencyCode = CurrencyCode.KZT,
                    limitMinor = 45_000_00L,
                    periodType = "monthly",
                    startDate = monthStart,
                    endDate = null,
                    rolloverEnabled = 0,
                    alertThresholdPct = 80,
                    isActive = 1,
                    createdAt = nowIso,
                    updatedAt = nowIso,
                ),
            )
            budgets.forEach { db.budgetDao().upsert(it) }

            // Transactions across current month + 3 prior months (for rich charts & +30% anomaly detection)
            val txs = buildDemoTransactions(referenceDate, installmentDebtId, nowIso)
            txs.forEach { db.transactionDao().upsert(it) }

            db.appSettingDao().upsert(
                AppSettingEntity(AppSettingKeys.ONBOARDING_COMPLETED, "true", nowIso)
            )
        }
    }

    suspend fun clearUserData(db: MoneyManagerDatabase) {
        db.withTransaction {
            clearUserDataInternal(db)
        }
    }

    private suspend fun clearUserDataInternal(db: MoneyManagerDatabase) {
        db.transactionDao().deleteAll()
        db.budgetDao().deleteAll()
        db.recurringRuleDao().deleteAll()
        db.debtDao().deleteAll()
        db.importBatchDao().deleteAll()
        db.merchantRuleDao().deleteAll()
        db.tagDao().deleteAll()
        db.accountDao().deleteAllAccounts()
    }

    private fun buildDemoTransactions(
        ref: LocalDate,
        installmentDebtId: String,
        nowIso: String,
    ): List<TransactionEntity> {
        val list = mutableListOf<TransactionEntity>()
        var idx = 1

        fun addTx(
            date: LocalDate,
            type: TransactionType,
            accountId: String,
            amountMinor: Long,
            categoryId: String?,
            merchant: String,
            note: String? = null,
            status: TransactionStatus = TransactionStatus.POSTED,
            source: ImportSource = ImportSource.MANUAL,
            debtId: String? = null,
            debtEffect: DebtEffect? = null,
        ) {
            list.add(
                TransactionEntity(
                    id = "demo_tx_${idx++}",
                    type = type.dbValue,
                    status = status.dbValue,
                    accountId = accountId,
                    amountMinor = amountMinor,
                    currencyCode = CurrencyCode.KZT,
                    baseCurrencyCode = CurrencyCode.KZT,
                    baseAmountMinor = amountMinor,
                    fxRateMicros = 1_000_000L,
                    categoryId = categoryId,
                    merchant = merchant,
                    rawMerchant = merchant,
                    note = note,
                    occurredAt = DateFormatting.middayUtcIso(date),
                    debtId = debtId,
                    debtEffect = debtEffect?.dbValue,
                    source = source.dbValue,
                    createdAt = nowIso,
                    updatedAt = nowIso,
                )
            )
        }

        // Prior 3 months baseline
        for (m in 1..3) {
            val monthBase = ref.minusMonths(m.toLong()).withDayOfMonth(1)
            addTx(monthBase.plusDays(4), TransactionType.INCOME, ACC_KASPI_GOLD, 850_000_00L, SystemCategoryIds.SALARY, "Salary", "Monthly payroll")
            addTx(monthBase.plusDays(5), TransactionType.INCOME, ACC_FREEDOM_SUPER, 18_500_00L, SystemCategoryIds.CASHBACK, "Freedom Cashback")
            addTx(monthBase.plusDays(6), TransactionType.EXPENSE, ACC_KASPI_GOLD, 42_000_00L, SystemCategoryIds.GROCERIES, "Magnum Cash & Carry")
            addTx(monthBase.plusDays(14), TransactionType.EXPENSE, ACC_KASPI_GOLD, 38_000_00L, SystemCategoryIds.GROCERIES, "Small Supermarket")
            addTx(monthBase.plusDays(8), TransactionType.EXPENSE, ACC_FREEDOM_SUPER, 14_500_00L, SystemCategoryIds.DINING, "Coffee Boom")
            addTx(monthBase.plusDays(18), TransactionType.EXPENSE, ACC_KASPI_GOLD, 21_000_00L, SystemCategoryIds.DINING, "Wolt Delivery")
            addTx(monthBase.plusDays(10), TransactionType.EXPENSE, ACC_KASPI_GOLD, 18_000_00L, SystemCategoryIds.TRANSPORT, "Yandex Go")
            addTx(monthBase.plusDays(12), TransactionType.EXPENSE, ACC_KASPI_GOLD, 45_000_00L, SystemCategoryIds.HOUSING, "Alseco Utilities")
            addTx(monthBase.plusDays(14), TransactionType.EXPENSE, ACC_KASPI_GOLD, 50_000_00L, SystemCategoryIds.SHOPPING, "Kaspi 0-0-12 MacBook Air", debtId = installmentDebtId, debtEffect = DebtEffect.REPAYMENT)
            addTx(monthBase.plusDays(19), TransactionType.EXPENSE, ACC_FREEDOM_SUPER, 8_890_00L, SystemCategoryIds.SUBSCRIPTIONS, "iCloud+ & YouTube")
        }

        // Current month transactions (including a deliberate Dining spike >30% so AI anomaly triggers!)
        val curStart = ref.withDayOfMonth(1)
        val day = { offset: Long ->
            val candidate = curStart.plusDays(offset)
            if (candidate.isAfter(ref)) ref else candidate
        }
        addTx(day(0), TransactionType.INCOME, ACC_KASPI_GOLD, 870_000_00L, SystemCategoryIds.SALARY, "Salary", "Monthly payroll")
        addTx(day(1), TransactionType.INCOME, ACC_FREEDOM_SUPER, 24_200_00L, SystemCategoryIds.CASHBACK, "Freedom Cashback")
        addTx(day(1), TransactionType.EXPENSE, ACC_KASPI_GOLD, 36_400_00L, SystemCategoryIds.GROCERIES, "Magnum", "Weekly groceries")
        addTx(day(2), TransactionType.EXPENSE, ACC_KASPI_GOLD, 28_900_00L, SystemCategoryIds.GROCERIES, "Small", "Fresh produce")
        addTx(day(3), TransactionType.EXPENSE, ACC_CASH_KZT, 16_500_00L, SystemCategoryIds.GROCERIES, "Green Bazaar")
        addTx(day(2), TransactionType.EXPENSE, ACC_FREEDOM_SUPER, 24_500_00L, SystemCategoryIds.DINING, "Coffee Boom", "Brunch with team")
        addTx(day(4), TransactionType.EXPENSE, ACC_KASPI_GOLD, 34_000_00L, SystemCategoryIds.DINING, "Wolt", "Dinner delivery")
        addTx(day(5), TransactionType.EXPENSE, ACC_HALYK_BLACK, 19_800_00L, SystemCategoryIds.DINING, "Bahandi & Cafe")
        addTx(day(3), TransactionType.EXPENSE, ACC_KASPI_GOLD, 12_400_00L, SystemCategoryIds.TRANSPORT, "Yandex Go")
        addTx(day(5), TransactionType.EXPENSE, ACC_FREEDOM_SUPER, 14_200_00L, SystemCategoryIds.TRANSPORT, "Qazaq Oil Fuel")
        addTx(day(4), TransactionType.EXPENSE, ACC_KASPI_GOLD, 46_200_00L, SystemCategoryIds.HOUSING, "Alseco Utilities")
        addTx(day(6), TransactionType.EXPENSE, ACC_KASPI_GOLD, 15_400_00L, SystemCategoryIds.HEALTH, "Europharma")
        addTx(day(7), TransactionType.EXPENSE, ACC_HALYK_BLACK, 12_000_00L, SystemCategoryIds.ENTERTAINMENT, "Kino.kz Chaplin")

        // 2 Pending review Inbox transactions (unknown merchants from auto-capture)
        addTx(
            date = ref,
            type = TransactionType.EXPENSE,
            accountId = ACC_KASPI_GOLD,
            amountMinor = 8_750_00L,
            categoryId = null,
            merchant = "IP ASEM ART STUDIO",
            note = "Captured from Kaspi push",
            status = TransactionStatus.PENDING_REVIEW,
            source = ImportSource.NOTIFICATION_CAPTURE,
        )
        addTx(
            date = ref.minusDays(1),
            type = TransactionType.EXPENSE,
            accountId = ACC_FREEDOM_SUPER,
            amountMinor = 5_200_00L,
            categoryId = null,
            merchant = "TOO ALMATY ROASTERY",
            note = "Captured from Freedom push",
            status = TransactionStatus.PENDING_REVIEW,
            source = ImportSource.NOTIFICATION_CAPTURE,
        )

        return list
    }
}
