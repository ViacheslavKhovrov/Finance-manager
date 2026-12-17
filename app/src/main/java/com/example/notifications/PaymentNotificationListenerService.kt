package com.example.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.MoneyManagerApplication
import com.example.R
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.services.CreateTransactionRequest
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.persistence.SystemCategoryIds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant

data class CapturedPaymentNotification(
    val bankProvider: BankProvider,
    val type: TransactionType,
    val amountMinor: Long,
    val currencyCode: String,
    val merchant: String,
    val cardLastFour: String?,
    val isCashback: Boolean = false,
)

enum class NotificationCaptureOutcome {
    CAPTURED,
    DUPLICATE,
    DISABLED_IN_APP,
    NO_ACCOUNTS,
    UNRECOGNIZED_FORMAT,
}

data class NotificationCaptureEvent(
    val timestampIso: String,
    val packageName: String,
    val outcome: NotificationCaptureOutcome,
    val summary: String,
)

/**
 * In-memory live diagnostics and real OS test notification helper for payment capture.
 * Never persists private notification content to disk.
 */
object NotificationCaptureMonitor {
    const val TEST_NOTIFICATION_CHANNEL_ID = "payment_capture_test_channel"
    private const val TEST_NOTIFICATION_ID_BASE = 7400

    private val _isServiceConnected = MutableStateFlow(false)
    val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

    private val _lastEvent = MutableStateFlow<NotificationCaptureEvent?>(null)
    val lastEvent: StateFlow<NotificationCaptureEvent?> = _lastEvent.asStateFlow()

    internal fun setConnected(connected: Boolean) {
        _isServiceConnected.value = connected
    }

    internal fun recordEvent(
        packageName: String,
        outcome: NotificationCaptureOutcome,
        summary: String,
    ) {
        _lastEvent.value = NotificationCaptureEvent(
            timestampIso = DateFormatting.nowUtcIso(),
            packageName = packageName,
            outcome = outcome,
            summary = summary,
        )
    }

