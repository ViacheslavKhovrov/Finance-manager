package com.moneymanager.core.services

import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.ExchangeRateRecord
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.toDomain
import java.math.BigDecimal
import java.math.RoundingMode

data class FxConversionResult(
    val convertedMinor: Long,
    val rateMicros: Long,
    val isInferred: Boolean,
)

class FxConverter(private val db: MoneyManagerDatabase? = null) {

    suspend fun convert(
        amountMinor: Long,
        fromCurrency: String,
        toCurrency: String,
    ): FxConversionResult {
        if (fromCurrency.equals(toCurrency, ignoreCase = true)) {
            return FxConversionResult(amountMinor, MICROS_SCALE_LONG, isInferred = false)
        }
        val database = db ?: return FxConversionResult(amountMinor, MICROS_SCALE_LONG, isInferred = true)
        val rates = database.exchangeRateDao().getAll().map { it.toDomain() }
        val currencies = database.currencyDao().getAll().associate { it.code to it.minorUnitExponent }
        return convertUsingRates(
            amountMinor = amountMinor,
            fromCurrency = fromCurrency,
            toCurrency = toCurrency,
            rates = rates,
            fromExponent = currencies[fromCurrency] ?: CurrencyCode.exponentFor(fromCurrency),
            toExponent = currencies[toCurrency] ?: CurrencyCode.exponentFor(toCurrency),
        )
    }

    fun convertUsingRates(
        amountMinor: Long,
        fromCurrency: String,
        toCurrency: String,
        rates: List<ExchangeRateRecord>,
        fromExponent: Int = CurrencyCode.exponentFor(fromCurrency),
        toExponent: Int = CurrencyCode.exponentFor(toCurrency),
    ): FxConversionResult {
        val from = fromCurrency.uppercase()
        val to = toCurrency.uppercase()
        if (from == to) {
            return FxConversionResult(amountMinor, MICROS_SCALE_LONG, isInferred = false)
        }

        val latestByPair = latestRatesByPair(rates)
        val resolved = resolveRateMicros(from, to, latestByPair)
            ?: return FxConversionResult(
                convertedMinor = convertMinorAmount(
                    amountMinor = amountMinor,
                    rateMicros = MICROS_SCALE_LONG,
                    fromExponent = fromExponent,
                    toExponent = toExponent,
                ),
                rateMicros = MICROS_SCALE_LONG,
                isInferred = true,
            )

        val converted = convertMinorAmount(
            amountMinor = amountMinor,
            rateMicros = resolved.first,
            fromExponent = fromExponent,
            toExponent = toExponent,
        )
        return FxConversionResult(
            convertedMinor = converted,
            rateMicros = resolved.first,
            isInferred = resolved.second,
        )
    }

    fun convertMinorAmount(
        amountMinor: Long,
        rateMicros: Long,
        fromExponent: Int = 2,
        toExponent: Int = 2,
    ): Long {
        if (amountMinor == 0L) return 0L
        require(rateMicros > 0L) { "rateMicros must be positive: $rateMicros" }
        val fromMajor = BigDecimal.valueOf(amountMinor, fromExponent.coerceIn(0, 8))
        val rateDecimal = BigDecimal.valueOf(rateMicros, 6)
        val toMajor = fromMajor.multiply(rateDecimal)
        return toMajor.movePointRight(toExponent.coerceIn(0, 8))
            .setScale(0, RoundingMode.HALF_EVEN)
            .longValueExact()
    }

    fun resolveRateMicros(
        fromCurrency: String,
        toCurrency: String,
        latestByPair: Map<Pair<String, String>, Long>,
    ): Pair<Long, Boolean>? {
        val from = fromCurrency.uppercase()
        val to = toCurrency.uppercase()
        if (from == to) return MICROS_SCALE_LONG to false

        // 1. Direct lookup
        latestByPair[from to to]?.let { return it to false }

        // 2. Inverse lookup
        latestByPair[to to from]?.let { inverseMicros ->
            val inverted = invertRateMicros(inverseMicros)
            if (inverted > 0L) return inverted to true
        }

        // 3. Triangulation via KZT or USD (or any common pivot)
        val pivots = listOf(CurrencyCode.KZT, CurrencyCode.USD, CurrencyCode.EUR)
        for (pivot in pivots) {
            if (pivot == from || pivot == to) continue
            val leg1 = directOrInverse(from, pivot, latestByPair) ?: continue
            val leg2 = directOrInverse(pivot, to, latestByPair) ?: continue
            val combined = multiplyRates(leg1, leg2)
            if (combined > 0L) return combined to true
        }

        // 4. USD stablecoin parity fallback (USDT ~= USD when no explicit USDT rate exists)
        if (from == CurrencyCode.USDT) {
            if (to == CurrencyCode.USD) return MICROS_SCALE_LONG to true
            resolveRateMicros(CurrencyCode.USD, to, latestByPair)?.let { (rate, _) ->
                return rate to true
            }
        }
        if (to == CurrencyCode.USDT) {
            if (from == CurrencyCode.USD) return MICROS_SCALE_LONG to true
            resolveRateMicros(from, CurrencyCode.USD, latestByPair)?.let { (rate, _) ->
                return rate to true
            }
        }
        return null
    }

    private fun directOrInverse(
        from: String,
        to: String,
        latestByPair: Map<Pair<String, String>, Long>,
    ): Long? {
        latestByPair[from to to]?.let { return it }
        latestByPair[to to from]?.let { return invertRateMicros(it) }
        return null
    }

    private fun invertRateMicros(rateMicros: Long): Long {
        if (rateMicros <= 0L) return 0L
        val rate = BigDecimal.valueOf(rateMicros, 6)
        val inv = BigDecimal.ONE.divide(rate, 6, RoundingMode.HALF_EVEN)
        return inv.movePointRight(6).setScale(0, RoundingMode.HALF_EVEN).longValueExact().coerceAtLeast(1L)
    }

    private fun multiplyRates(rate1Micros: Long, rate2Micros: Long): Long {
        val r1 = BigDecimal.valueOf(rate1Micros, 6)
        val r2 = BigDecimal.valueOf(rate2Micros, 6)
        return r1.multiply(r2)
            .movePointRight(6)
            .setScale(0, RoundingMode.HALF_EVEN)
            .longValueExact()
            .coerceAtLeast(1L)
    }

    private fun latestRatesByPair(rates: List<ExchangeRateRecord>): Map<Pair<String, String>, Long> {
        val sorted = rates.sortedByDescending { it.effectiveDate }
        val map = LinkedHashMap<Pair<String, String>, Long>()
        for (r in sorted) {
            val key = r.baseCurrency.uppercase() to r.quoteCurrency.uppercase()
            if (key !in map && r.rateMicros > 0L) {
                map[key] = r.rateMicros
            }
        }
        return map
    }

    companion object {
        const val MICROS_SCALE_LONG = 1_000_000L
    }
}
