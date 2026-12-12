package com.example.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.example.R
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.persistence.WidgetSnapshot
import com.moneymanager.core.persistence.WidgetSnapshotStore

/**
 * Single-Writer Glance AppWidget:
 * Strictly reads ONLY `filesDir/widget-snapshot.json` via `WidgetSnapshotStore`
 * and NEVER opens Room or SQLite directly!
 */
class NetWorthGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(SMALL_SIZE, MEDIUM_SIZE)
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = WidgetSnapshotStore(context.filesDir).read() ?: WidgetSnapshot()
        provideContent {
            GlanceTheme {
                WidgetContent(context = context, snapshot = snapshot)
            }
        }
    }

    @Composable
    private fun WidgetContent(
        context: Context,
        snapshot: WidgetSnapshot,
    ) {
        val size = LocalSize.current
        val isMedium = size.width >= 220.dp
        val bg = ColorProvider(Color(0xFF0E1726))
        val surface = ColorProvider(Color(0xFF1A2538))
        val primary = ColorProvider(Color(0xFF34D399))
        val textPrimary = ColorProvider(Color(0xFFF8FAFC))
        val textSecondary = ColorProvider(Color(0xFF94A3B8))

        val netWorthStr = MoneyFormatting.format(
            amountMinor = snapshot.netWorthMinor,
            currencyCode = snapshot.baseCurrencyCode,
            stripZeroDecimals = true,
            masked = snapshot.isMasked,
        )
        val expenseStr = MoneyFormatting.format(
            amountMinor = snapshot.monthExpenseMinor,
            currencyCode = snapshot.baseCurrencyCode,
            stripZeroDecimals = true,
            masked = snapshot.isMasked,
        )

        val quickAddIntent = Intent(Intent.ACTION_VIEW, Uri.parse("moneymanager://quick-add")).apply {
            setPackage(context.packageName)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val aiIntent = Intent(Intent.ACTION_VIEW, Uri.parse("moneymanager://ai")).apply {
            setPackage(context.packageName)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(bg)
                .cornerRadius(20.dp)
                .padding(14.dp),
        ) {
            Text(
                text = context.getString(R.string.overview_net_worth),
                style = TextStyle(color = textSecondary, fontSize = 11.sp),
            )
            Spacer(modifier = GlanceModifier.height(2.dp))
            Text(
                text = netWorthStr,
                style = TextStyle(
                    color = textPrimary,
                    fontSize = if (isMedium) 22.sp else 18.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
            Spacer(modifier = GlanceModifier.height(4.dp))
            Text(
                text = "${context.getString(R.string.overview_expense)}: $expenseStr",
                style = TextStyle(color = textSecondary, fontSize = 11.sp),
                maxLines = 1,
            )

            if (isMedium && snapshot.topAccounts.isNotEmpty()) {
                Spacer(modifier = GlanceModifier.height(8.dp))
                snapshot.topAccounts.take(2).forEach { acc ->
                    val bal = MoneyFormatting.format(
                        amountMinor = acc.balanceMinor,
                        currencyCode = acc.currencyCode,
                        stripZeroDecimals = true,
                        masked = snapshot.isMasked,
                    )
                    Row(
                        modifier = GlanceModifier.fillMaxWidth().padding(vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = acc.name,
                            style = TextStyle(color = textSecondary, fontSize = 11.sp),
                            modifier = GlanceModifier.defaultWeight(),
                            maxLines = 1,
                        )
                        Text(
                            text = bal,
                            style = TextStyle(color = textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                            maxLines = 1,
                        )
                    }
                }
            }

            Spacer(modifier = GlanceModifier.defaultWeight())

            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .background(primary)
                        .cornerRadius(12.dp)
                        .clickable(actionStartActivity(quickAddIntent))
                        .padding(vertical = 8.dp, horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "+ ${context.getString(R.string.widget_quick_add)}",
                        style = TextStyle(
                            color = ColorProvider(Color(0xFF022C22)),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
                Spacer(modifier = GlanceModifier.width(8.dp))
                Row(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .background(surface)
                        .cornerRadius(12.dp)
                        .clickable(actionStartActivity(aiIntent))
                        .padding(vertical = 8.dp, horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "✨ ${context.getString(R.string.widget_ask_ai)}",
                        style = TextStyle(
                            color = textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }

    companion object {
        private val SMALL_SIZE = DpSize(140.dp, 110.dp)
        private val MEDIUM_SIZE = DpSize(250.dp, 140.dp)
    }
}

class NetWorthGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NetWorthGlanceWidget()
}
