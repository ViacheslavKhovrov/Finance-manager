package com.example.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.MoneyManagerApplication
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.services.CreateTransactionRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

data class CapturedPaymentNotification(
    val bankProvider: BankProvider,
    val type: TransactionType,
    val amountMinor: Long,
    val currencyCode: String,
    val merchant: String,
    val cardLastFour: String?,
)

/**
 * Optional, user-enabled local notification listener capturing payment pushes from
 * Kaspi, Freedom Bank, Halyk Bank, and Google Pay strictly on-device.
 * Unknown merchants are saved as `pending_review` (Inbox) while immediately updating account balance!
 */
class PaymentNotificationListenerService : NotificationListenerService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        val bankProvider = supportedPackages[pkg] ?: return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (text.isBlank()) return

        val parsed = parseNotification(pkg, title, text) ?: return
        val app = application as? MoneyManagerApplication ?: return
        val container = app.container

        serviceScope.launch {
            val enabled = container.getSetting(AppSettingKeys.NOTIFICATION_CAPTURE_ENABLED)
                ?.toBooleanStrictOrNull() ?: false
            if (!enabled) return@launch

            val accounts = container.accountService.getAccountsWithBalances()
            if (accounts.isEmpty()) return@launch

            val matchedAccount = accounts.firstOrNull { acc ->
                parsed.cardLastFour != null && acc.account.lastFourDigits == parsed.cardLastFour
            } ?: accounts.firstOrNull { acc ->
                bankProvider != BankProvider.OTHER && acc.account.bankProvider == bankProvider &&
                    acc.account.currencyCode == parsed.currencyCode
            } ?: accounts.firstOrNull { acc ->
                acc.account.currencyCode == parsed.currencyCode
            } ?: accounts.first()

            val classification = container.ruleEngine.classify(parsed.merchant)
            val status = if (classification.categoryId != null) {
                TransactionStatus.POSTED
            } else {
                TransactionStatus.PENDING_REVIEW
            }

            val importHash = container.deduplicator.computeImportHash(
                accountId = matchedAccount.account.id,
                occurredDateIso = DateFormatting.nowUtcIso(),
                amountMinor = parsed.amountMinor,
                currencyCode = parsed.currencyCode,
                rawMerchant = parsed.merchant,
            )
            if (container.database.transactionDao().getByImportHash(importHash) != null) {
                return@launch
            }

            container.transactionService.createTransaction(
                CreateTransactionRequest(
                    type = parsed.type,
                    accountId = matchedAccount.account.id,
                    amountMinor = parsed.amountMinor,
                    currencyCode = parsed.currencyCode,
                    categoryId = classification.categoryId,
                    merchant = classification.normalizedMerchant ?: parsed.merchant,
                    rawMerchant = parsed.merchant,
                    note = "Auto-captured from notification",
                    status = status,
                    source = ImportSource.NOTIFICATION_CAPTURE,
                    importHash = importHash,
                )
            )
            container.refreshWidgetSnapshot()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    companion object {
        val supportedPackages: Map<String, BankProvider> = mapOf(
            "kz.kaspi.mobile" to BankProvider.KASPI,
            "kz.ffin.mobile" to BankProvider.FREEDOM,
            "kz.freedom.superapp" to BankProvider.FREEDOM,
            "kz.kkb.homebank" to BankProvider.HALYK,
            "com.google.android.apps.walletnfcrel" to BankProvider.OTHER,
        )

        private val amountRegex = Regex("""([+\-−]?)\s*([\d\s\u00A0]+(?:[.,]\d{1,2})?)\s*(₸|KZT|тг|USD|\$|EUR|€|RUB|₽)""", RegexOption.IGNORE_CASE)
        private val cardLast4Regex = Regex("""(?:\*{1,4}|•{2,4})\s*(\d{4})""")

        fun parseNotification(
            packageName: String,
            title: String,
            body: String,
        ): CapturedPaymentNotification? {
            val provider = supportedPackages[packageName] ?: return null
            val combined = "$title $body".trim()
            val match = amountRegex.find(combined) ?: return null
            val sign = match.groupValues[1]
            val amountStr = match.groupValues[2]
            val curToken = match.groupValues[3]

            val currency = when (curToken.uppercase()) {
                "USD", "$" -> CurrencyCode.USD
                "EUR", "€" -> CurrencyCode.EUR
                "RUB", "₽" -> CurrencyCode.RUB
                else -> CurrencyCode.KZT
            }
            val amountMinor = MoneyFormatting.parseMajorToMinor(amountStr, CurrencyCode.exponentFor(currency))
            if (amountMinor == null || amountMinor <= 0L) return null

            val lower = combined.lowercase()
            val isIncome = sign == "+" ||
                lower.contains("пополнение") ||
                lower.contains("зачисление") ||
                lower.contains("получено") ||
                lower.contains("cashback")

            val card4 = cardLast4Regex.find(combined)?.groupValues?.get(1)
            val cleanedMerchant = body
                .replace(amountRegex, "")
                .replace(cardLast4Regex, "")
                .replace(Regex("""(?i)\b(покупка|оплата|списание|пополнение|kaspi gold|freedom|halyk)\b"""), "")
                .replace(Regex("[:\\-•]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .ifBlank { title.ifBlank { "Card Payment" } }

            return CapturedPaymentNotification(
                bankProvider = provider,
                type = if (isIncome) TransactionType.INCOME else TransactionType.EXPENSE,
                amountMinor = amountMinor,
                currencyCode = currency,
                merchant = cleanedMerchant,
                cardLastFour = card4,
            )
        }
    }
}
