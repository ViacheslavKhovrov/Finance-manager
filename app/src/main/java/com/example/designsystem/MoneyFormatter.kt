package com.example.designsystem

import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.MoneyFormatting

/**
 * Thin UI delegate to core `MoneyFormatting` (100% Long/BigDecimal, zero Double/Float).
 */
object MoneyFormatter {
    fun format(
        amountMinor: Long,
        currencyCode: String,
        showPlusSign: Boolean = false,
        stripZeroDecimals: Boolean = true,
        masked: Boolean = false,
    ): String = MoneyFormatting.format(
        amountMinor = amountMinor,
        currencyCode = currencyCode,
        exponent = CurrencyCode.exponentFor(currencyCode),
        symbol = CurrencyCode.symbolFor(currencyCode),
        showPlusSign = showPlusSign,
        stripZeroDecimals = stripZeroDecimals,
        masked = masked,
    )

    fun formatCompact(amountMinor: Long, currencyCode: String): String =
        MoneyFormatting.formatCompact(amountMinor, currencyCode)
}
