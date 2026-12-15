package com.moneymanager.core.domain

import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

@Serializable
data class Money(
    val amountMinor: Long,
    val currencyCode: String,
) {
    operator fun plus(other: Money): Money {
        require(currencyCode == other.currencyCode) {
            "Cannot add Money of different currencies: $currencyCode vs ${other.currencyCode}"
        }
        return Money(Math.addExact(amountMinor, other.amountMinor), currencyCode)
    }

    operator fun minus(other: Money): Money {
        require(currencyCode == other.currencyCode) {
            "Cannot subtract Money of different currencies: $currencyCode vs ${other.currencyCode}"
        }
        return Money(Math.subtractExact(amountMinor, other.amountMinor), currencyCode)
    }

    operator fun unaryMinus(): Money = Money(Math.negateExact(amountMinor), currencyCode)
}

object CurrencyCode {
    const val KZT = "KZT"
    const val USD = "USD"
    const val EUR = "EUR"
    const val RUB = "RUB"
    const val TRY = "TRY"
    const val AED = "AED"
    const val CNY = "CNY"
    const val JPY = "JPY"
    const val THB = "THB"
    const val GBP = "GBP"
    const val BTC = "BTC"
    const val ETH = "ETH"
    const val USDT = "USDT"

    val defaultCurrencies: List<CurrencyRecord> = listOf(
        CurrencyRecord(code = KZT, symbol = "₸", name = "Kazakhstani Tenge", minorUnitExponent = 2),
        CurrencyRecord(code = USD, symbol = "$", name = "US Dollar", minorUnitExponent = 2),
        CurrencyRecord(code = EUR, symbol = "€", name = "Euro", minorUnitExponent = 2),
        CurrencyRecord(code = RUB, symbol = "₽", name = "Russian Ruble", minorUnitExponent = 2),
        CurrencyRecord(code = TRY, symbol = "₺", name = "Turkish Lira", minorUnitExponent = 2),
        CurrencyRecord(code = AED, symbol = "د.إ", name = "UAE Dirham", minorUnitExponent = 2),
        CurrencyRecord(code = CNY, symbol = "¥", name = "Chinese Yuan", minorUnitExponent = 2),
    )

    val extraKnownCurrencies: List<CurrencyRecord> = listOf(
        CurrencyRecord(code = JPY, symbol = "¥", name = "Japanese Yen", minorUnitExponent = 0),
        CurrencyRecord(code = THB, symbol = "฿", name = "Thai Baht", minorUnitExponent = 2),
        CurrencyRecord(code = GBP, symbol = "£", name = "British Pound", minorUnitExponent = 2),
        CurrencyRecord(code = BTC, symbol = "₿", name = "Bitcoin", minorUnitExponent = 8),
        CurrencyRecord(code = ETH, symbol = "Ξ", name = "Ethereum", minorUnitExponent = 8),
        CurrencyRecord(code = USDT, symbol = "USDT", name = "Tether USD", minorUnitExponent = 2),
    )

    private val byCode: Map<String, CurrencyRecord> =
        (defaultCurrencies + extraKnownCurrencies).associateBy { it.code }

    fun recordFor(code: String): CurrencyRecord {
        val upper = code.uppercase(Locale.ROOT)
        return byCode[upper] ?: CurrencyRecord(code = upper, symbol = upper, name = upper, minorUnitExponent = 2)
    }

    fun symbolFor(code: String): String = byCode[code.uppercase(Locale.ROOT)]?.symbol ?: code

    fun exponentFor(code: String): Int = byCode[code.uppercase(Locale.ROOT)]?.minorUnitExponent ?: 2
}

@Serializable
data class CurrencyRecord(
    val code: String,
    val symbol: String,
    val name: String,
    val minorUnitExponent: Int = 2,
)

