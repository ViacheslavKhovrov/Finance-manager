package com.example.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.moneymanager.core.domain.BankProvider

object AppTheme {
    // Brand palette (Kazakhstan banks + semantic finance tokens)
    val KaspiRed = Color(0xFFF14635)
    val FreedomGreen = Color(0xFF2EAB3F)
    val HalykEmerald = Color(0xFF00805F)
    val CashGreen = Color(0xFF30D158)
    val AccentBlue = Color(0xFF0A84FF)

    val IncomeGreen = Color(0xFF1F9D55)
    val IncomeGreenDark = Color(0xFF34D399)
    val WarningAmber = Color(0xFFD97706)
    val WarningAmberDark = Color(0xFFFBBF24)
    val DangerRed = Color(0xFFDC2626)
    val DangerRedDark = Color(0xFFF87171)

    // Spacing tokens (8dp grid)
    val SpacingXs = 4.dp
    val SpacingSm = 8.dp
    val SpacingMd = 16.dp
    val SpacingLg = 24.dp
    val SpacingXl = 32.dp

    // Corner radii
    val RadiusSm = 12.dp
    val RadiusMd = 18.dp
    val RadiusLg = 24.dp

    val DisplayFontFamily = FontFamily(
        Font(R.font.plus_jakarta_sans, FontWeight.Normal),
        Font(R.font.plus_jakarta_sans, FontWeight.Medium),
        Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
        Font(R.font.plus_jakarta_sans, FontWeight.Bold),
    )

    val BodyFontFamily = FontFamily(
        Font(R.font.inter, FontWeight.Normal),
        Font(R.font.inter, FontWeight.Medium),
        Font(R.font.inter, FontWeight.SemiBold),
        Font(R.font.inter, FontWeight.Bold),
    )

    val LightColors = lightColorScheme(
        primary = Color(0xFF0F6B54),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFD2F4E8),
        onPrimaryContainer = Color(0xFF042B20),
        secondary = Color(0xFF1E3A5F),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD9E6F7),
        onSecondaryContainer = Color(0xFF0B1C33),
        tertiary = Color(0xFFB45309),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFEF3C7),
        onTertiaryContainer = Color(0xFF451A03),
        background = Color(0xFFF5F7F9),
        onBackground = Color(0xFF0F172A),
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF0F172A),
        surfaceVariant = Color(0xFFE9EEF3),
        onSurfaceVariant = Color(0xFF475569),
        outline = Color(0xFFCBD5E1),
        outlineVariant = Color(0xFFE2E8F0),
        error = DangerRed,
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFEE2E2),
        onErrorContainer = Color(0xFF7F1D1D),
    )

    val DarkColors = darkColorScheme(
        primary = Color(0xFF34D399),
        onPrimary = Color(0xFF022C22),
        primaryContainer = Color(0xFF0B4635),
        onPrimaryContainer = Color(0xFFA7F3D0),
        secondary = Color(0xFF60A5FA),
        onSecondary = Color(0xFF08203E),
        secondaryContainer = Color(0xFF172D4A),
        onSecondaryContainer = Color(0xFFDBEAFE),
        tertiary = Color(0xFFFBBF24),
        onTertiary = Color(0xFF3B2100),
        tertiaryContainer = Color(0xFF4A3107),
        onTertiaryContainer = Color(0xFFFEF3C7),
        background = Color(0xFF0B111C),
        onBackground = Color(0xFFF1F5F9),
        surface = Color(0xFF131C2B),
        onSurface = Color(0xFFF1F5F9),
        surfaceVariant = Color(0xFF1C273A),
        onSurfaceVariant = Color(0xFF94A3B8),
        outline = Color(0xFF334155),
        outlineVariant = Color(0xFF1E293B),
        error = DangerRedDark,
        onError = Color(0xFF450A0A),
        errorContainer = Color(0xFF5C1515),
        onErrorContainer = Color(0xFFFECACA),
    )

    val AppTypography = Typography(
        displaySmall = TextStyle(
            fontFamily = DisplayFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 34.sp,
            lineHeight = 40.sp,
            letterSpacing = (-0.5).sp,
            fontFeatureSettings = "tnum",
        ),
        headlineMedium = TextStyle(
            fontFamily = DisplayFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 26.sp,
            lineHeight = 32.sp,
            fontFeatureSettings = "tnum",
        ),
        headlineSmall = TextStyle(
            fontFamily = DisplayFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 21.sp,
            lineHeight = 28.sp,
        ),
        titleLarge = TextStyle(
            fontFamily = DisplayFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 19.sp,
            lineHeight = 26.sp,
        ),
        titleMedium = TextStyle(
            fontFamily = BodyFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            lineHeight = 22.sp,
        ),
        titleSmall = TextStyle(
            fontFamily = BodyFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
        bodyLarge = TextStyle(
            fontFamily = BodyFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 15.sp,
            lineHeight = 22.sp,
        ),
        bodyMedium = TextStyle(
            fontFamily = BodyFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
        labelLarge = TextStyle(
            fontFamily = BodyFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
        labelMedium = TextStyle(
            fontFamily = BodyFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontFeatureSettings = "tnum",
        ),
    )

    val AppShapes = Shapes(
        small = RoundedCornerShape(RadiusSm),
        medium = RoundedCornerShape(RadiusMd),
        large = RoundedCornerShape(RadiusLg),
    )

    fun bankColor(provider: BankProvider): Color = when (provider) {
        BankProvider.KASPI -> KaspiRed
        BankProvider.FREEDOM -> FreedomGreen
        BankProvider.HALYK -> HalykEmerald
        BankProvider.NONE -> CashGreen
        BankProvider.OTHER -> AccentBlue
    }

    fun parseColorHex(hex: String?, fallback: Color = AccentBlue): Color {
        if (hex.isNullOrBlank()) return fallback
        return runCatching {
            Color(android.graphics.Color.parseColor(hex))
        }.getOrDefault(fallback)
    }

    @Composable
    fun incomeColor(): Color = if (LocalIsDarkTheme.current) IncomeGreenDark else IncomeGreen

    @Composable
    fun warningColor(): Color = if (LocalIsDarkTheme.current) WarningAmberDark else WarningAmber
}

val LocalIsDarkTheme = compositionLocalOf { false }

@Composable
fun MoneyManagerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalIsDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = if (darkTheme) AppTheme.DarkColors else AppTheme.LightColors,
            typography = AppTheme.AppTypography,
            shapes = AppTheme.AppShapes,
            content = content,
        )
    }
}
