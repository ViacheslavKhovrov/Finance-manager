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
}
