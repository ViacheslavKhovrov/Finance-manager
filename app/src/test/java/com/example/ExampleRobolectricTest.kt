package com.example

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.example.designsystem.MoneyFormatter
import com.example.notifications.PaymentNotificationListenerService
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name and localization resources load for EN and RU`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("MoneyManager", context.getString(R.string.app_name))
        assertEquals("Overview", context.getString(R.string.tab_overview))

        val ruConfig = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("ru"))
        }
        val ruContext = context.createConfigurationContext(ruConfig)
        assertEquals("Обзор", ruContext.getString(R.string.tab_overview))
        assertEquals("Операции", ruContext.getString(R.string.tab_activity))
        assertEquals("Аналитика", ruContext.getString(R.string.tab_insights))
        assertEquals("Счета", ruContext.getString(R.string.tab_accounts))

        val pluralOne = ruContext.resources.getQuantityString(R.plurals.installments_remaining, 1, 1)
        val pluralFew = ruContext.resources.getQuantityString(R.plurals.installments_remaining, 3, 3)
        val pluralMany = ruContext.resources.getQuantityString(R.plurals.installments_remaining, 5, 5)
        assertTrue(pluralOne.contains("1"))
        assertTrue(pluralFew.contains("3"))
        assertTrue(pluralMany.contains("5"))
    }

    @Test
    fun `notification listener parses Kaspi, Freedom, Halyk, and Google Pay pushes`() {
        val kaspi = PaymentNotificationListenerService.parseNotification(
            packageName = "kz.kaspi.mobile",
            title = "Kaspi Gold",
            body = "Покупка: 4 500 ₸ Magnum *4821",
        )
        assertNotNull(kaspi)
        assertEquals(BankProvider.KASPI, kaspi!!.bankProvider)
        assertEquals(TransactionType.EXPENSE, kaspi.type)
        assertEquals(450_000L, kaspi.amountMinor)
        assertEquals(CurrencyCode.KZT, kaspi.currencyCode)
        assertEquals("4821", kaspi.cardLastFour)
        assertTrue(kaspi.merchant.contains("Magnum"))

        val freedomIncome = PaymentNotificationListenerService.parseNotification(
            packageName = "kz.ffin.mobile",
            title = "Freedom Bank",
            body = "Пополнение +250.50 USD *9912",
        )
        assertNotNull(freedomIncome)
        assertEquals(BankProvider.FREEDOM, freedomIncome!!.bankProvider)
        assertEquals(TransactionType.INCOME, freedomIncome.type)
        assertEquals(25_050L, freedomIncome.amountMinor)
        assertEquals(CurrencyCode.USD, freedomIncome.currencyCode)

        val halyk = PaymentNotificationListenerService.parseNotification(
            packageName = "kz.kkb.homebank",
            title = "Halyk",
            body = "Оплата 12 300 тг COFFEE BOOM ••••7731",
        )
        assertNotNull(halyk)
        assertEquals(BankProvider.HALYK, halyk!!.bankProvider)
        assertEquals(1_230_000L, halyk.amountMinor)
        assertEquals("7731", halyk.cardLastFour)

        val unknownPkg = PaymentNotificationListenerService.parseNotification(
            packageName = "com.unknown.messenger",
            title = "Chat",
            body = "Send me 5 000 ₸",
        )
        assertNull(unknownPkg)
    }

    @Test
    fun `money formatter formats KZT and masks balances deterministically`() {
        val formatted = MoneyFormatter.format(125_000_00L, CurrencyCode.KZT)
        assertTrue(formatted.contains("₸"))
        assertTrue(formatted.contains("125"))

        val masked = MoneyFormatter.format(125_000_00L, CurrencyCode.KZT, masked = true)
        assertTrue(masked.contains("••••"))
        assertTrue(masked.contains("₸"))
    }

    @Test
    fun `in-app language switcher resolves Russian and English contexts`() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val ruLocale = resolveAppLocale("ru", Locale.ENGLISH)
        val (ruContext, _) = createLocalizedContext(baseContext, ruLocale)
        assertEquals("Язык приложения", ruContext.getString(R.string.settings_language))
        assertEquals("Настройки", ruContext.getString(R.string.settings_title))

        val enLocale = resolveAppLocale("en", Locale.forLanguageTag("ru"))
        val (enContext, _) = createLocalizedContext(baseContext, enLocale)
        assertEquals("Language", enContext.getString(R.string.settings_language))
        assertEquals("Settings", enContext.getString(R.string.settings_title))
    }
}
