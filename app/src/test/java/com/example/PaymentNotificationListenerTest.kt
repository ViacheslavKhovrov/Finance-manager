package com.example

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.example.di.AppContainer
import com.example.notifications.NotificationCaptureMonitor
import com.example.notifications.NotificationCaptureOutcome
import com.example.notifications.PaymentNotificationListenerService
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.persistence.SystemCategoryIds
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PaymentNotificationListenerTest {

    @Test
    fun manifestExportsNotificationListenerWithBindPermission() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val component = ComponentName(context, PaymentNotificationListenerService::class.java)
        val info = context.packageManager.getServiceInfo(component, PackageManager.GET_META_DATA)
        assertTrue("NotificationListenerService must be exported=true for Android 12+ binding", info.exported)
        assertEquals(Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE, info.permission)
    }

    @Test
    fun parsesFreedomSuperAppAndFreedomBankerNotificationsAccurately() {
        // Freedom SuperApp (ffinbank.MyFreedom) with cashback & trailing balance must be EXPENSE, not INCOME!
        val superAppPush = PaymentNotificationListenerService.parseNotification(
            packageName = "ffinbank.MyFreedom",
            title = "Freedom Bank",
            body = "Покупка 1\u202F450 ₸ • MAGNUM SUPER *4821. Кешбэк +72 ₸. Баланс: 148 550 ₸",
        )
        assertNotNull(superAppPush)
        assertEquals(BankProvider.FREEDOM, superAppPush!!.bankProvider)
        assertEquals(TransactionType.EXPENSE, superAppPush.type)
        assertEquals(145_000L, superAppPush.amountMinor)
        assertEquals(CurrencyCode.KZT, superAppPush.currencyCode)
        assertEquals("4821", superAppPush.cardLastFour)
        assertEquals("MAGNUM SUPER", superAppPush.merchant)

        // Freedom Banker (kz.bankffin.app) with "тг." and "..4821"
        val bankerPush = PaymentNotificationListenerService.parseNotification(
            packageName = "kz.bankffin.app",
            title = "Freedom Banker",
            body = "Списание 3 200 тг. Yandex Go ..4821. Остаток: 142 460 тг.",
        )
        assertNotNull(bankerPush)
        assertEquals(BankProvider.FREEDOM, bankerPush!!.bankProvider)
        assertEquals(TransactionType.EXPENSE, bankerPush.type)
        assertEquals(320_000L, bankerPush.amountMinor)
        assertEquals("4821", bankerPush.cardLastFour)
        assertEquals("Yandex Go", bankerPush.merchant)

        // Prefix currency ($15.50) and comma thousands separator ($1,250.50)
        val usdPush = PaymentNotificationListenerService.parseNotification(
            packageName = "ffinbank.MyFreedom",
            title = "Freedom Bank",
            body = "Оплата $15.50 Netflix *4821",
        )
        assertNotNull(usdPush)
        assertEquals(TransactionType.EXPENSE, usdPush!!.type)
        assertEquals(15_50L, usdPush.amountMinor)
        assertEquals(CurrencyCode.USD, usdPush.currencyCode)

        // Pure cashback / top-up IS Income
        val topUpPush = PaymentNotificationListenerService.parseNotification(
            packageName = "ffinbank.MyFreedom",
            title = "Freedom Bank",
            body = "Пополнение +25 000 ₸ *4821",
        )
        assertNotNull(topUpPush)
        assertEquals(TransactionType.INCOME, topUpPush!!.type)
        assertEquals(2_500_000L, topUpPush.amountMinor)
    }

    @Test
    fun rejectsOtpDeclinedAndPromoNotifications() {
        assertNull(
            PaymentNotificationListenerService.parseNotification(
                packageName = "ffinbank.MyFreedom",
                title = "Freedom Bank",
                body = "Код подтверждения: 4821. Оплата 5 000 ₸. Никому не сообщайте код!",
            ),
        )
        assertNull(
            PaymentNotificationListenerService.parseNotification(
                packageName = "ffinbank.MyFreedom",
                title = "Freedom Bank",
                body = "Отказ: недостаточно средств для оплаты 12 000 ₸",
            ),
        )
        assertNull(
            PaymentNotificationListenerService.parseNotification(
                packageName = "kz.kaspi.mobile",
                title = "Kaspi.kz",
                body = "Получите до 1 000 000 ₸ на любые цели",
            ),
        )
    }

    @Test
    fun thirdPartyTestAppRequiresExplicitTestModeAndPersistsFreedomExpenseToRoom() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val externalTestPkg = "com.example.fake_notification_sender"
        val title = "Freedom Bank"
        val body = "Покупка 2 500 ₸ • Magnum *7788. Баланс: 97 500 ₸"

        // Ignored by default when acceptTestApps = false
        assertNull(
            PaymentNotificationListenerService.resolveBankProvider(
                packageName = externalTestPkg,
                title = title,
                body = body,
                acceptTestApps = false,
            ),
        )

        // Accepted when user turns on test mode for external apps
        val provider = PaymentNotificationListenerService.resolveBankProvider(
            packageName = externalTestPkg,
            title = title,
            body = body,
            acceptTestApps = true,
        )
        assertEquals(BankProvider.FREEDOM, provider)

        val parsed = PaymentNotificationListenerService.parseNotification(
            packageName = externalTestPkg,
            title = title,
            body = body,
            providerOverride = provider,
        )
        assertNotNull(parsed)

        // Persist end-to-end into Room and verify account balance + category classification!
        val container = AppContainer(context)
        container.initializeDatabase()
        val freedomAcc = container.accountService.createAccount(
            name = "Freedom SuperCard",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.FREEDOM,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 10_000_000L, // 100,000 ₸
            lastFourDigits = "7788",
        )

        val t1 = 1_765_000_000_000L
        val outcome1 = PaymentNotificationListenerService.persistCapturedPayment(
            container = container,
            parsed = parsed!!,
            sourcePackage = externalTestPkg,
            postTimeMs = t1,
        )
        assertEquals(NotificationCaptureOutcome.CAPTURED, outcome1)

        // Balance updated immediately: 100,000 - 2,500 = 97,500 ₸
        val balAfter1 = container.database.accountDao().getBalanceByAccountId(freedomAcc.id)!!.currentBalanceMinor
        assertEquals(9_750_000L, balAfter1)

        // Auto-classified Magnum into Groceries
        val savedTxs = container.database.transactionDao().getBatchForBackup(100, 0)
        assertEquals(1, savedTxs.size)
        assertEquals(SystemCategoryIds.GROCERIES, savedTxs.first().categoryId)
        assertEquals(TransactionType.EXPENSE.dbValue, savedTxs.first().type)

        // Rapid duplicate delivery within same minute is skipped
        val dupOutcome = PaymentNotificationListenerService.persistCapturedPayment(
            container = container,
            parsed = parsed,
            sourcePackage = externalTestPkg,
            postTimeMs = t1 + 5_000L,
        )
        assertEquals(NotificationCaptureOutcome.DUPLICATE, dupOutcome)

        // Real OS test notification posts via NotificationManager and parses cleanly via own test channel
        assertTrue(NotificationCaptureMonitor.sendRealTestNotification(context, sampleIndex = 0))
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val posted = shadowOf(nm).allNotifications
        assertTrue("Expected test notification posted to Android NotificationManager", posted.isNotEmpty())
        val extracted = PaymentNotificationListenerService.extractNotificationText(posted.last().extras)
        val ownChannelProvider = PaymentNotificationListenerService.resolveBankProvider(
            packageName = context.packageName,
            title = extracted.title,
            body = extracted.body,
            isOwnTestChannel = true,
            acceptTestApps = false,
        )
        assertEquals(BankProvider.FREEDOM, ownChannelProvider)
        val parsedOwn = PaymentNotificationListenerService.parseNotification(
            packageName = context.packageName,
            title = extracted.title,
            body = extracted.body,
            providerOverride = ownChannelProvider,
        )
        assertNotNull(parsedOwn)
        assertEquals(TransactionType.EXPENSE, parsedOwn!!.type)
        assertEquals(145_000L, parsedOwn.amountMinor)
    }

    @Test
    fun freedomCashbackNotificationIsRecordedAsIncomeInCashbackAccountAndOrderDebitsMainCard() = runTest {
        // 1. Exact Freedom SuperApp cashback notification from user screenshot:
        //    Title: "Кешбэк за покупку", Body: "+1 842 ₸ Arbuz.kz"
        val cashbackParsed = PaymentNotificationListenerService.parseNotification(
            packageName = "ffinbank.MyFreedom",
            title = "Кешбэк за покупку",
            body = "+1 842 ₸ Arbuz.kz. Доступно: 15 420 ₸",
        )
        assertNotNull(cashbackParsed)
        assertEquals(BankProvider.FREEDOM, cashbackParsed!!.bankProvider)
        assertEquals(TransactionType.INCOME, cashbackParsed.type)
        assertTrue(cashbackParsed.isCashback)
        assertEquals(184_200L, cashbackParsed.amountMinor)
        assertEquals(CurrencyCode.KZT, cashbackParsed.currencyCode)
        assertEquals("Arbuz.kz", cashbackParsed.merchant)

        // 2. Exact Freedom SuperApp order debit notification from user screenshot:
        //    Title: "Списана сумма за заказ Arbuz.kz", Body: "-7 368 ₸\nДоступно: 92 632 ₸\nСписано с SuperCard"
        val orderParsed = PaymentNotificationListenerService.parseNotification(
            packageName = "ffinbank.MyFreedom",
            title = "Списана сумма за заказ Arbuz.kz",
            body = "-7 368 ₸\nСписано с SuperCard\nДоступно: 92 632 ₸",
        )
        assertNotNull(orderParsed)
        assertEquals(TransactionType.EXPENSE, orderParsed!!.type)
        assertTrue(!orderParsed.isCashback)
        assertEquals(736_800L, orderParsed.amountMinor)
        assertEquals("Arbuz.kz", orderParsed.merchant)

        // 3. Persist both when user already has "Кэшбэк" and "Freedom Tenge" accounts
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        container.initializeDatabase()
        val cashbackAcc = container.accountService.createAccount(
            name = "Кэшбэк",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.OTHER,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 1_000_000L, // 10,000 ₸
        )
        val freedomCard = container.accountService.createAccount(
            name = "Freedom Tenge",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.FREEDOM,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 10_000_000L, // 100,000 ₸
        )

        val nowMs = 1_766_000_000_000L
        assertEquals(
            NotificationCaptureOutcome.CAPTURED,
            PaymentNotificationListenerService.persistCapturedPayment(
                container = container,
                parsed = cashbackParsed,
                sourcePackage = "ffinbank.MyFreedom",
                postTimeMs = nowMs,
            ),
        )
        assertEquals(
            NotificationCaptureOutcome.CAPTURED,
            PaymentNotificationListenerService.persistCapturedPayment(
                container = container,
                parsed = orderParsed,
                sourcePackage = "ffinbank.MyFreedom",
                postTimeMs = nowMs,
            ),
        )

        // Cashback account increased by +1,842 ₸ (10,000 -> 11,842 ₸)
        assertEquals(
            1_184_200L,
            container.database.accountDao().getBalanceByAccountId(cashbackAcc.id)!!.currentBalanceMinor,
        )
        // Freedom Tenge decreased by -7,368 ₸ (100,000 -> 92,632 ₸)
        assertEquals(
            9_263_200L,
            container.database.accountDao().getBalanceByAccountId(freedomCard.id)!!.currentBalanceMinor,
        )

        val txs = container.database.transactionDao().getBatchForBackup(50, 0)
        val cbTx = txs.first { it.accountId == cashbackAcc.id }
        assertEquals(TransactionType.INCOME.dbValue, cbTx.type)
        assertEquals(SystemCategoryIds.CASHBACK, cbTx.categoryId)
        assertEquals(184_200L, cbTx.amountMinor)

        val orderTx = txs.first { it.accountId == freedomCard.id }
        assertEquals(TransactionType.EXPENSE.dbValue, orderTx.type)
        assertEquals(SystemCategoryIds.GROCERIES, orderTx.categoryId)
        assertEquals(736_800L, orderTx.amountMinor)
    }

    @Test
    fun cashbackNotificationAutoCreatesCashbackAccountWhenNoneExists() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        container.initializeDatabase()
        val freedomCard = container.accountService.createAccount(
            name = "Freedom Tenge",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.FREEDOM,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 5_000_000L,
        )

        val cashbackParsed = PaymentNotificationListenerService.parseNotification(
            packageName = "ffinbank.MyFreedom",
            title = "Кешбэк за покупку",
            body = "+1 842 ₸",
        )!!
        assertEquals(TransactionType.INCOME, cashbackParsed.type)
        assertTrue(cashbackParsed.isCashback)

        val outcome = PaymentNotificationListenerService.persistCapturedPayment(
            container = container,
            parsed = cashbackParsed,
            sourcePackage = "ffinbank.MyFreedom",
            postTimeMs = 1_766_000_120_000L,
        )
        assertEquals(NotificationCaptureOutcome.CAPTURED, outcome)

        // Main card balance untouched
        assertEquals(
            5_000_000L,
            container.database.accountDao().getBalanceByAccountId(freedomCard.id)!!.currentBalanceMinor,
        )
        // New cashback account created with +1,842 ₸ balance
        val allAccounts = container.accountService.getAccountsWithBalances()
        val createdCashback = allAccounts.firstOrNull {
            PaymentNotificationListenerService.isCashbackAccountName(it.account.name)
        }
        assertNotNull(createdCashback)
        assertEquals(184_200L, createdCashback!!.currentBalanceMinor)
    }

    @Test
    fun googlePayAndFreedomBankPushDeduplicateAcrossMinuteBoundaryAndPreserveBackToBackTaps() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        container.initializeDatabase()
        val freedomCard = container.accountService.createAccount(
            name = "Freedom Tenge",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.FREEDOM,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 5_000_000L, // 50,000 ₸
            lastFourDigits = "4831",
        )

        // Exact Screenshot 2 pair: Google Wallet + Freedom SuperApp across a minute boundary (59s -> 02s)
        val walletPush = PaymentNotificationListenerService.parseNotification(
            packageName = "com.google.android.apps.walletnfcrel",
            title = "IP LI I.A.",
            body = "950,00 ₸ с карты Freedom World ••4831",
        )
        assertNotNull(walletPush)
        assertEquals(BankProvider.FREEDOM, walletPush!!.bankProvider)
        assertEquals(TransactionType.EXPENSE, walletPush.type)
        assertEquals(95_000L, walletPush.amountMinor)
        assertEquals("IP LI I.A", walletPush.merchant) // Must NOT be "World"!
        assertEquals("4831", walletPush.cardLastFour)
        assertTrue(walletPush.isWalletSource)

        val freedomPush = PaymentNotificationListenerService.parseNotification(
            packageName = "ffinbank.MyFreedom",
            title = "Покупка Ip li i.a.",
            body = "-950 ₸\nДоступно 47 810,47 ₸\nСписано с SuperCard **4831",
        )
        assertNotNull(freedomPush)
        assertEquals(TransactionType.EXPENSE, freedomPush!!.type)
        assertEquals(95_000L, freedomPush.amountMinor)
        assertEquals("Ip li i.a", freedomPush.merchant)
        assertTrue(!freedomPush.isWalletSource)

        val baseMs = 1_766_059_979_000L // :59s of a minute
        assertEquals(
            NotificationCaptureOutcome.CAPTURED,
            PaymentNotificationListenerService.persistCapturedPayment(
                container = container,
                parsed = walletPush,
                sourcePackage = "com.google.android.apps.walletnfcrel",
                postTimeMs = baseMs,
            ),
        )
        assertEquals(
            NotificationCaptureOutcome.DUPLICATE,
            PaymentNotificationListenerService.persistCapturedPayment(
                container = container,
                parsed = freedomPush,
                sourcePackage = "ffinbank.MyFreedom",
                postTimeMs = baseMs + 3_000L, // crosses into next minute (:02s)!
            ),
        )

        // Balance reduced ONLY ONCE by 950 ₸ (50,000 -> 49,050 ₸)
        assertEquals(
            4_905_000L,
            container.database.accountDao().getBalanceByAccountId(freedomCard.id)!!.currentBalanceMinor,
        )

        // Two genuine consecutive identical Google Pay bus rides (120 ₸) 25s apart (4 pushes -> 2 txs!)
        val tapWallet = PaymentNotificationListenerService.parseNotification(
            packageName = "com.google.android.apps.walletnfcrel",
            title = "ONAY BUS",
            body = "120,00 ₸ с карты Freedom World ••4831",
        )!!
        val tapBank = PaymentNotificationListenerService.parseNotification(
            packageName = "ffinbank.MyFreedom",
            title = "Покупка Onay",
            body = "-120 ₸\nСписано с SuperCard **4831",
        )!!

        val busT1 = baseMs + 600_000L
        assertEquals(
            NotificationCaptureOutcome.CAPTURED,
            PaymentNotificationListenerService.persistCapturedPayment(container, tapWallet, "com.google.android.apps.walletnfcrel", busT1),
        )
        assertEquals(
            NotificationCaptureOutcome.DUPLICATE,
            PaymentNotificationListenerService.persistCapturedPayment(container, tapBank, "ffinbank.MyFreedom", busT1 + 2_000L),
        )
        // Second ride 25 seconds later: Wallet + Bank pair up into a 2nd distinct transaction
        val busT2 = busT1 + 25_000L
        assertEquals(
            NotificationCaptureOutcome.CAPTURED,
            PaymentNotificationListenerService.persistCapturedPayment(container, tapWallet, "com.google.android.apps.walletnfcrel", busT2),
        )
        assertEquals(
            NotificationCaptureOutcome.DUPLICATE,
            PaymentNotificationListenerService.persistCapturedPayment(container, tapBank, "ffinbank.MyFreedom", busT2 + 2_000L),
        )

        // Total transactions = 1 (950 ₸) + 2 (120 ₸ each) = 3; balance = 50,000 - 950 - 240 = 48,810 ₸
        assertEquals(3, container.database.transactionDao().getBatchForBackup(50, 0).size)
        assertEquals(
            4_881_000L,
            container.database.accountDao().getBalanceByAccountId(freedomCard.id)!!.currentBalanceMinor,
        )
    }

    @Test
    fun orderRefundAndCashbackReversalRouteToMainCardAndCashbackAccountWithExactMath() = runTest {
        // Test all cashback reversal text phrasings
        val revVariants = listOf(
            "Возврат кешбэка" to "-27,50 ₸ Arbuz.kz",
            "Отмена кешбэка" to "27,50 ₸ Arbuz.kz",
            "Кешбэк за покупку" to "-27,50 ₸ Arbuz.kz",
            "Корректировка кешбэка" to "-27,50 ₸ Arbuz.kz",
            "Freedom Bank" to "Кешбэк отменён -27,50 ₸ Arbuz.kz",
        )
        for ((title, body) in revVariants) {
            val parsed = PaymentNotificationListenerService.parseNotification("ffinbank.MyFreedom", title, body)
            assertNotNull("Expected parsed reversal for $title / $body", parsed)
            assertEquals("Expected EXPENSE for $title / $body", TransactionType.EXPENSE, parsed!!.type)
            assertTrue("Expected isCashbackReversal for $title / $body", parsed.isCashbackReversal)
            assertTrue("Expected routesToCashbackAccount for $title / $body", parsed.routesToCashbackAccount)
            assertEquals(2_750L, parsed.amountMinor)
        }

        // Full Arbuz.kz order lifecycle:
        // 1) Order -7,368 ₸ on Freedom Tenge
        // 2) Cashback +1,842 ₸ on Freedom Кешбэк
        // 3) Order adjustment refund +110 ₸ on Freedom Tenge
        // 4) Cashback reversal -27.50 ₸ on Freedom Кешбэк
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        container.initializeDatabase()
        val freedomCard = container.accountService.createAccount(
            name = "Freedom Tenge",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.FREEDOM,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 10_000_000L, // 100,000 ₸
        )
        val cashbackAcc = container.accountService.createAccount(
            name = "Freedom Кешбэк",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.FREEDOM,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 0L,
        )

        val t0 = 1_766_100_000_000L
        val order = PaymentNotificationListenerService.parseNotification(
            "ffinbank.MyFreedom",
            "Списана сумма за заказ Arbuz.kz",
            "-7 368 ₸\nСписано с SuperCard",
        )!!
        val cashback = PaymentNotificationListenerService.parseNotification(
            "ffinbank.MyFreedom",
            "Кешбэк за покупку",
            "+1 842 ₸ Arbuz.kz",
        )!!
        val refund = PaymentNotificationListenerService.parseNotification(
            "ffinbank.MyFreedom",
            "Возврат покупки Arbuz.kz",
            "+110 ₸",
        )!!
        val cashbackRev = PaymentNotificationListenerService.parseNotification(
            "ffinbank.MyFreedom",
            "Возврат кешбэка",
            "-27,50 ₸ Arbuz.kz",
        )!!

        assertEquals(TransactionType.INCOME, refund.type)
        assertTrue(!refund.routesToCashbackAccount)

        PaymentNotificationListenerService.persistCapturedPayment(container, order, "ffinbank.MyFreedom", t0)
        PaymentNotificationListenerService.persistCapturedPayment(container, cashback, "ffinbank.MyFreedom", t0 + 1_000L)
        PaymentNotificationListenerService.persistCapturedPayment(container, refund, "ffinbank.MyFreedom", t0 + 3_600_000L)
        PaymentNotificationListenerService.persistCapturedPayment(container, cashbackRev, "ffinbank.MyFreedom", t0 + 3_601_000L)

        // Freedom Tenge: 100,000 - 7,368 + 110 = 92,742 ₸
        assertEquals(
            9_274_200L,
            container.database.accountDao().getBalanceByAccountId(freedomCard.id)!!.currentBalanceMinor,
        )
        // Freedom Кешбэк: 0 + 1,842 - 27.50 = 1,814.50 ₸ (= exact 25% of 7,258 ₸!)
        assertEquals(
            181_450L,
            container.database.accountDao().getBalanceByAccountId(cashbackAcc.id)!!.currentBalanceMinor,
        )
    }

    @Test
    fun rejectsPromoCashbackLimitsRemindersAndConvertsForeignCurrencyForKztCard() = runTest {
        // Promo cashback, limits, reminders, failed payments must be ignored
        assertNull(
            PaymentNotificationListenerService.parseNotification(
                "ffinbank.MyFreedom",
                "Freedom Bank",
                "Повышенный кешбэк до 10 000 ₸ при покупке от 50 000 ₸",
            ),
        )
        assertNull(
            PaymentNotificationListenerService.parseNotification(
                "ffinbank.MyFreedom",
                "Freedom Bank",
                "Установлен лимит на интернет-оплаты: 500 000 ₸",
            ),
        )
        assertNull(
            PaymentNotificationListenerService.parseNotification(
                "kz.kaspi.mobile",
                "Kaspi.kz",
                "Напоминание о платеже 45 000 ₸ к оплате до 25 декабря",
            ),
        )
        assertNull(
            PaymentNotificationListenerService.parseNotification(
                "ffinbank.MyFreedom",
                "Freedom Bank",
                "Платёж не прошёл: 12 000 ₸ Steam",
            ),
        )

        // Foreign currency purchase ($10 USD) on KZT-only card converts to KZT (5,000 ₸ at seeded 500 KZT/USD)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        container.initializeDatabase()
        val kztCard = container.accountService.createAccount(
            name = "Freedom Tenge",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.FREEDOM,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 2_000_000L, // 20,000 ₸
        )
        val usdPurchase = PaymentNotificationListenerService.parseNotification(
            "ffinbank.MyFreedom",
            "Freedom Bank",
            "Покупка $10.00 Steam",
        )!!
        assertEquals(CurrencyCode.USD, usdPurchase.currencyCode)
        assertEquals(1_000L, usdPurchase.amountMinor)

        assertEquals(
            NotificationCaptureOutcome.CAPTURED,
            PaymentNotificationListenerService.persistCapturedPayment(
                container = container,
                parsed = usdPurchase,
                sourcePackage = "ffinbank.MyFreedom",
                postTimeMs = 1_766_200_000_000L,
            ),
        )
        // Balance must be 20,000 - 5,000 = 15,000 ₸ (NOT 19,990 ₸!)
        assertEquals(
            1_500_000L,
            container.database.accountDao().getBalanceByAccountId(kztCard.id)!!.currentBalanceMinor,
        )
    }

    @Test
    fun inboxCategorizationClearsPendingStatusAndConvertToTransferUpdatesBothAccounts() = runTest {
        // Verify Gemini 4 Helium model option is registered and round-trips cleanly
        assertEquals(
            com.moneymanager.core.ai.GeminiModelOption.HELIUM,
            com.moneymanager.core.ai.GeminiModelOption.fromDb("gemini-4-helium"),
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        container.initializeDatabase()

        val freedom = container.accountService.createAccount(
            name = "Freedom Tenge",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.FREEDOM,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 10_000_000L, // 100,000 ₸
        )
        val kaspi = container.accountService.createAccount(
            name = "Kaspi Gold",
            type = AccountType.DEBIT_CARD,
            bankProvider = BankProvider.KASPI,
            currencyCode = CurrencyCode.KZT,
            openingBalanceMinor = 5_000_000L, // 50,000 ₸
        )

        // 1) Unknown merchant enters Inbox (PENDING_REVIEW) -> bulkAssignCategory must clear it to POSTED!
        val unknownPush = PaymentNotificationListenerService.parseNotification(
            "ffinbank.MyFreedom",
            "Покупка IP UNKNOWN SHOP",
            "-2 500 ₸",
        )!!
        PaymentNotificationListenerService.persistCapturedPayment(
            container = container,
            parsed = unknownPush,
            sourcePackage = "ffinbank.MyFreedom",
            postTimeMs = 1_766_300_000_000L,
        )
        val pendingBefore = container.database.transactionDao().getUncategorized()
        assertEquals(1, pendingBefore.size)
        assertEquals("pending_review", pendingBefore.first().status)

        container.database.transactionDao().bulkAssignCategory(
            ids = listOf(pendingBefore.first().id),
            categoryId = "cat_shopping",
            updatedAt = com.moneymanager.core.domain.DateFormatting.nowUtcIso(),
        )
        val afterCat = container.database.transactionDao().getById(pendingBefore.first().id)!!
        assertEquals("cat_shopping", afterCat.categoryId)
        assertEquals("posted", afterCat.status)
        assertEquals(0, container.database.transactionDao().getUncategorized().size)

        // 2) Inter-account transfer misclassified as EXPENSE in Inbox -> convertToTransfer updates BOTH balances!
        val misclassifiedTransfer = PaymentNotificationListenerService.parseNotification(
            "ffinbank.MyFreedom",
            "Перевод клиенту Kaspi Self",
            "-15 000 ₸",
        )!!
        PaymentNotificationListenerService.persistCapturedPayment(
            container = container,
            parsed = misclassifiedTransfer,
            sourcePackage = "ffinbank.MyFreedom",
            postTimeMs = 1_766_300_120_000L,
        )
        val pendingTransfer = container.database.transactionDao().getUncategorized().first()
        val converted = container.transactionService.convertToTransfer(
            transactionId = pendingTransfer.id,
            fromAccountId = freedom.id,
            toAccountId = kaspi.id,
            merchantName = "На Kaspi",
        )
        assertEquals(TransactionType.TRANSFER, converted.type)
        assertEquals(com.moneymanager.core.domain.TransactionStatus.POSTED, converted.status)
        assertEquals(freedom.id, converted.accountId)
        assertEquals(kaspi.id, converted.counterAccountId)
        assertNull(converted.categoryId)

        // Freedom: 100,000 - 2,500 (shop) - 15,000 (transfer) = 82,500 ₸
        assertEquals(
            8_250_000L,
            container.database.accountDao().getBalanceByAccountId(freedom.id)!!.currentBalanceMinor,
        )
        // Kaspi: 50,000 + 15,000 (transfer) = 65,000 ₸
        assertEquals(
            6_500_000L,
            container.database.accountDao().getBalanceByAccountId(kaspi.id)!!.currentBalanceMinor,
        )
    }
}
