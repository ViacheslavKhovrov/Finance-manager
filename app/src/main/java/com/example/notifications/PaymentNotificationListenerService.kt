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
import com.moneymanager.core.ai.AiCategorizationGrouper
import com.moneymanager.core.ai.AiEngineMode
import com.moneymanager.core.ai.AiLanguage
import com.moneymanager.core.automation.RuleEngine
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.persistence.SystemCategoryIds
import com.moneymanager.core.persistence.toDomain
import com.moneymanager.core.services.CreateTransactionRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import kotlin.math.abs

enum class CashbackFlow {
    NONE,
    EARNED,
    REVERSED,
}

data class CapturedPaymentNotification(
    val bankProvider: BankProvider,
    val type: TransactionType,
    val amountMinor: Long,
    val currencyCode: String,
    val merchant: String,
    val cardLastFour: String?,
    val cashbackFlow: CashbackFlow = CashbackFlow.NONE,
    val isWalletSource: Boolean = false,
) {
    val isCashback: Boolean
        get() = cashbackFlow == CashbackFlow.EARNED

    val isCashbackReversal: Boolean
        get() = cashbackFlow == CashbackFlow.REVERSED

    val routesToCashbackAccount: Boolean
        get() = cashbackFlow != CashbackFlow.NONE
}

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
 * Freedom Bank (SuperApp & Banker), Kaspi, Halyk Bank, and Google/Samsung Wallet strictly on-device.
 * - Ignores Android group summary and ongoing notifications.
 * - Deduplicates cross-app Google Pay / Samsung Pay + Bank pushes 1-to-1 within 3 minutes.
 * - Routes cashback earnings (+Income) and cashback reversals (-Expense) to the Cashback account.
 * - Converts foreign-currency notifications into the matched account's native currency.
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

        // Ignore Android synthetic group-summary & ongoing notifications to prevent
        // duplicate or merged captures when bank apps stack multiple notifications.
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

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

                val (outcome, pendingTxId) = persistCapturedPaymentWithPendingId(container, parsed, pkg, postTimeMs)
                Log.i(TAG, "Processed notification from $pkg -> $outcome")
                if (outcome == NotificationCaptureOutcome.CAPTURED && pendingTxId != null) {
                    launch {
                        autoCategorizePendingNotification(container, pendingTxId)
                    }
                }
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
        private const val CROSS_APP_DEDUP_WINDOW_MS = 180_000L // 3 minutes (Google Pay <-> Bank push)
        private const val SAME_SOURCE_REDELIVERY_WINDOW_MS = 20_000L // 20s same-app notification re-post
        private const val NOTE_WALLET = "Auto-captured · Wallet"
        private const val NOTE_BANK = "Auto-captured · Bank"
        private const val NOTE_PAIRED = "Auto-captured · Wallet + Bank"

        // Serializes notification persistence so simultaneous Google Wallet + Bank pushes never race.
        private val captureMutex = Mutex()

        val walletPackages: Set<String> = setOf(
            "com.google.android.apps.walletnfcrel",
            "com.google.android.apps.nbu.paisa.user",
            "com.samsung.android.spay",
            "com.samsung.android.samsungpay.gear",
        )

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
            """(?iu)(код подтверждения|код безопасности|никому не сообщайте|ваш код|одноразовый пароль|verification code|one-time|\botp\b|пин-?код|pin-?code|отказ|отклонен[оаы]?|недостаточно средств|попытка списания|не удалось списать|ошибка оплаты|плат[её]ж не прош[её]л|declined|insufficient funds|одобрен[ао]?\s+(?:кредит|рассрочк)|доступен\s+кредит|получите\s+до|рассрочка\s+до|выиграйте|участвуйте|напоминание\s+о\s+платеж|предстоящий\s+плат[её]ж|к\s+оплате\s+до|установлен\s+лимит|превышен\s+лимит|(?:кешб[эе]к|кэшб[эе]к|бонус[а-я]*|скидк[а-я]*|выгод[а-я]*)\s+до(?=$|[^\p{L}]))""",
        )

        private val trailingBalanceClauseRegex = Regex(
            """(?ius)(?:[.;,\n•|]\s*|\s+)(баланс|остаток|доступно|balance|available)(?:$|[^\p{L}]).*$""",
        )

        private val trailingCashbackClauseRegex = Regex(
            """(?ius)[.;,\n•|]\s*(кешб[эе]к|кэшб[эе]к|бонус|cashback)(?:$|[^\p{L}]).*$""",
        )

        private val cashbackKeywordRegex = Regex(
            """(?iu)(кешб[эе]к[а-я]*|кэшб[эе]к[а-я]*|cashback|бонус(?:ы|ов|а|ами)?(?:\s+за\s+покупк|\s+начислен)?|начислен[оа]?\s+бонус)""",
        )

        private val cashbackReversalRegex = Regex(
            """(?iu)((?:отмен[а-я]*|возврат[а-я]*|списан[а-я]*|корректировк[а-я]*|аннулир[а-я]*|удержан[а-я]*|перерасч[её]т[а-я]*)\s+(?:по\s+)?(?:кешб[эе]к[а-я]*|кэшб[эе]к[а-я]*|бонус[а-я]*|cashback)|(?:кешб[эе]к[а-я]*|кэшб[эе]к[а-я]*|бонус[а-я]*|cashback)\s+(?:отмен[а-я]*|списан[а-я]*|возвращ[а-я]*|аннулир[а-я]*|удержан[а-я]*|скорректирован[а-я]*|revers[a-z]*|cancel[a-z]*|refund[a-z]*|deduct[a-z]*|clawback)|(?:revers[a-z]*|cancel[a-z]*|refund[a-z]*|deduct[a-z]*)\s+(?:of\s+)?cashback|оплата\s+бонус[а-я]*)""",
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

        private val bonusUnitAmountRegex = Regex(
            """(?iu)([+\-−]?)\s*(\d[\d\s\u00A0\u202F\u2009,.]*\d|\d)\s*(?:Б|бонус(?:ов|а)?)(?=$|[^\p{L}])""",
        )

        private val cardLast4Regex = Regex("""(?:\*{1,4}|•{2,4}|\.{2,4}|№)\s*(\d{4})""")

        private val expenseVerbRegex = Regex(
            """(?iu)(покупк|оплат|списан|плат[её]ж|сняти|перевод\s+на|перевод\s+клиенту|вы\s+перевели|исходящ|purchase|payment|paid|spent|debited|withdraw)""",
        )

        private val incomeVerbRegex = Regex(
            """(?iu)(пополнен|зачислен|получен|входящ|возврат|отмен[аы]\s+(?:покупк|оплат|операц|заказ)|перевод\s+от|вам\s+перевели|поступил[оа]?|поступлени[ея]|начислен|кешб[эе]к|кэшб[эе]к|cashback|refund|received|credited|deposit)""",
        )

        private val purchaseRefundRegex = Regex(
            """(?iu)(возврат|refund|отмен[аы]\s+(?:покупк|оплат|операц|заказ)|отмен[её]н[ао]?\s+(?:покупк|оплат|операц|заказ))""",
        )

        private val paymentSignalRegex = Regex(
            """(?iu)(freedom|фридом|kaspi|каспи|halyk|халык|google pay|google кошелек|wallet|покупк|оплат|списан|пополнен|зачислен|возврат|кешб[эе]к|кэшб[эе]к|cashback|бонус|purchase|payment|paid|spent|debited|refund)""",
        )

        private val genericWalletTitleRegex = Regex(
            """(?iu)^(google\s*(?:pay|wallet|кошел[её]к)|samsung\s*pay|кошел[её]к|wallet)$""",
        )

        internal fun isCashbackAccountName(name: String): Boolean =
            cashbackAccountNameRegex.containsMatchIn(name)

        internal fun isWalletPackage(packageName: String): Boolean {
            if (packageName in walletPackages) return true
            val lower = packageName.lowercase()
            return lower.contains("walletnfcrel") || lower.contains("samsung.android.spay")
        }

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
            if (isWalletPackage(packageName)) {
                return inferProviderFromText("$title $body") ?: BankProvider.OTHER
            }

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
                lower.contains("freedom") || lower.contains("фридом") || lower.contains("supercard") -> BankProvider.FREEDOM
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
            val isWallet = isWalletPackage(packageName)
            val provider = providerOverride
                ?: resolveBankProvider(packageName, title, body)
                ?: return null

            val combined = "$title $body".trim()
            if (combined.isBlank()) return null
            if (blockedNotificationRegex.containsMatchIn(combined)) return null

            val isTitleCashbackReversal = cashbackReversalRegex.containsMatchIn(title)
            val isTitleCashback = cashbackKeywordRegex.containsMatchIn(title)

            // Strip trailing balance/available info (across newlines too).
            // Only strip trailing ". Кешбэк +..." clauses when the notification itself is NOT a cashback push.
            var primaryBody = body.replace(trailingBalanceClauseRegex, "").trim()
            if (!isTitleCashback && !isTitleCashbackReversal) {
                primaryBody = primaryBody.replace(trailingCashbackClauseRegex, "").trim()
            }
            val primaryCombined = "$title $primaryBody".trim()

            val primaryAmountHit = extractAmount(primaryCombined, allowBonusUnit = isTitleCashback)
            val amountHit = primaryAmountHit
                ?: extractAmount(combined, allowBonusUnit = cashbackKeywordRegex.containsMatchIn(combined))
                ?: return null
            val currency = amountHit.currencyCode
            val amountMinor = MoneyFormatting.parseMajorToMinor(
                amountHit.rawNumber,
                CurrencyCode.exponentFor(currency),
            )
            if (amountMinor == null || amountMinor <= 0L) return null

            val typeContext = if (primaryAmountHit != null) primaryCombined else combined
            val hasExpenseVerb = expenseVerbRegex.containsMatchIn(typeContext)
            val hasIncomeVerb = incomeVerbRegex.containsMatchIn(typeContext)

            val cashbackMatch = cashbackKeywordRegex.find(typeContext)
            val expenseMatch = expenseVerbRegex.find(typeContext)
            val isExpenseBeforeCashback = !isTitleCashback &&
                !isTitleCashbackReversal &&
                expenseMatch != null &&
                cashbackMatch != null &&
                expenseMatch.range.first < cashbackMatch.range.first

            val isExplicitCashbackReversal = isTitleCashbackReversal || cashbackReversalRegex.containsMatchIn(typeContext)
            val isNegativeAmount = amountHit.sign == "-" || amountHit.sign == "−"
            val isPositiveAmount = amountHit.sign == "+"
            val isCashbackContext = isTitleCashback || (cashbackMatch != null && !isExpenseBeforeCashback)

            val cashbackFlow = when {
                isExplicitCashbackReversal -> CashbackFlow.REVERSED
                isCashbackContext && isNegativeAmount -> CashbackFlow.REVERSED
                isCashbackContext -> CashbackFlow.EARNED
                else -> CashbackFlow.NONE
            }

            // A purchase/order refund (e.g., "Возврат средств +110 ₸" when Arbuz order total drops)
            // MUST NOT trigger on cashback reversals like "Возврат кешбэка -27,50 ₸"!
            val isPurchaseRefund = cashbackFlow == CashbackFlow.NONE &&
                !isNegativeAmount &&
                purchaseRefundRegex.containsMatchIn(typeContext)

            val isIncome = when {
                cashbackFlow == CashbackFlow.REVERSED -> false
                cashbackFlow == CashbackFlow.EARNED -> true
                isPurchaseRefund -> true
                isNegativeAmount -> false
                isPositiveAmount -> true
                hasExpenseVerb -> false
                hasIncomeVerb -> true
                else -> false
            }

            val card4 = cardLast4Regex.find(combined)?.groupValues?.get(1)
            val cleanedMerchant = extractMerchant(
                title = title,
                primaryBody = primaryBody,
                isWallet = isWallet,
                cashbackFlow = cashbackFlow,
            )

            return CapturedPaymentNotification(
                bankProvider = provider,
                type = if (isIncome) TransactionType.INCOME else TransactionType.EXPENSE,
                amountMinor = amountMinor,
                currencyCode = currency,
                merchant = cleanedMerchant,
                cardLastFour = card4,
                cashbackFlow = cashbackFlow,
                isWalletSource = isWallet,
            )
        }

        private fun extractMerchant(
            title: String,
            primaryBody: String,
            isWallet: Boolean,
            cashbackFlow: CashbackFlow,
        ): String {
            val cleanedFromBody = cleanMerchantCandidate(primaryBody)
            val cleanedFromTitle = if (genericWalletTitleRegex.matches(title.trim())) {
                ""
            } else {
                cleanMerchantCandidate(title)
            }

            // Google Wallet / Samsung Pay ALWAYS place the merchant name in the title
            // (e.g., Title: "IP LI I.A.", Body: "950,00 ₸ с карты Freedom World ••4831").
            if (isWallet) {
                return when {
                    cleanedFromTitle.isNotBlank() -> cleanedFromTitle
                    cleanedFromBody.isNotBlank() -> cleanedFromBody
                    else -> "Card Payment"
                }
            }

            return when {
                cleanedFromBody.isNotBlank() -> cleanedFromBody
                cleanedFromTitle.isNotBlank() -> cleanedFromTitle
                cashbackFlow == CashbackFlow.REVERSED -> "Отмена кешбэка"
                cashbackFlow == CashbackFlow.EARNED -> "Кешбэк"
                else -> "Card Payment"
            }
        }

        private fun cleanMerchantCandidate(raw: String): String {
            if (raw.isBlank()) return ""
            return raw
                .replace(suffixAmountRegex, "")
                .replace(prefixAmountRegex, "")
                .replace(cardLast4Regex, "")
                .replace(
                    Regex(
                        """(?iu)(списан[аоы]?\s+сумма\s+за\s+заказ|списан[аоы]?\s+с\s+(?:карты|сч[её]та|supercard|deposit\s*card|invest\s*card|freedom\s*card|freedom\s*world)|за\s+покупку(?:\s+в)?|за\s+заказ(?:\s+в)?|начислен[оа]?\s+(?:кешб[эе]к[а-я]*|кэшб[эе]к[а-я]*|бонус[а-я]*)|(?:отмен[а-я]*|возврат[а-я]*|списан[а-я]*|корректировк[а-я]*|аннулир[а-я]*)\s+(?:по\s+)?(?:кешб[эе]к[а-я]*|кэшб[эе]к[а-я]*|бонус[а-я]*|средств|покупк[а-я]*|оплат[а-я]*|заказ[а-я]*))""",
                    ),
                    "",
                )
                .replace(
                    Regex(
                        """(?iu)(freedom\s+bank|freedom\s+superapp|freedom\s+banker|freedom\s+world|freedom\s+card|freedom|фридом\s+банк|фридом|supercard|deposit\s*card|invest\s*card|kaspi\s+gold|kaspi\.kz|kaspi|halyk\s+bank|halyk|homebank|google\s+pay|google\s+wallet|google\s+кошел[её]к|samsung\s+pay)""",
                    ),
                    "",
                )
                .replace(
                    Regex(
                        """(?iu)(успешная\s+оплата|покупка|оплата|списание|списано|списана|доступно|остаток|баланс|пополнение|зачисление|возврат|отмена|корректировка|начислен[оа]?|кешб[эе]к[а-я]*|кэшб[эе]к[а-я]*|cashback|бонус[а-я]*|перевод|плат[её]ж|карта|по\s+карте|с\s+карты|mastercard|visa|world|platinum|infinite|signature|purchase|payment|paid|spent|debited|refund)""",
                    ),
                    "",
                )
                .replace(Regex("""[:\-—•|/]+"""), " ")
                .replace(Regex("""(?iu)^\s*(в|at|in|за|с|на|от|по|from|for|with)\s+"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim(' ', '.', ',', ';')
        }

        private data class AmountMatch(
            val sign: String,
            val rawNumber: String,
            val currencyCode: String,
        )

        private fun extractAmount(text: String, allowBonusUnit: Boolean = false): AmountMatch? {
            val suffix = suffixAmountRegex.find(text)
            val prefix = prefixAmountRegex.find(text)
            val standard = when {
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
            if (standard != null) return standard
            if (allowBonusUnit) {
                val bonus = bonusUnitAmountRegex.find(text)
                if (bonus != null) {
                    return AmountMatch(
                        sign = bonus.groupValues[1],
                        rawNumber = bonus.groupValues[2],
                        currencyCode = CurrencyCode.KZT,
                    )
                }
            }
            return null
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
        ): NotificationCaptureOutcome = persistCapturedPaymentWithPendingId(
            container = container,
            parsed = parsed,
            sourcePackage = sourcePackage,
            postTimeMs = postTimeMs,
        ).first

        private suspend fun persistCapturedPaymentWithPendingId(
            container: com.example.di.AppContainer,
            parsed: CapturedPaymentNotification,
            sourcePackage: String,
            postTimeMs: Long = System.currentTimeMillis(),
        ): Pair<NotificationCaptureOutcome, String?> = captureMutex.withLock {
            val accounts = container.accountService.getAccountsWithBalances()
            if (accounts.isEmpty() && !parsed.routesToCashbackAccount) {
                NotificationCaptureMonitor.recordEvent(
                    packageName = sourcePackage,
                    outcome = NotificationCaptureOutcome.NO_ACCOUNTS,
                    summary = "No active accounts to record ${parsed.merchant}",
                )
                return@withLock NotificationCaptureOutcome.NO_ACCOUNTS to null
            }

            val matchedAccountId: String
            val matchedAccountName: String
            val matchedAccountCurrency: String
            if (parsed.routesToCashbackAccount) {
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
                    matchedAccountCurrency = existingCashback.account.currencyCode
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
                    matchedAccountCurrency = created.currencyCode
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
                matchedAccountCurrency = matchedAccount.account.currencyCode
            }

            // Keep account balances strictly in the account's native currency
            // (prevents e.g. $10.00 on a KZT card from subtracting 10 KZT instead of ~5,000 KZT).
            val isCurrencyConverted = !parsed.currencyCode.equals(matchedAccountCurrency, ignoreCase = true)
            val effectiveAmountMinor = if (isCurrencyConverted) {
                container.fxConverter.convert(
                    amountMinor = parsed.amountMinor,
                    fromCurrency = parsed.currencyCode,
                    toCurrency = matchedAccountCurrency,
                ).convertedMinor
            } else {
                parsed.amountMinor
            }
            val effectiveCurrencyCode = matchedAccountCurrency

            val classification = container.ruleEngine.classify(parsed.merchant)
            val resolvedCategoryId = if (parsed.routesToCashbackAccount) {
                SystemCategoryIds.CASHBACK
            } else {
                classification.categoryId
            }
            val status = if (resolvedCategoryId != null) {
                TransactionStatus.POSTED
            } else {
                TransactionStatus.PENDING_REVIEW
            }

            val normalizedBrand = classification.normalizedMerchant ?: parsed.merchant
            val cleanMerchant = when (parsed.cashbackFlow) {
                CashbackFlow.EARNED -> {
                    if (cashbackKeywordRegex.containsMatchIn(normalizedBrand)) {
                        normalizedBrand
                    } else {
                        "Кешбэк · $normalizedBrand"
                    }
                }
                CashbackFlow.REVERSED -> {
                    if (cashbackReversalRegex.containsMatchIn(normalizedBrand) ||
                        normalizedBrand.startsWith("Отмена кешбэка", ignoreCase = true)
                    ) {
                        normalizedBrand
                    } else {
                        "Отмена кешбэка · $normalizedBrand"
                    }
                }
                CashbackFlow.NONE -> normalizedBrand
            }

            val occurredInstant = Instant.ofEpochMilli(postTimeMs)
            val occurredIso = DateFormatting.formatInstantUtc(occurredInstant)
            val sourceNote = if (parsed.isWalletSource) NOTE_WALLET else NOTE_BANK

            // 1. Cross-app (Google Pay / Samsung Pay <-> Bank app) & same-app rapid re-delivery deduplication
            val windowStartIso = DateFormatting.formatInstantUtc(occurredInstant.minusMillis(CROSS_APP_DEDUP_WINDOW_MS))
            val windowEndIso = DateFormatting.formatInstantUtc(occurredInstant.plusMillis(CROSS_APP_DEDUP_WINDOW_MS))
            val recentCandidates = container.database.transactionDao().findRecentCapturedNotifications(
                type = parsed.type.dbValue,
                amountMinor = effectiveAmountMinor,
                currencyCode = effectiveCurrencyCode,
                windowStartIso = windowStartIso,
                windowEndIso = windowEndIso,
            )

            // 1a. Cross-source 1-to-1 pairing (Wallet <-> Bank push for the exact same tap-to-pay!)
            val crossSourceMatch = recentCandidates.firstOrNull { candidate ->
                val note = candidate.note.orEmpty()
                val alreadyPaired = note.contains(NOTE_PAIRED)
                val isOppositeSource = if (parsed.isWalletSource) {
                    note.startsWith(NOTE_BANK) && !alreadyPaired
                } else {
                    note.startsWith(NOTE_WALLET) && !alreadyPaired
                }
                val sameAccount = candidate.accountId == matchedAccountId
                val merchantOverlaps = merchantsLikelySame(candidate.merchant, cleanMerchant) ||
                    merchantsLikelySame(candidate.rawMerchant, parsed.merchant)
                isOppositeSource && (sameAccount || merchantOverlaps)
            }
            if (crossSourceMatch != null) {
                val nowIso = DateFormatting.nowUtcIso()
                val shouldUpgradeMerchant = isGenericMerchantName(crossSourceMatch.merchant) &&
                    !isGenericMerchantName(cleanMerchant)
                val shouldUpgradeCategory = crossSourceMatch.categoryId == null && resolvedCategoryId != null
                val suffix = crossSourceMatch.note.orEmpty()
                    .removePrefix(NOTE_WALLET)
                    .removePrefix(NOTE_BANK)
                    .trim()
                val updatedNote = if (suffix.isNotEmpty()) "$NOTE_PAIRED $suffix" else NOTE_PAIRED
                container.database.transactionDao().update(
                    crossSourceMatch.copy(
                        merchant = if (shouldUpgradeMerchant) cleanMerchant else crossSourceMatch.merchant,
                        categoryId = if (shouldUpgradeCategory) resolvedCategoryId else crossSourceMatch.categoryId,
                        status = if (shouldUpgradeCategory) TransactionStatus.POSTED.dbValue else crossSourceMatch.status,
                        note = updatedNote,
                        updatedAt = nowIso,
                    ),
                )
                NotificationCaptureMonitor.recordEvent(
                    packageName = sourcePackage,
                    outcome = NotificationCaptureOutcome.DUPLICATE,
                    summary = "Paired Wallet/Bank duplicate skipped: $cleanMerchant",
                )
                return@withLock NotificationCaptureOutcome.DUPLICATE to null
            }

            // 1b. Same-source rapid re-delivery (Android re-posting or updating an active notification)
            val sameSourceRedelivery = recentCandidates.firstOrNull { candidate ->
                if (candidate.accountId != matchedAccountId) return@firstOrNull false
                val note = candidate.note.orEmpty()
                val matchesSameSource = note.startsWith(sourceNote) || note.startsWith(NOTE_PAIRED)
                if (!matchesSameSource) return@firstOrNull false
                val candidateMs = runCatching { DateFormatting.parseUtcIso(candidate.occurredAt).toEpochMilli() }
                    .getOrDefault(0L)
                val deltaMs = abs(postTimeMs - candidateMs)
                deltaMs <= SAME_SOURCE_REDELIVERY_WINDOW_MS && (
                    merchantsLikelySame(candidate.rawMerchant, parsed.merchant) ||
                        merchantsLikelySame(candidate.merchant, cleanMerchant)
                    )
            }
            if (sameSourceRedelivery != null) {
                NotificationCaptureMonitor.recordEvent(
                    packageName = sourcePackage,
                    outcome = NotificationCaptureOutcome.DUPLICATE,
                    summary = "Duplicate skipped: $cleanMerchant",
                )
                return@withLock NotificationCaptureOutcome.DUPLICATE to null
            }

            // 2. Exact importHash safety net (20-second bucket so back-to-back genuine taps 25s apart both save)
            val timeBucket = (postTimeMs / SAME_SOURCE_REDELIVERY_WINDOW_MS).toInt()
            val hashPrefix = when (parsed.cashbackFlow) {
                CashbackFlow.EARNED -> "cashback:"
                CashbackFlow.REVERSED -> "cashback_rev:"
                CashbackFlow.NONE -> ""
            }
            val importHash = container.deduplicator.computeImportHash(
                accountId = matchedAccountId,
                occurredDateIso = occurredIso,
                amountMinor = effectiveAmountMinor,
                currencyCode = effectiveCurrencyCode,
                rawMerchant = "$hashPrefix${parsed.merchant}",
                occurrenceIndex = timeBucket,
            )
            if (container.database.transactionDao().getByImportHash(importHash) != null) {
                NotificationCaptureMonitor.recordEvent(
                    packageName = sourcePackage,
                    outcome = NotificationCaptureOutcome.DUPLICATE,
                    summary = "Duplicate skipped: $cleanMerchant",
                )
                return@withLock NotificationCaptureOutcome.DUPLICATE to null
            }

            val noteText = buildString {
                append(sourceNote)
                if (isCurrencyConverted) {
                    val orig = MoneyFormatting.format(parsed.amountMinor, parsed.currencyCode, stripZeroDecimals = false)
                    append(" (orig: ")
                    append(orig)
                    append(")")
                }
            }

            val createdRecord = container.transactionService.createTransaction(
                CreateTransactionRequest(
                    type = parsed.type,
                    accountId = matchedAccountId,
                    amountMinor = effectiveAmountMinor,
                    currencyCode = effectiveCurrencyCode,
                    categoryId = resolvedCategoryId,
                    merchant = cleanMerchant,
                    rawMerchant = parsed.merchant,
                    note = noteText,
                    occurredAtIso = occurredIso,
                    status = status,
                    source = ImportSource.NOTIFICATION_CAPTURE,
                    importHash = importHash,
                ),
            )
            container.refreshWidgetSnapshot()

            val formattedAmount = MoneyFormatting.format(
                amountMinor = if (parsed.type == TransactionType.EXPENSE) -effectiveAmountMinor else effectiveAmountMinor,
                currencyCode = effectiveCurrencyCode,
                stripZeroDecimals = true,
            )
            NotificationCaptureMonitor.recordEvent(
                packageName = sourcePackage,
                outcome = NotificationCaptureOutcome.CAPTURED,
                summary = "$cleanMerchant • $formattedAmount ($matchedAccountName)",
            )
            val pendingId = if (status == TransactionStatus.PENDING_REVIEW &&
                parsed.type in setOf(TransactionType.EXPENSE, TransactionType.INCOME)
            ) {
                createdRecord.id
            } else {
                null
            }
            NotificationCaptureOutcome.CAPTURED to pendingId
        }

        private suspend fun autoCategorizePendingNotification(
            container: com.example.di.AppContainer,
            transactionId: String,
        ) {
            runCatching {
                val aiMode = AiEngineMode.fromDb(container.getSetting(AppSettingKeys.AI_MODE))
                if (aiMode != AiEngineMode.BUILTIN_GEMINI) return

                val txDao = container.database.transactionDao()
                val entity = txDao.getById(transactionId) ?: return
                if (entity.categoryId != null || entity.status != TransactionStatus.PENDING_REVIEW.dbValue) return

                val categories = container.database.categoryDao()
                    .getAll()
                    .filter { it.isArchived == 0 }
                    .map { it.toDomain() }
                if (categories.isEmpty()) return

                val groups = AiCategorizationGrouper.groupTransactions(listOf(entity))
                if (groups.isEmpty()) return

                val locale = container.getSetting(AppSettingKeys.APP_LANGUAGE) ?: "ru"
                val lang = if (locale.startsWith("ru", ignoreCase = true)) AiLanguage.RU else AiLanguage.EN
                val assignments = container.firebaseAiLogic.categorizeMerchantBatch(
                    groups = groups,
                    categories = categories,
                    language = lang,
                )
                val group = groups.first()
                val assignedCategoryId = assignments[group.groupKey] ?: return
                txDao.bulkAssignCategory(
                    ids = listOf(entity.id),
                    categoryId = assignedCategoryId,
                    updatedAt = DateFormatting.nowUtcIso(),
                )
                if (group.transactionType == TransactionType.EXPENSE &&
                    assignedCategoryId != SystemCategoryIds.OTHER_EXPENSE
                ) {
                    runCatching {
                        container.ruleEngine.learnRule(
                            rawMerchant = group.displayMerchant,
                            categoryId = assignedCategoryId,
                        )
                    }
                }
                container.refreshWidgetSnapshot()
                Log.i(TAG, "Gemini Helium auto-categorized notification ${entity.id} -> $assignedCategoryId")
            }.onFailure { err ->
                Log.w(TAG, "Auto-categorization via Gemini Helium skipped for $transactionId", err)
            }
        }

        private fun isGenericMerchantName(name: String?): Boolean {
            val norm = RuleEngine.normalizeText(name)
            return norm.isBlank() || norm == "card payment" || norm == "world"
        }

        private fun merchantsLikelySame(a: String?, b: String?): Boolean {
            val na = RuleEngine.normalizeText(a).replace(Regex("""[^\p{L}\d]"""), "")
            val nb = RuleEngine.normalizeText(b).replace(Regex("""[^\p{L}\d]"""), "")
            if (na.isBlank() || nb.isBlank()) return false
            return na == nb || (na.length >= 4 && nb.contains(na)) || (nb.length >= 4 && na.contains(nb))
        }
    }
}