object MoneyFormatting {
    private val prefixCurrencies = setOf(CurrencyCode.USD, CurrencyCode.EUR, CurrencyCode.CNY)
    private val thousand = BigDecimal(1_000)
    private val million = BigDecimal(1_000_000)
    private val billion = BigDecimal(1_000_000_000)

    fun minorToMajor(amountMinor: Long, exponent: Int): BigDecimal {
        val safeExp = exponent.coerceIn(0, 8)
        return BigDecimal.valueOf(amountMinor, safeExp)
    }

    fun majorToMinor(major: BigDecimal, exponent: Int): Long {
        val safeExp = exponent.coerceIn(0, 8)
        return major.movePointRight(safeExp)
            .setScale(0, RoundingMode.HALF_EVEN)
            .longValueExact()
    }

    private val commaThousandsRegex = Regex("""^-?\d{1,3}(,\d{3})+$""")

    fun parseMajorToMinor(rawInput: String, exponent: Int = 2): Long? {
        val noSpaces = rawInput
            .replace("\u00A0", "")
            .replace("\u202F", "")
            .replace("\u2009", "")
            .replace(" ", "")
            .trim()
        if (noSpaces.isEmpty()) return null
        val cleaned = when {
            noSpaces.contains(',') && noSpaces.contains('.') -> {
                if (noSpaces.lastIndexOf('.') > noSpaces.lastIndexOf(',')) {
                    noSpaces.replace(",", "")
                } else {
                    noSpaces.replace(".", "").replace(",", ".")
                }
            }
            commaThousandsRegex.matches(noSpaces) -> noSpaces.replace(",", "")
            else -> noSpaces.replace(",", ".")
        }
        val decimal = cleaned.toBigDecimalOrNull() ?: return null
        return runCatching { majorToMinor(decimal, exponent) }.getOrNull()
    }