    fun isSystemAccessGranted(context: Context): Boolean {
        return runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        }.getOrDefault(false)
    }

    fun requestRebindIfPermitted(context: Context) {
        if (!isSystemAccessGranted(context)) return
        runCatching {
            NotificationListenerService.requestRebind(
                ComponentName(context, PaymentNotificationListenerService::class.java),
            )
        }
    }

    data class SampleBankNotification(
        val title: String,
        val body: String,
    )

    val freedomBankSamples: List<SampleBankNotification> = listOf(
        SampleBankNotification(
            title = "Freedom Bank",
            body = "Покупка 1 450 ₸ • MAGNUM SUPER *4821. Кешбэк +72 ₸. Баланс: 148 550 ₸",
        ),
        SampleBankNotification(
            title = "Freedom SuperApp",
            body = "Оплата 2 890 ₸ Coffee Boom • карта ..4821. Доступно: 145 660 ₸",
        ),
        SampleBankNotification(
            title = "Freedom Bank",
            body = "Списание 3 200 тг. Yandex Go *4821. Остаток: 142 460 ₸",
        ),
        SampleBankNotification(
            title = "Кешбэк за покупку",
            body = "+1 842 ₸ Arbuz.kz. Доступно: 15 420 ₸",
        ),
    )

    /**
     * Posts a REAL Android OS notification via NotificationManager so it flows through
     * the live system NotificationListenerService pipeline end-to-end.
     */
    fun sendRealTestNotification(context: Context, sampleIndex: Int): Boolean {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                TEST_NOTIFICATION_CHANNEL_ID,
                context.getString(R.string.settings_notif_test_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.settings_notif_test_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }

        val sample = freedomBankSamples[sampleIndex.mod(freedomBankSamples.size)]
        val notification = NotificationCompat.Builder(context, TEST_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(sample.title)
            .setContentText(sample.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(sample.body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        return runCatching {
            val id = TEST_NOTIFICATION_ID_BASE + (System.currentTimeMillis() % 1000L).toInt()
            manager.notify(id, notification)
            true
        }.getOrDefault(false)
    }
}

/**
 * Optional, user-enabled local notification listener capturing payment pushes from
 * Freedom Bank (SuperApp & Banker), Kaspi, Halyk Bank, and Google Wallet strictly on-device.
 * Unknown merchants are saved as `pending_review` (Inbox) while immediately updating account balance.
 */
class PaymentNotificationListenerService : NotificationListenerService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        NotificationCaptureMonitor.setConnected(true)
        Log.i(TAG, "PaymentNotificationListenerService connected")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        NotificationCaptureMonitor.setConnected(false)
        Log.i(TAG, "PaymentNotificationListenerService disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        val notification = sbn.notification ?: return
        val extras = notification.extras ?: return

        val isOwnTestChannel = pkg == packageName &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            notification.channelId == NotificationCaptureMonitor.TEST_NOTIFICATION_CHANNEL_ID

        // Never inspect our own normal notifications (budget/bill alerts)
        if (pkg == packageName && !isOwnTestChannel) return

        val extracted = extractNotificationText(extras)
        if (extracted.title.isBlank() && extracted.body.isBlank()) return

        val app = application as? MoneyManagerApplication ?: return
        val container = app.container
        val postTimeMs = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()

        serviceScope.launch {
            runCatching {
                container.initializeDatabase()
                val acceptTestApps = container.getSetting(AppSettingKeys.NOTIFICATION_ACCEPT_TEST_APPS)
                    ?.toBooleanStrictOrNull() ?: false

                val provider = resolveBankProvider(
                    packageName = pkg,
                    title = extracted.title,
                    body = extracted.body,
                    isOwnTestChannel = isOwnTestChannel,
                    acceptTestApps = acceptTestApps,
                ) ?: return@launch

                val enabled = container.getSetting(AppSettingKeys.NOTIFICATION_CAPTURE_ENABLED)
                    ?.toBooleanStrictOrNull() ?: false
                if (!enabled) {
                    NotificationCaptureMonitor.recordEvent(
                        packageName = pkg,
                        outcome = NotificationCaptureOutcome.DISABLED_IN_APP,
                        summary = "${provider.name}: capture switch is OFF in app",
                    )
                    return@launch
                }

                val parsed = parseNotification(
                    packageName = pkg,
                    title = extracted.title,
                    body = extracted.body,
                    providerOverride = provider,
                )
                if (parsed == null) {
                    NotificationCaptureMonitor.recordEvent(
                        packageName = pkg,
                        outcome = NotificationCaptureOutcome.UNRECOGNIZED_FORMAT,
                        summary = "${provider.name}: ignored (no payment amount)",
                    )
                    return@launch
                }

                val outcome = persistCapturedPayment(container, parsed, pkg, postTimeMs)
                Log.i(TAG, "Processed notification from $pkg -> $outcome")
            }.onFailure { err ->
                Log.e(TAG, "Failed handling notification from $pkg", err)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        NotificationCaptureMonitor.setConnected(false)
        serviceScope.cancel()
    }

    companion object {
        private const val TAG = "PaymentNotifListener"

        val supportedPackages: Map<String, BankProvider> = mapOf(
            // Kaspi.kz
            "kz.kaspi.mobile" to BankProvider.KASPI,
            // Freedom Bank (Freedom SuperApp + Freedom Banker + variants)
            "ffinbank.MyFreedom" to BankProvider.FREEDOM,
            "kz.bankffin.app" to BankProvider.FREEDOM,
            "kz.ffin.app.superapp" to BankProvider.FREEDOM,
            "kz.ffin.banker" to BankProvider.FREEDOM,
            "kz.ffin.mobile" to BankProvider.FREEDOM,
            "kz.freedom.superapp" to BankProvider.FREEDOM,
            "kz.ffin.bank" to BankProvider.FREEDOM,
            // Halyk Bank
            "kz.kkb.homebank" to BankProvider.HALYK,
            "kz.halykbank.homebank" to BankProvider.HALYK,
            "kz.homebank" to BankProvider.HALYK,
            // Other Kazakhstan banks & wallets
            "kz.forte.app.android" to BankProvider.OTHER,
            "kz.bcc.starbanking" to BankProvider.OTHER,
            "kz.jysanbank.mobile" to BankProvider.OTHER,
            "kz.bereke.mobile" to BankProvider.OTHER,
            "kz.bankrbk.mobile" to BankProvider.OTHER,
            "kz.simply.mobile" to BankProvider.OTHER,
            "com.google.android.apps.walletnfcrel" to BankProvider.OTHER,
            "com.samsung.android.spay" to BankProvider.OTHER,
        )

        private val blockedNotificationRegex = Regex(
            """(?iu)(код подтверждения|код безопасности|никому не сообщайте|ваш код|одноразовый пароль|verification code|one-time|\botp\b|отказ|отклонено|недостаточно средств|declined|insufficient funds|одобрен кредит|получите до|рассрочка до|выиграйте|участвуйте)""",
        )

        private val trailingBalanceClauseRegex = Regex(
            """(?ius)(?:[.;,\n•|]\s*|\s+)(баланс|остаток|доступно|balance|available)(?:$|[^\p{L}]).*$""",
        )

        private val trailingCashbackClauseRegex = Regex(
            """(?ius)[.;,\n•|]\s*(кешб[эе]к|кэшб[эе]к|бонус|cashback)(?:$|[^\p{L}]).*$""",
        )

        private val cashbackKeywordRegex = Regex(
            """(?iu)(кешб[эе]к|кэшб[эе]к|cashback|бонус(?:ы|ов)?(?:\s+за\s+покупк|\s+начислен)?|начислен[оа]?\s+бонус)""",
        )

        private val cashbackReversalRegex = Regex(
            """(?iu)(списан[оаие]*\s+(?:кешб[эе]к|кэшб[эе]к|бонус|cashback)|отмен[аы]\s+(?:кешб[эе]к|кэшб[эе]к|бонус|cashback)|оплата\s+бонус)""",
        )

        private val cashbackAccountNameRegex = Regex(
            """(?iu)(кешб[эе]к|кэшб[эе]к|cashback|бонус|bonus|freedom\s*валют|фридом\s*валют)""",
        )

        private val suffixAmountRegex = Regex(
            """(?iu)([+\-−]?)\s*(\d[\d\s\u00A0\u202F\u2009,.]*\d|\d)\s*(₸|KZT|тг\.?|тенге|USD|\$|EUR|€|RUB|₽|руб\.?|GBP|£|CNY|¥|TRY|₺|AED)""",
        )

        private val prefixAmountRegex = Regex(
            """(?iu)([+\-−]?)\s*(₸|KZT|\$|USD|€|EUR|₽|RUB|£|GBP)\s*(\d[\d\s\u00A0\u202F\u2009,.]*\d|\d)""",
        )

        private val cardLast4Regex = Regex("""(?:\*{1,4}|•{2,4}|\.{2,4}|№)\s*(\d{4})""")

        private val expenseVerbRegex = Regex(
            """(?iu)(покупк|оплат|списан|плат[её]ж|сняти|перевод на|исходящ|purchase|payment|paid|spent|debited|withdraw)""",
        )

        private val incomeVerbRegex = Regex(
            """(?iu)(пополнен|зачислен|получен|входящ|возврат|начислен|кешб[эе]к|кэшб[эе]к|cashback|refund|received|credited|deposit)""",
        )

        private val paymentSignalRegex = Regex(
            """(?iu)(freedom|фридом|kaspi|каспи|halyk|халык|google pay|wallet|покупк|оплат|списан|пополнен|зачислен|кешб[эе]к|кэшб[эе]к|cashback|бонус|purchase|payment|paid|spent|debited)""",
        )

        internal fun isCashbackAccountName(name: String): Boolean =
            cashbackAccountNameRegex.containsMatchIn(name)

        internal data class ExtractedNotificationText(
            val title: String,
            val body: String,
        )

        internal fun extractNotificationText(extras: android.os.Bundle): ExtractedNotificationText {
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
            val regularText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
            val linesText = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.mapNotNull { it?.toString()?.trim()?.takeIf { line -> line.isNotEmpty() } }
                ?.joinToString(" ")
                .orEmpty()

            val primaryBody = when {
                bigText.isNotBlank() -> bigText
                regularText.isNotBlank() -> regularText
                linesText.isNotBlank() -> linesText
                else -> subText
            }
            return ExtractedNotificationText(title = title, body = primaryBody)
        }

        fun resolveBankProvider(
            packageName: String,
            title: String,
            body: String,
            isOwnTestChannel: Boolean = false,
            acceptTestApps: Boolean = false,
        ): BankProvider? {
            supportedPackages[packageName]?.let { return it }

            val pkgLower = packageName.lowercase()
            when {
                pkgLower.contains("ffin") || pkgLower.contains("myfreedom") || pkgLower.contains("freedombank") || pkgLower.contains("freedom.superapp") ->
                    return BankProvider.FREEDOM
                pkgLower.contains("kaspi") ->
                    return BankProvider.KASPI
                pkgLower.contains("homebank") || pkgLower.contains("halyk") ->
                    return BankProvider.HALYK
                pkgLower.contains("kz.forte") || pkgLower.contains("fortebank") ||
                    pkgLower.contains("starbanking") || pkgLower.contains("kz.bcc") ||
                    pkgLower.contains("jysan") || pkgLower.contains("jusan") || pkgLower.contains("alataucity") ->
                    return BankProvider.OTHER
            }

            if (isOwnTestChannel) {
                return inferProviderFromText("$title $body") ?: BankProvider.FREEDOM
            }

            if (acceptTestApps) {
                val combined = "$title $body"
                if (paymentSignalRegex.containsMatchIn(combined)) {
                    return inferProviderFromText(combined) ?: BankProvider.OTHER
                }
            }

            return null
        }

        private fun inferProviderFromText(text: String): BankProvider? {
            val lower = text.lowercase()
            return when {
                lower.contains("freedom") || lower.contains("фридом") -> BankProvider.FREEDOM
                lower.contains("kaspi") || lower.contains("каспи") -> BankProvider.KASPI
                lower.contains("halyk") || lower.contains("халык") || lower.contains("homebank") -> BankProvider.HALYK
                lower.contains("forte") || lower.contains("форте") ||
                    lower.contains("bcc") || lower.contains("центркредит") ||
                    lower.contains("jusan") || lower.contains("jysan") || lower.contains("жусан") -> BankProvider.OTHER
                else -> null
            }
        }

        fun parseNotification(
            packageName: String,
            title: String,
            body: String,
            providerOverride: BankProvider? = null,
        ): CapturedPaymentNotification? {
            val provider = providerOverride
                ?: resolveBankProvider(packageName, title, body)
                ?: return null

            val combined = "$title $body".trim()
            if (combined.isBlank()) return null
            if (blockedNotificationRegex.containsMatchIn(combined)) return null

            val isTitleCashback = cashbackKeywordRegex.containsMatchIn(title) &&
                !cashbackReversalRegex.containsMatchIn(title)

            // Strip trailing balance/available info (across newlines too).
            // Only strip trailing ". Кешбэк +..." clauses when the notification itself is NOT a cashback push.
            var primaryBody = body.replace(trailingBalanceClauseRegex, "").trim()
            if (!isTitleCashback) {
                primaryBody = primaryBody.replace(trailingCashbackClauseRegex, "").trim()
            }
            val primaryCombined = "$title $primaryBody".trim()

            val primaryAmountHit = extractAmount(primaryCombined)
            val amountHit = primaryAmountHit ?: extractAmount(combined) ?: return null
            val currency = amountHit.currencyCode
            val amountMinor = MoneyFormatting.parseMajorToMinor(
                amountHit.rawNumber,
                CurrencyCode.exponentFor(currency),
            )
            if (amountMinor == null || amountMinor <= 0L) return null

            val typeContext = if (primaryAmountHit != null) primaryCombined else combined
            val hasExpenseVerb = expenseVerbRegex.containsMatchIn(typeContext)
            val hasIncomeVerb = incomeVerbRegex.containsMatchIn(typeContext)
            val isRefund = typeContext.contains("возврат", ignoreCase = true) ||
                typeContext.contains("refund", ignoreCase = true)

            val isCashbackReversal = cashbackReversalRegex.containsMatchIn(typeContext)
            val cashbackMatch = cashbackKeywordRegex.find(typeContext)
            val expenseMatch = expenseVerbRegex.find(typeContext)
            val isExpenseBeforeCashback = expenseMatch != null &&
                cashbackMatch != null &&
                expenseMatch.range.first < cashbackMatch.range.first

            val isCashback = !isCashbackReversal &&
                amountHit.sign != "-" &&
                amountHit.sign != "−" &&
                (isTitleCashback || (cashbackMatch != null && !isExpenseBeforeCashback))

            val isIncome = when {
                isRefund -> true
                amountHit.sign == "-" || amountHit.sign == "−" -> false
                isCashback -> true
                amountHit.sign == "+" -> true
                hasExpenseVerb -> false
                hasIncomeVerb -> true
                else -> false
            }

            val card4 = cardLast4Regex.find(combined)?.groupValues?.get(1)
            val cleanedFromBody = cleanMerchantCandidate(primaryBody)
            val cleanedFromTitle = cleanMerchantCandidate(title)
            val cleanedMerchant = when {
                cleanedFromBody.isNotBlank() -> cleanedFromBody
                cleanedFromTitle.isNotBlank() -> cleanedFromTitle
                isCashback -> "Кешбэк"
                else -> "Card Payment"
            }

            return CapturedPaymentNotification(
                bankProvider = provider,
                type = if (isIncome) TransactionType.INCOME else TransactionType.EXPENSE,
                amountMinor = amountMinor,
                currencyCode = currency,
                merchant = cleanedMerchant,
                cardLastFour = card4,
                isCashback = isCashback,
            )
        }

        private fun cleanMerchantCandidate(raw: String): String {
            if (raw.isBlank()) return ""
            return raw
                .replace(suffixAmountRegex, "")
                .replace(prefixAmountRegex, "")
                .replace(cardLast4Regex, "")
                .replace(
                    Regex(
                        """(?iu)(списан[аоы]?\s+сумма\s+за\s+заказ|списан[аоы]?\s+с\s+(?:карты|сч[её]та|supercard|deposit\s*card|invest\s*card|freedom\s*card)|за\s+покупку(?:\s+в)?|за\s+заказ(?:\s+в)?|начислен[оа]?\s+(?:кешб[эе]к|кэшб[эе]к|бонус[а-я]*))""",
                    ),
                    "",
                )
                .replace(
                    Regex(
                        """(?iu)(freedom\s+bank|freedom\s+superapp|freedom\s+banker|freedom|фридом\s+банк|фридом|supercard|deposit\s*card|invest\s*card|kaspi\s+gold|kaspi\.kz|kaspi|halyk\s+bank|halyk|homebank|google\s+pay|google\s+wallet)""",
                    ),
                    "",
                )
                .replace(
                    Regex(
                        """(?iu)(успешная\s+оплата|покупка|оплата|списание|списано|списана|доступно|остаток|баланс|пополнение|зачисление|начислен[оа]?|кешб[эе]к|кэшб[эе]к|cashback|бонус[а-я]*|перевод|плат[её]ж|карта|по\s+карте|с\s+карты|purchase|payment|paid|spent|debited)""",
                    ),
                    "",
                )
                .replace(Regex("""[:\-—•|/]+"""), " ")
                .replace(Regex("""(?iu)^\s*(в|at|in|за|с|на|from|for)\s+"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim(' ', '.', ',', ';')
        }

        private data class AmountMatch(
            val sign: String,
            val rawNumber: String,
            val currencyCode: String,
        )

        private fun extractAmount(text: String): AmountMatch? {
            val suffix = suffixAmountRegex.find(text)
            val prefix = prefixAmountRegex.find(text)
            return when {
                prefix != null && (suffix == null || prefix.range.first < suffix.range.first) -> AmountMatch(
                    sign = prefix.groupValues[1],
                    rawNumber = prefix.groupValues[3],
                    currencyCode = normalizeCurrencyToken(prefix.groupValues[2]),
                )
                suffix != null -> AmountMatch(
                    sign = suffix.groupValues[1],
                    rawNumber = suffix.groupValues[2],
                    currencyCode = normalizeCurrencyToken(suffix.groupValues[3]),
                )
                else -> null
            }
        }

        private fun normalizeCurrencyToken(token: String): String {
            return when (token.trimEnd('.').uppercase()) {
                "USD", "$" -> CurrencyCode.USD
                "EUR", "€" -> CurrencyCode.EUR
                "RUB", "₽", "РУБ" -> CurrencyCode.RUB
                "GBP", "£" -> CurrencyCode.GBP
                "CNY", "¥" -> CurrencyCode.CNY
                "TRY", "₺" -> CurrencyCode.TRY
                "AED" -> CurrencyCode.AED
                else -> CurrencyCode.KZT
            }
        }

        internal suspend fun persistCapturedPayment(
            container: com.example.di.AppContainer,
            parsed: CapturedPaymentNotification,
            sourcePackage: String,
            postTimeMs: Long = System.currentTimeMillis(),
        ): NotificationCaptureOutcome {
            val accounts = container.accountService.getAccountsWithBalances()
            if (accounts.isEmpty() && !parsed.isCashback) {
                NotificationCaptureMonitor.recordEvent(
                    packageName = sourcePackage,
                    outcome = NotificationCaptureOutcome.NO_ACCOUNTS,
                    summary = "No active accounts to record ${parsed.merchant}",
                )
                return NotificationCaptureOutcome.NO_ACCOUNTS
            }

            val matchedAccountId: String
            val matchedAccountName: String
            if (parsed.isCashback) {
                val cashbackAccounts = accounts.filter { isCashbackAccountName(it.account.name) }
                val existingCashback = cashbackAccounts.firstOrNull { acc ->
                    parsed.bankProvider != BankProvider.OTHER &&
                        acc.account.bankProvider == parsed.bankProvider &&
                        acc.account.currencyCode.equals(parsed.currencyCode, ignoreCase = true)
                } ?: cashbackAccounts.firstOrNull { acc ->
                    parsed.bankProvider != BankProvider.OTHER &&
                        acc.account.bankProvider == parsed.bankProvider
                } ?: cashbackAccounts.firstOrNull { acc ->
                    acc.account.currencyCode.equals(parsed.currencyCode, ignoreCase = true)
                } ?: cashbackAccounts.firstOrNull()

                if (existingCashback != null) {
                    matchedAccountId = existingCashback.account.id
                    matchedAccountName = existingCashback.account.name
                } else {
                    val createdName = when (parsed.bankProvider) {
                        BankProvider.FREEDOM -> "Freedom Кешбэк"
                        BankProvider.KASPI -> "Kaspi Бонус"
                        BankProvider.HALYK -> "Halyk Бонус"
                        else -> "Кешбэк"
                    }
                    val created = container.accountService.createAccount(
                        name = createdName,
                        type = AccountType.DEBIT_CARD,
                        bankProvider = parsed.bankProvider,
                        currencyCode = parsed.currencyCode,
                        openingBalanceMinor = 0L,
                    )
                    matchedAccountId = created.id
                    matchedAccountName = created.name
                }
            } else {
                val regularAccounts = accounts.filterNot { isCashbackAccountName(it.account.name) }
                    .ifEmpty { accounts }
                val matchedAccount = accounts.firstOrNull { acc ->
                    parsed.cardLastFour != null && acc.account.lastFourDigits == parsed.cardLastFour
                } ?: regularAccounts.firstOrNull { acc ->
                    parsed.bankProvider != BankProvider.OTHER &&
                        acc.account.bankProvider == parsed.bankProvider &&
                        acc.account.currencyCode.equals(parsed.currencyCode, ignoreCase = true)
                } ?: regularAccounts.firstOrNull { acc ->
                    parsed.bankProvider != BankProvider.OTHER &&
                        acc.account.bankProvider == parsed.bankProvider
                } ?: regularAccounts.firstOrNull { acc ->
                    acc.account.currencyCode.equals(parsed.currencyCode, ignoreCase = true)
                } ?: regularAccounts.first()
                matchedAccountId = matchedAccount.account.id
                matchedAccountName = matchedAccount.account.name
            }

            val classification = container.ruleEngine.classify(parsed.merchant)
            val resolvedCategoryId = if (parsed.isCashback) {
                SystemCategoryIds.CASHBACK
            } else {
                classification.categoryId
            }
            val status = if (resolvedCategoryId != null) {
                TransactionStatus.POSTED
            } else {
                TransactionStatus.PENDING_REVIEW
            }

            val occurredIso = DateFormatting.formatInstantUtc(Instant.ofEpochMilli(postTimeMs))
            // Bucket deduplication to 1-minute window so duplicate OS re-deliveries are ignored
            // while two legitimate purchases minutes apart (or repeated tests) both save cleanly.
            val minuteBucket = (postTimeMs / 60_000L).toInt()
            val importHash = container.deduplicator.computeImportHash(
                accountId = matchedAccountId,
                occurredDateIso = occurredIso,
                amountMinor = parsed.amountMinor,
                currencyCode = parsed.currencyCode,
                rawMerchant = if (parsed.isCashback) "cashback:${parsed.merchant}" else parsed.merchant,
                occurrenceIndex = minuteBucket,
            )
            if (container.database.transactionDao().getByImportHash(importHash) != null) {
                NotificationCaptureMonitor.recordEvent(
                    packageName = sourcePackage,
                    outcome = NotificationCaptureOutcome.DUPLICATE,
                    summary = "Duplicate skipped: ${parsed.merchant}",
                )
                return NotificationCaptureOutcome.DUPLICATE
            }

            val normalizedBrand = classification.normalizedMerchant ?: parsed.merchant
            val cleanMerchant = if (parsed.isCashback) {
                if (cashbackKeywordRegex.containsMatchIn(normalizedBrand)) {
                    normalizedBrand
                } else {
                    "Кешбэк · $normalizedBrand"
                }
            } else {
                normalizedBrand
            }
            container.transactionService.createTransaction(
                CreateTransactionRequest(
                    type = parsed.type,
                    accountId = matchedAccountId,
                    amountMinor = parsed.amountMinor,
                    currencyCode = parsed.currencyCode,
                    categoryId = resolvedCategoryId,
                    merchant = cleanMerchant,
                    rawMerchant = parsed.merchant,
                    note = "Auto-captured from notification",
                    occurredAtIso = occurredIso,
                    status = status,
                    source = ImportSource.NOTIFICATION_CAPTURE,
                    importHash = importHash,
                ),
            )
            container.refreshWidgetSnapshot()

            val formattedAmount = MoneyFormatting.format(
                amountMinor = if (parsed.type == TransactionType.EXPENSE) -parsed.amountMinor else parsed.amountMinor,
                currencyCode = parsed.currencyCode,
                stripZeroDecimals = true,
            )
            NotificationCaptureMonitor.recordEvent(
                packageName = sourcePackage,
                outcome = NotificationCaptureOutcome.CAPTURED,
                summary = "$cleanMerchant • $formattedAmount ($matchedAccountName)",
            )
            return NotificationCaptureOutcome.CAPTURED
        }
    }
}
