package com.moneymanager.core.services

import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ExchangeRateRecord
import com.moneymanager.core.domain.RateSource
import com.moneymanager.core.persistence.AppSettingEntity
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.toEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

data class FxSyncSummary(
    val updatedCount: Int,
    val skippedBecauseFresh: Boolean,
    val sourcesSucceeded: List<String>,
    val errorMessage: String? = null,
)

class FxRateSyncService(
    private val db: MoneyManagerDatabase,
    private val httpClient: OkHttpClient = defaultClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun syncIfStale(force: Boolean = false): FxSyncSummary = withContext(Dispatchers.IO) {
        if (!force) {
            val autoRefresh = db.appSettingDao().getValue(AppSettingKeys.FX_AUTO_REFRESH)?.toBooleanStrictOrNull() ?: true
            if (!autoRefresh) {
                return@withContext FxSyncSummary(0, skippedBecauseFresh = true, emptyList())
            }
            val lastSyncIso = db.appSettingDao().getValue(AppSettingKeys.LAST_FX_SYNC_AT)
            if (!lastSyncIso.isNullOrBlank()) {
                val lastInstant = runCatching { DateFormatting.parseUtcIso(lastSyncIso) }.getOrNull()
                if (lastInstant != null && Duration.between(lastInstant, Instant.now()).toHours() < 24) {
                    return@withContext FxSyncSummary(0, skippedBecauseFresh = true, emptyList())
                }
            }
        }

        val supportedCodes = db.currencyDao().getAll().map { it.code }.toSet()
        val nowIso = DateFormatting.nowUtcIso()
        val today = DateFormatting.formatLocalDate(DateFormatting.todayUtc())
        val collected = mutableListOf<ExchangeRateRecord>()
        val succeeded = mutableListOf<String>()
        val errors = mutableListOf<String>()

        runCatching {
            val xml = fetchUrl(NBK_RATES_URL)
            val nbkRates = parseNbkXml(xml, supportedCodes, today, nowIso)
            if (nbkRates.isNotEmpty()) {
                collected.addAll(nbkRates)
                succeeded.add("NBK")
            }
        }.onFailure { errors.add("NBK: ${it.message}") }

        runCatching {
            val body = fetchUrl(FRANKFURTER_USD_URL)
            val ecbRates = parseFrankfurterJson(body, supportedCodes, today, nowIso)
            if (ecbRates.isNotEmpty()) {
                collected.addAll(ecbRates)
                succeeded.add("Frankfurter")
            }
        }.onFailure { errors.add("Frankfurter: ${it.message}") }

        if (collected.isNotEmpty()) {
            db.exchangeRateDao().upsertAll(collected.map { it.toEntity() })
            db.appSettingDao().upsert(AppSettingEntity(AppSettingKeys.LAST_FX_SYNC_AT, nowIso, nowIso))
        }

        FxSyncSummary(
            updatedCount = collected.size,
            skippedBecauseFresh = false,
            sourcesSucceeded = succeeded,
            errorMessage = if (collected.isEmpty()) errors.joinToString("; ") else null,
        )
    }

    fun parseNbkXml(
        xml: String,
        supportedCodes: Set<String> = CurrencyCode.defaultCurrencies.map { it.code }.toSet(),
        effectiveDate: String = DateFormatting.formatLocalDate(DateFormatting.todayUtc()),
        updatedAt: String = DateFormatting.nowUtcIso(),
    ): List<ExchangeRateRecord> {
        val result = mutableListOf<ExchangeRateRecord>()
        val itemRegex = Regex("<item>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val titleRegex = Regex("<title>\\s*([A-Z]{3})\\s*</title>", RegexOption.IGNORE_CASE)
        val descRegex = Regex("<description>\\s*([0-9.,]+)\\s*</description>", RegexOption.IGNORE_CASE)
        val quantRegex = Regex("<quant>\\s*([0-9]+)\\s*</quant>", RegexOption.IGNORE_CASE)

        for (match in itemRegex.findAll(xml)) {
            val block = match.groupValues[1]
            val code = titleRegex.find(block)?.groupValues?.get(1)?.uppercase() ?: continue
            if (code !in supportedCodes || code == CurrencyCode.KZT) continue

            val rawRate = descRegex.find(block)?.groupValues?.get(1)?.replace(",", ".") ?: continue
            val rawQuant = quantRegex.find(block)?.groupValues?.get(1) ?: "1"

            val rateDec = rawRate.toBigDecimalOrNull() ?: continue
            val quantDec = rawQuant.toBigDecimalOrNull() ?: BigDecimal.ONE
            if (rateDec <= BigDecimal.ZERO || quantDec <= BigDecimal.ZERO) continue

            val unitRate = rateDec.divide(quantDec, 6, RoundingMode.HALF_EVEN)
            val rateMicros = unitRate.movePointRight(6)
                .setScale(0, RoundingMode.HALF_EVEN)
                .longValueExact()

            if (rateMicros > 0L) {
                result.add(
                    ExchangeRateRecord(
                        baseCurrency = code,
                        quoteCurrency = CurrencyCode.KZT,
                        rateMicros = rateMicros,
                        effectiveDate = effectiveDate,
                        source = RateSource.NBK,
                        updatedAt = updatedAt,
                    )
                )
            }
        }
        return result
    }

    fun parseFrankfurterJson(
        body: String,
        supportedCodes: Set<String> = CurrencyCode.defaultCurrencies.map { it.code }.toSet(),
        fallbackDate: String = DateFormatting.formatLocalDate(DateFormatting.todayUtc()),
        updatedAt: String = DateFormatting.nowUtcIso(),
    ): List<ExchangeRateRecord> {
        val root = json.parseToJsonElement(body).jsonObject
        val base = root["base"]?.jsonPrimitive?.content?.uppercase() ?: CurrencyCode.USD
        if (base !in supportedCodes) return emptyList()
        val effectiveDate = root["date"]?.jsonPrimitive?.content ?: fallbackDate
        val ratesObj: JsonObject = root["rates"]?.jsonObject ?: return emptyList()

        val result = mutableListOf<ExchangeRateRecord>()
        for ((quoteRaw, elem) in ratesObj) {
            val quote = quoteRaw.uppercase()
            if (quote !in supportedCodes || quote == base) continue
            val rateDec = elem.jsonPrimitive.content.toBigDecimalOrNull() ?: continue
            if (rateDec <= BigDecimal.ZERO) continue
            val rateMicros = rateDec.movePointRight(6)
                .setScale(0, RoundingMode.HALF_EVEN)
                .longValueExact()
            if (rateMicros > 0L) {
                result.add(
                    ExchangeRateRecord(
                        baseCurrency = base,
                        quoteCurrency = quote,
                        rateMicros = rateMicros,
                        effectiveDate = effectiveDate,
                        source = RateSource.ECB,
                        updatedAt = updatedAt,
                    )
                )
            }
        }
        return result
    }

    private fun fetchUrl(url: String): String {
        val request = Request.Builder().url(url).get().build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("HTTP ${response.code}")
            }
            return response.body?.string().orEmpty()
        }
    }

    companion object {
        const val NBK_RATES_URL = "https://nationalbank.kz/rss/rates_all.xml"
        const val FRANKFURTER_USD_URL = "https://api.frankfurter.app/latest?from=USD"

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