    fun format(
        amountMinor: Long,
        currencyCode: String,
        exponent: Int = CurrencyCode.exponentFor(currencyCode),
        symbol: String = CurrencyCode.symbolFor(currencyCode),
        showPlusSign: Boolean = false,
        stripZeroDecimals: Boolean = false,
        masked: Boolean = false,
    ): String {
        if (masked) {
            return if (currencyCode in prefixCurrencies) "$symbol••••" else "•••• $symbol"
        }

        val isNegative = amountMinor < 0L
        val absMinor = if (amountMinor == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(amountMinor)
        val safeExp = exponent.coerceIn(0, 8)
        val major = BigDecimal.valueOf(absMinor, safeExp)

        val hasFractional = safeExp > 0 && major.remainder(BigDecimal.ONE).compareTo(BigDecimal.ZERO) != 0
        val fractionDigits = when {
            safeExp == 0 -> 0
            stripZeroDecimals && !hasFractional -> 0
            stripZeroDecimals && safeExp > 2 -> major.stripTrailingZeros().scale().coerceIn(0, safeExp)
            else -> safeExp
        }

        val symbols = DecimalFormatSymbols(Locale.US).apply {
            groupingSeparator = ' '
            decimalSeparator = if (currencyCode == CurrencyCode.KZT || currencyCode == CurrencyCode.RUB) ',' else '.'
        }
        val pattern = buildString {
            append("#,##0")
            if (fractionDigits > 0) {
                append('.')
                repeat(fractionDigits) { append('0') }
            }
        }
        val formatter = DecimalFormat(pattern, symbols).apply {
            roundingMode = RoundingMode.HALF_EVEN
        }
        val formattedNumber = formatter.format(major)
        val sign = when {
            isNegative -> "−"
            showPlusSign && amountMinor > 0L -> "+"
            else -> ""
        }

        return if (currencyCode in prefixCurrencies) {
            "$sign$symbol$formattedNumber"
        } else {
            "$sign$formattedNumber $symbol"
        }
    }

    fun formatCompact(
        amountMinor: Long,
        currencyCode: String,
        exponent: Int = CurrencyCode.exponentFor(currencyCode),
        symbol: String = CurrencyCode.symbolFor(currencyCode),
    ): String {
        val isNegative = amountMinor < 0L
        val absMinor = if (amountMinor == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(amountMinor)
        val major = BigDecimal.valueOf(absMinor, exponent.coerceIn(0, 8))
        val sign = if (isNegative) "−" else ""

        val (scaled, suffix) = when {
            major >= billion -> major.divide(billion, 1, RoundingMode.HALF_EVEN) to "B"
            major >= million -> major.divide(million, 1, RoundingMode.HALF_EVEN) to "M"
            major >= thousand -> major.divide(thousand, 1, RoundingMode.HALF_EVEN) to "K"
            else -> major.setScale(0, RoundingMode.HALF_EVEN) to ""
        }
        val cleanNum = scaled.stripTrailingZeros().toPlainString()
        return if (currencyCode in prefixCurrencies) {
            "$sign$symbol$cleanNum$suffix"
        } else {
            "$sign$cleanNum$suffix $symbol"
        }
    }

    fun evaluateCalculatorExpression(expression: String, exponent: Int = 2): Long? {
        val normalized = expression
            .replace("×", "*")
            .replace("÷", "/")
            .replace("−", "-")
            .replace(",", ".")
            .replace(" ", "")
            .trim()
        if (normalized.isEmpty()) return null

        val tokens = tokenizeExpression(normalized) ?: return null
        if (tokens.isEmpty()) return null
        val result = evaluateTokens(tokens) ?: return null
        if (result < BigDecimal.ZERO) return null
        return runCatching { majorToMinor(result, exponent) }.getOrNull()
    }

    private fun tokenizeExpression(expr: String): List<String>? {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        for (i in expr.indices) {
            val ch = expr[i]
            when {
                ch.isDigit() || ch == '.' -> current.append(ch)
                ch == '+' || ch == '-' || ch == '*' || ch == '/' -> {
                    if (current.isEmpty() && ch == '-' && (tokens.isEmpty() || tokens.last() in setOf("+", "-", "*", "/"))) {
                        current.append(ch)
                    } else {
                        if (current.isNotEmpty()) {
                            tokens.add(current.toString())
                            current.clear()
                        }
                        if (tokens.isEmpty()) return null
                        if (tokens.last() in setOf("+", "-", "*", "/")) {
                            tokens[tokens.lastIndex] = ch.toString()
                        } else {
                            tokens.add(ch.toString())
                        }
                    }
                }
                else -> return null
            }
        }
        if (current.isNotEmpty()) {
            tokens.add(current.toString())
        }
        while (tokens.isNotEmpty() && tokens.last() in setOf("+", "-", "*", "/")) {
            tokens.removeAt(tokens.lastIndex)
        }
        return tokens
    }

    private fun evaluateTokens(tokens: List<String>): BigDecimal? {
        val numbers = mutableListOf<BigDecimal>()
        val ops = mutableListOf<String>()
        var i = 0
        val firstNum = tokens[0].toBigDecimalOrNull() ?: return null
        numbers.add(firstNum)
        i = 1
        while (i + 1 < tokens.size) {
            val op = tokens[i]
            val rhs = tokens[i + 1].toBigDecimalOrNull() ?: return null
            if (op == "*" || op == "/") {
                val lhs = numbers.removeAt(numbers.lastIndex)
                val computed = if (op == "*") {
                    lhs.multiply(rhs)
                } else {
                    if (rhs.compareTo(BigDecimal.ZERO) == 0) return null
                    lhs.divide(rhs, 8, RoundingMode.HALF_EVEN)
                }
                numbers.add(computed)
            } else {
                ops.add(op)
                numbers.add(rhs)
            }
            i += 2
        }
        var acc = numbers[0]
        for (idx in ops.indices) {
            val rhs = numbers[idx + 1]
            acc = if (ops[idx] == "+") acc.add(rhs) else acc.subtract(rhs)
        }
        return acc
    }
}
