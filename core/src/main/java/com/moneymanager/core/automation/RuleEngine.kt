package com.moneymanager.core.automation

import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.MatchType
import com.moneymanager.core.domain.MerchantRuleRecord
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.SystemCategoryIds
import com.moneymanager.core.persistence.toDomain
import com.moneymanager.core.persistence.toEntity
import java.text.Normalizer
import java.util.Locale
import java.util.UUID

data class ClassificationResult(
    val normalizedMerchant: String?,
    val categoryId: String?,
    val accountId: String? = null,
    val matchedRuleId: String? = null,
    val isKnownMerchant: Boolean = false,
)

/**
 * Normalizes Cyrillic/Latin merchant text (NFC), evaluates user-defined merchant_rules
 * (exact/prefix/contains/regex by priority), falls back to the Kazakhstan brand dictionary,
 * and leaves unknown merchants as Uncategorized (categoryId = null -> pending_review).
 */
class RuleEngine(private val db: MoneyManagerDatabase? = null) {

    suspend fun classify(
        rawMerchant: String?,
        userRulesOverride: List<MerchantRuleRecord>? = null,
    ): ClassificationResult {
        val cleaned = normalizeText(rawMerchant)
        if (cleaned.isEmpty()) {
            return ClassificationResult(null, null, isKnownMerchant = false)
        }

        val rules = userRulesOverride
            ?: db?.merchantRuleDao()?.getActive()?.map { it.toDomain() }.orEmpty()

        for (rule in rules.filter { it.isActive }.sortedWith(compareBy<MerchantRuleRecord> { it.priority }.thenByDescending { it.hitCount })) {
            if (matchesRule(cleaned, rule)) {
                db?.merchantRuleDao()?.incrementHitCount(rule.id)
                return ClassificationResult(
                    normalizedMerchant = rule.normalizedMerchant?.ifBlank { null } ?: rawMerchant?.trim(),
                    categoryId = rule.categoryId,
                    accountId = rule.accountId,
                    matchedRuleId = rule.id,
                    isKnownMerchant = rule.categoryId != null,
                )
            }
        }

        val kzMatch = classifyKzBrand(cleaned)
        if (kzMatch != null) {
            return ClassificationResult(
                normalizedMerchant = kzMatch.first,
                categoryId = kzMatch.second,
                isKnownMerchant = true,
            )
        }

        // Unknown merchant: NEVER default to Groceries; leave null so it lands in Inbox (pending_review)
        return ClassificationResult(
            normalizedMerchant = rawMerchant?.trim()?.ifBlank { null },
            categoryId = null,
            isKnownMerchant = false,
        )
    }

    /**
     * Learns a user rule when categorizing a merchant, refusing generic bank tokens
     * like "Покупка", "Перевод", "Оплата", "Kaspi QR" so junk rules are never created.
     */
    suspend fun learnRule(
        rawMerchant: String,
        categoryId: String,
        normalizedMerchant: String? = null,
        accountId: String? = null,
    ): MerchantRuleRecord? {
        val normalizedPattern = normalizeText(rawMerchant)
        if (!isLearnableToken(normalizedPattern)) {
            return null
        }
        val database = db ?: return null
        val existing = database.merchantRuleDao().getAll()
            .firstOrNull { normalizeText(it.matchPattern) == normalizedPattern && it.matchType == MatchType.CONTAINS.dbValue }
        val nowIso = DateFormatting.nowUtcIso()
        val record = if (existing != null) {
            existing.toDomain().copy(
                normalizedMerchant = normalizedMerchant?.trim()?.ifBlank { null } ?: existing.normalizedMerchant,
                categoryId = categoryId,
                accountId = accountId ?: existing.accountId,
                isActive = true,
            )
        } else {
            MerchantRuleRecord(
                id = UUID.randomUUID().toString(),
                matchPattern = rawMerchant.trim(),
                matchType = MatchType.CONTAINS,
                normalizedMerchant = normalizedMerchant?.trim()?.ifBlank { null } ?: rawMerchant.trim(),
                categoryId = categoryId,
                accountId = accountId,
                priority = 50,
                hitCount = 1,
                isActive = true,
                createdAt = nowIso,
            )
        }
        database.merchantRuleDao().upsert(record.toEntity())
        return record
    }

    fun isLearnableToken(rawOrNormalized: String): Boolean {
        val norm = normalizeText(rawOrNormalized)
        if (norm.length < 3) return false
        if (norm in genericBankTokens) return false
        if (norm.all { it.isDigit() || it == '*' || it == '-' }) return false
        return true
    }

