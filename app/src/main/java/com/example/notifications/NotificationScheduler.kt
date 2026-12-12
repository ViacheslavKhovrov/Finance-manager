package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.MoneyManagerApplication
import com.example.R
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.MoneyFormatting
import java.time.LocalDate
import java.util.concurrent.TimeUnit

object NotificationScheduler {
    const val CHANNEL_BUDGETS = "mm_budget_alerts"
    const val CHANNEL_BILLS = "mm_bill_reminders"
    private const val WORK_NAME = "money_manager_alerts_worker"

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val budgetChannel = NotificationChannel(
            CHANNEL_BUDGETS,
            "Budget Alerts",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Alerts at 80% and 100% of monthly budget limits"
        }
        val billsChannel = NotificationChannel(
            CHANNEL_BILLS,
            "Upcoming Bills & Credit Cards",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Reminders for subscriptions, installments, and credit card due dates"
        }
        nm.createNotificationChannel(budgetChannel)
        nm.createNotificationChannel(billsChannel)
    }

    fun schedulePeriodicChecks(context: Context) {
        val request = PeriodicWorkRequestBuilder<FinanceAlertsWorker>(6, TimeUnit.HOURS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }
}

class FinanceAlertsWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? MoneyManagerApplication ?: return Result.success()
        val container = app.container
        if (!hasNotificationPermission(applicationContext)) return Result.success()

        val prefs = applicationContext.getSharedPreferences("mm_alert_dedup", Context.MODE_PRIVATE)
        val budgetAlertsOn = container.getSetting(AppSettingKeys.BUDGET_ALERTS_ENABLED)?.toBooleanStrictOrNull() ?: true
        val billAlertsOn = container.getSetting(AppSettingKeys.BILL_ALERTS_ENABLED)?.toBooleanStrictOrNull() ?: true

        val today = DateFormatting.todayUtc()
        val snapshot = container.analyticsService.buildFullSnapshot(today)

        if (budgetAlertsOn) {
            for (bp in snapshot.budgets) {
                val level = when {
                    bp.isExceeded -> 100
                    bp.isWarning -> 80
                    else -> null
                } ?: continue
                val dedupKey = "budget_${bp.budget.id}_${bp.periodKey}_$level"
                if (prefs.getBoolean(dedupKey, false)) continue

                val spentFmt = MoneyFormatting.format(bp.spentMinor, bp.budget.currencyCode, stripZeroDecimals = true)
                val limitFmt = MoneyFormatting.format(bp.effectiveLimitMinor, bp.budget.currencyCode, stripZeroDecimals = true)
                val title = if (level == 100) "${bp.budget.name}: 100% limit reached" else "${bp.budget.name}: ${bp.spentPct}% used"
                val body = "$spentFmt / $limitFmt"
                postNotification(
                    channelId = NotificationScheduler.CHANNEL_BUDGETS,
                    notificationId = dedupKey.hashCode(),
                    title = title,
                    body = body,
                )
                prefs.edit().putBoolean(dedupKey, true).apply()
            }
        }

        if (billAlertsOn) {
            val rulesById = container.database.recurringRuleDao().getAll().associateBy { it.id }
            for (bill in snapshot.upcomingBills14Days) {
                val notifyBefore = if (bill.isCreditCard) {
                    2L
                } else {
                    (rulesById[bill.id]?.notifyDaysBefore ?: 1).toLong()
                }
                if (bill.daysUntilDue in 0L..notifyBefore) {
                    val dedupKey = "bill_${bill.id}_${DateFormatting.formatLocalDate(bill.dueDate)}"
                    if (prefs.getBoolean(dedupKey, false)) continue
                    val amtFmt = MoneyFormatting.format(bill.amountMinor, bill.currencyCode, stripZeroDecimals = true)
                    val dueText = if (bill.daysUntilDue == 0L) "Today" else "In ${bill.daysUntilDue} d"
                    postNotification(
                        channelId = NotificationScheduler.CHANNEL_BILLS,
                        notificationId = dedupKey.hashCode(),
                        title = "${bill.title} ($dueText)",
                        body = amtFmt,
                    )
                    prefs.edit().putBoolean(dedupKey, true).apply()
                }
            }
        }

        return Result.success()
    }

    private fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun postNotification(
        channelId: String,
        notificationId: Int,
        title: String,
        body: String,
    ) {
        val intent = Intent(applicationContext, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            applicationContext,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            NotificationManagerCompat.from(applicationContext).notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission revoked at runtime
        }
    }
}