    fun matchesRule(normalizedInput: String, rule: MerchantRuleRecord): Boolean {
        val pattern = normalizeText(rule.matchPattern)
        if (pattern.isEmpty()) return false
        return when (rule.matchType) {
            MatchType.EXACT -> normalizedInput == pattern
            MatchType.PREFIX -> normalizedInput.startsWith(pattern)
            MatchType.CONTAINS -> normalizedInput.contains(pattern)
            MatchType.REGEX -> runCatching {
                Regex(rule.matchPattern, RegexOption.IGNORE_CASE).containsMatchIn(normalizedInput)
            }.getOrDefault(false)
        }
    }

    fun classifyKzBrand(normalizedInput: String): Pair<String, String>? {
        for (entry in kzBrandDictionary) {
            if (entry.keywords.any { normalizedInput.contains(it) }) {
                return entry.brandName to entry.categoryId
            }
        }
        return null
    }

    companion object {
        fun normalizeText(input: String?): String {
            if (input.isNullOrBlank()) return ""
            val nfc = Normalizer.normalize(input, Normalizer.Form.NFC)
            return nfc
                .lowercase(Locale.ROOT)
                .replace('ё', 'е')
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        val genericBankTokens: Set<String> = setOf(
            "покупка",
            "перевод",
            "оплата",
            "пополнение",
            "снятие",
            "разное",
            "kaspi qr",
            "kaspi gold",
            "kaspi red",
            "kaspi.kz",
            "freedom",
            "freedom bank",
            "halyk",
            "halyk bank",
            "purchase",
            "transfer",
            "payment",
            "withdrawal",
            "deposit",
            "p2p",
            "qr",
            "комиссия",
        )

        private data class KzBrand(
            val brandName: String,
            val categoryId: String,
            val keywords: List<String>,
        )

        private val kzBrandDictionary: List<KzBrand> = listOf(
            // Groceries
            KzBrand("Magnum", SystemCategoryIds.GROCERIES, listOf("magnum", "магнум")),
            KzBrand("Small", SystemCategoryIds.GROCERIES, listOf("small ", " small", "супермаркет small", "смолл", "smol")),
            KzBrand("Galmart", SystemCategoryIds.GROCERIES, listOf("galmart", "галмарт")),
            KzBrand("Anvar", SystemCategoryIds.GROCERIES, listOf("anvar", "анвар")),
            KzBrand("Arbuz.kz", SystemCategoryIds.GROCERIES, listOf("arbuz", "арбуз")),
            KzBrand("Carefood", SystemCategoryIds.GROCERIES, listOf("carefood", "кэрфуд")),
            KzBrand("Metro", SystemCategoryIds.GROCERIES, listOf("metro cash", "метро кэш")),

            // Dining & Cafes
            KzBrand("Glovo", SystemCategoryIds.DINING, listOf("glovo", "глово")),
            KzBrand("Wolt", SystemCategoryIds.DINING, listOf("wolt", "волт")),
            KzBrand("Yandex Eda", SystemCategoryIds.DINING, listOf("yandex eda", "яндекс еда", "yandex.eda")),
            KzBrand("Coffee Boom", SystemCategoryIds.DINING, listOf("coffee boom", "кофе бум")),
            KzBrand("Starbucks", SystemCategoryIds.DINING, listOf("starbucks", "старбакс")),
            KzBrand("Bahandi", SystemCategoryIds.DINING, listOf("bahandi", "баханди")),
            KzBrand("I'M / Burger", SystemCategoryIds.DINING, listOf("burger king", "kfc", "hardees", "dodo pizza", "додо пицца", "salam bro")),
            KzBrand("Zebra Coffee", SystemCategoryIds.DINING, listOf("zebra coffee", "зебра кофе")),

            // Transport
            KzBrand("Yandex Go", SystemCategoryIds.TRANSPORT, listOf("yandex go", "yandex.go", "яндекс го", "яндекс такси", "yandex taxi")),
            KzBrand("inDrive", SystemCategoryIds.TRANSPORT, listOf("indrive", "индрайв")),
            KzBrand("Onay", SystemCategoryIds.TRANSPORT, listOf("onay", "онай")),
            KzBrand("Avtobys", SystemCategoryIds.TRANSPORT, listOf("avtobys", "автобыс")),
            KzBrand("Qazaq Oil", SystemCategoryIds.TRANSPORT, listOf("qazaq oil", "казах ойл", "helios", "гелиос", "sinooil", "газпромнефть", "royal petrol")),

            // Housing & Utilities / Telecom
            KzBrand("Alseco", SystemCategoryIds.HOUSING, listOf("alseco", "алсеко")),
            KzBrand("Astana ERC", SystemCategoryIds.HOUSING, listOf("астана-ерц", "астана ерц", "astana erc")),
            KzBrand("Kazakhtelecom", SystemCategoryIds.HOUSING, listOf("казахтелеком", "kazakhtelecom")),
            KzBrand("Kcell / Activ", SystemCategoryIds.HOUSING, listOf("kcell", "activ", "кселл", "актив")),
            KzBrand("Beeline", SystemCategoryIds.HOUSING, listOf("beeline", "билайн")),
            KzBrand("Tele2 / Altel", SystemCategoryIds.HOUSING, listOf("tele2", "теле2", "altel", "алтел")),

            // Shopping
            KzBrand("Kaspi Магазин", SystemCategoryIds.SHOPPING, listOf("kaspi магазин", "kaspi.kz магазин", "kaspi magazin")),
            KzBrand("Technodom", SystemCategoryIds.SHOPPING, listOf("technodom", "технодом")),
            KzBrand("Sulpak", SystemCategoryIds.SHOPPING, listOf("sulpak", "сулпак")),
            KzBrand("Mechta", SystemCategoryIds.SHOPPING, listOf("mechta", "мечта")),
            KzBrand("Wildberries", SystemCategoryIds.SHOPPING, listOf("wildberries", "вайлдберриз")),
            KzBrand("Ozon", SystemCategoryIds.SHOPPING, listOf("ozon", "озон")),
            KzBrand("Zara / Inditex", SystemCategoryIds.SHOPPING, listOf("zara", "bershka", "pull&bear", "massimo dutti", "h&m", "lc waikiki")),
            KzBrand("Marwin / Meloman", SystemCategoryIds.SHOPPING, listOf("marwin", "meloman", "меломан")),

            // Health & Pharmacy
            KzBrand("Europharma", SystemCategoryIds.HEALTH, listOf("europharma", "еврофарма")),
            KzBrand("Biosfera", SystemCategoryIds.HEALTH, listOf("биосфера", "biosfera")),
            KzBrand("Sadykhan", SystemCategoryIds.HEALTH, listOf("садыхан", "sadykhan")),
            KzBrand("Invivo / Olymp", SystemCategoryIds.HEALTH, listOf("invivo", "олимп кдл", "kdl olymp", "аптека", "pharmacy")),

            // Entertainment
            KzBrand("Kino.kz", SystemCategoryIds.ENTERTAINMENT, listOf("kino.kz", "chaplin", "kinopark", "кинопарк", "ticketon", "тикетон")),
            KzBrand("Steam / PlayStation", SystemCategoryIds.ENTERTAINMENT, listOf("steam", "playstation", "xbox", "nintendo")),

            // Subscriptions
            KzBrand("Apple / iCloud", SystemCategoryIds.SUBSCRIPTIONS, listOf("icloud", "apple.com/bill", "app store")),
            KzBrand("Spotify", SystemCategoryIds.SUBSCRIPTIONS, listOf("spotify")),
            KzBrand("YouTube Premium", SystemCategoryIds.SUBSCRIPTIONS, listOf("youtube", "google *youtube")),
            KzBrand("Netflix", SystemCategoryIds.SUBSCRIPTIONS, listOf("netflix")),
            KzBrand("Telegram Premium", SystemCategoryIds.SUBSCRIPTIONS, listOf("telegram")),
            KzBrand("Yandex Plus", SystemCategoryIds.SUBSCRIPTIONS, listOf("yandex plus", "яндекс плюс")),
            KzBrand("OpenAI / ChatGPT", SystemCategoryIds.SUBSCRIPTIONS, listOf("openai", "chatgpt", "anthropic", "claude.ai")),

            // Travel
            KzBrand("Air Astana", SystemCategoryIds.TRAVEL, listOf("air astana", "эйр астана")),
            KzBrand("FlyArystan", SystemCategoryIds.TRAVEL, listOf("flyarystan", "флайарыстан")),
            KzBrand("SCAT Airlines", SystemCategoryIds.TRAVEL, listOf("scat", "скат")),
            KzBrand("KTZ Tickets", SystemCategoryIds.TRAVEL, listOf("ктж", "bilet.railways", "aviata", "авиата", "booking.com", "airbnb")),

            // Cashback income
            KzBrand("Cashback", SystemCategoryIds.CASHBACK, listOf("кешбэк", "кэшбэк", "cashback", "бонус за покупку")),
        )
    }
}
