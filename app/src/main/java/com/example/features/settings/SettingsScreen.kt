package com.example.features.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Rule
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.ImportExport
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.designsystem.AppTheme
import com.example.designsystem.EmptyStateCard
import com.example.designsystem.SectionHeader
import com.example.features.MainUiState
import com.example.notifications.NotificationCaptureMonitor
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.MatchType
import java.math.BigDecimal
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: MainUiState,
    onSetAppLanguage: (String) -> Unit,
    onSetThemeMode: (String) -> Unit,
    onSetBaseCurrency: (String) -> Unit,
    onSetFirstDayOfMonth: (Int) -> Unit,
    onSyncFxRates: () -> Unit,
    onSetFlag: (key: String, enabled: Boolean) -> Unit,
    onOpenMerchantRules: () -> Unit,
    onOpenImportExport: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onLoadDemoData: () -> Unit,
    onResetAllData: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showResetConfirm by remember { mutableStateOf(false) }
    var hasSystemNotificationAccess by remember {
        mutableStateOf(NotificationCaptureMonitor.isSystemAccessGranted(context))
    }
    var openedNotificationSettings by remember { mutableStateOf(false) }
    var pendingTestNotification by remember { mutableStateOf(false) }
    var testSampleCounter by remember { mutableIntStateOf(0) }
    var testSendFeedback by remember { mutableStateOf<String?>(null) }

    val isListenerConnected by NotificationCaptureMonitor.isServiceConnected.collectAsStateWithLifecycle()
    val lastCaptureEvent by NotificationCaptureMonitor.lastEvent.collectAsStateWithLifecycle()

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = NotificationCaptureMonitor.isSystemAccessGranted(context)
                hasSystemNotificationAccess = granted
                if (granted) {
                    NotificationCaptureMonitor.requestRebindIfPermitted(context)
                    if (openedNotificationSettings && !state.notificationCaptureEnabled) {
                        onSetFlag(AppSettingKeys.NOTIFICATION_CAPTURE_ENABLED, true)
                    }
                }
                openedNotificationSettings = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val testSentLabel = stringResource(R.string.settings_notif_test_sent)
    val testDeniedLabel = stringResource(R.string.settings_notif_test_post_denied)

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (pendingTestNotification) {
            pendingTestNotification = false
            if (granted) {
                val sent = NotificationCaptureMonitor.sendRealTestNotification(context, testSampleCounter++)
                testSendFeedback = if (sent) testSentLabel else testDeniedLabel
            } else {
                testSendFeedback = testDeniedLabel
            }
        }
    }

    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun triggerRealFreedomTestNotification() {
        if (!hasSystemNotificationAccess) {
            openedNotificationSettings = true
            runCatching {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            return
        }
        if (!state.notificationCaptureEnabled) {
            onSetFlag(AppSettingKeys.NOTIFICATION_CAPTURE_ENABLED, true)
        }
        NotificationCaptureMonitor.requestRebindIfPermitted(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasPostPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPostPermission) {
                pendingTestNotification = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        val sent = NotificationCaptureMonitor.sendRealTestNotification(context, testSampleCounter++)
        testSendFeedback = if (sent) testSentLabel else testDeniedLabel
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(AppTheme.SpacingMd),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
        ) {
            // General
            item {
                SectionHeader(title = stringResource(R.string.settings_general))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(AppTheme.SpacingMd),
                        verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Language,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = stringResource(R.string.settings_language),
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                            item {
                                FilterChip(
                                    selected = state.appLanguage == "ru",
                                    onClick = { onSetAppLanguage("ru") },
                                    label = { Text(stringResource(R.string.settings_language_ru)) },
                                    modifier = Modifier.testTag("settings_language_ru"),
                                )
                            }
                            item {
                                FilterChip(
                                    selected = state.appLanguage == "en",
                                    onClick = { onSetAppLanguage("en") },
                                    label = { Text(stringResource(R.string.settings_language_en)) },
                                    modifier = Modifier.testTag("settings_language_en"),
                                )
                            }
                            item {
                                FilterChip(
                                    selected = state.appLanguage == "system",
                                    onClick = { onSetAppLanguage("system") },
                                    label = { Text(stringResource(R.string.settings_language_system)) },
                                    modifier = Modifier.testTag("settings_language_system"),
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Brightness6,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = stringResource(R.string.settings_theme),
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                            item {
                                FilterChip(
                                    selected = state.themeMode == "light",
                                    onClick = { onSetThemeMode("light") },
                                    label = { Text(stringResource(R.string.settings_theme_light)) },
                                    modifier = Modifier.testTag("settings_theme_light"),
                                )
                            }
                            item {
                                FilterChip(
                                    selected = state.themeMode == "dark",
                                    onClick = { onSetThemeMode("dark") },
                                    label = { Text(stringResource(R.string.settings_theme_dark)) },
                                    modifier = Modifier.testTag("settings_theme_dark"),
                                )
                            }
                            item {
                                FilterChip(
                                    selected = state.themeMode == "system",
                                    onClick = { onSetThemeMode("system") },
                                    label = { Text(stringResource(R.string.settings_theme_system)) },
                                    modifier = Modifier.testTag("settings_theme_system"),
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.settings_base_currency),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                            items(CurrencyCode.defaultCurrencies, key = { it.code }) { currencyRecord ->
                                FilterChip(
                                    selected = state.baseCurrency == currencyRecord.code,
                                    onClick = { onSetBaseCurrency(currencyRecord.code) },
                                    label = { Text(currencyRecord.code) },
                                    modifier = Modifier.testTag("base_currency_${currencyRecord.code}"),
                                )
                            }
                        }

                        Column {
                            Text(
                                text = "${stringResource(R.string.settings_first_day)}: ${state.firstDayOfMonth}",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Slider(
                                value = state.firstDayOfMonth.toFloat(),
                                onValueChange = { onSetFirstDayOfMonth(it.roundToInt().coerceIn(1, 28)) },
                                valueRange = 1f..28f,
                                steps = 26,
                                modifier = Modifier.testTag("first_day_slider"),
                            )
                        }
                    }
                }
            }

            // Exchange Rates
            item {
                SectionHeader(title = stringResource(R.string.settings_fx_rates))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(AppTheme.SpacingMd),
                        verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                    ) {
                        val kztRates = state.exchangeRates.filter { it.quoteCurrency == CurrencyCode.KZT }.take(5)
                        kztRates.forEach { r ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "1 ${r.baseCurrency} → ${r.quoteCurrency}",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = "${BigDecimal.valueOf(r.rateMicros, 6).stripTrailingZeros().toPlainString()} (${r.source})",
                                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onSyncFxRates,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("sync_fx_rates_button"),
                        ) {
                            Icon(Icons.Rounded.CurrencyExchange, contentDescription = null)
                            Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                            Text(stringResource(R.string.settings_sync_rates))
                        }
                    }
                }
            }

            // Automation & Data
            item {
                SectionHeader(title = stringResource(R.string.settings_automation))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(modifier = Modifier.padding(vertical = AppTheme.SpacingXs)) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = AppTheme.SpacingMd, vertical = AppTheme.SpacingSm),
                            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(AppTheme.SpacingMd))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.settings_notification_capture),
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_notification_capture_desc),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = state.notificationCaptureEnabled,
                                    onCheckedChange = { enabled ->
                                        onSetFlag(AppSettingKeys.NOTIFICATION_CAPTURE_ENABLED, enabled)
                                        if (enabled && !hasSystemNotificationAccess) {
                                            openedNotificationSettings = true
                                            runCatching {
                                                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                            }
                                        }
                                    },
                                    modifier = Modifier.testTag("settings_notif_capture_switch"),
                                )
                            }

                            // Live Android Notification Access & Listener Connection Status
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.testTag("settings_notif_access_status"),
                                ) {
                                    Icon(
                                        imageVector = if (hasSystemNotificationAccess) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = if (hasSystemNotificationAccess) AppTheme.incomeColor() else AppTheme.warningColor(),
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = if (hasSystemNotificationAccess) {
                                            stringResource(R.string.settings_notif_access_granted)
                                        } else {
                                            stringResource(R.string.settings_notif_access_denied)
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (hasSystemNotificationAccess) AppTheme.incomeColor() else AppTheme.warningColor(),
                                    )
                                }

                                if (hasSystemNotificationAccess) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (isListenerConnected) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                                            contentDescription = null,
                                            tint = if (isListenerConnected) AppTheme.incomeColor() else AppTheme.warningColor(),
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = if (isListenerConnected) {
                                                stringResource(R.string.settings_notif_service_connected)
                                            } else {
                                                stringResource(R.string.settings_notif_service_waiting)
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }

                                if (lastCaptureEvent != null) {
                                    Text(
                                        text = stringResource(
                                            R.string.settings_notif_last_event,
                                            lastCaptureEvent!!.summary,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.testTag("settings_notif_last_event"),
                                    )
                                } else if (testSendFeedback != null) {
                                    Text(
                                        text = testSendFeedback!!,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingXs),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        openedNotificationSettings = true
                                        runCatching {
                                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("settings_open_notif_access_btn"),
                                ) {
                                    Text(text = stringResource(R.string.onboarding_enable_listener))
                                }
                                Button(
                                    onClick = { triggerRealFreedomTestNotification() },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("settings_test_freedom_notif_btn"),
                                ) {
                                    Text(text = stringResource(R.string.settings_notif_send_test))
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = AppTheme.SpacingSm)) {
                                    Text(
                                        text = stringResource(R.string.settings_notif_accept_test_apps),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_notif_accept_test_apps_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = state.notificationAcceptTestApps,
                                    onCheckedChange = { onSetFlag(AppSettingKeys.NOTIFICATION_ACCEPT_TEST_APPS, it) },
                                    modifier = Modifier.testTag("settings_notif_test_apps_switch"),
                                )
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }

                        SettingsNavRow(
                            icon = Icons.AutoMirrored.Rounded.Rule,
                            title = stringResource(R.string.settings_merchant_rules),
                            subtitle = "${state.merchantRules.size}",
                            onClick = onOpenMerchantRules,
                            tag = "settings_nav_rules",
                        )
                        SettingsNavRow(
                            icon = Icons.Rounded.ImportExport,
                            title = stringResource(R.string.settings_import_export),
                            subtitle = "PDF, CSV, SQLite, AES-256 JSON",
                            onClick = onOpenImportExport,
                            tag = "settings_nav_import_export",
                        )
                        SettingsNavRow(
                            icon = Icons.Rounded.AutoAwesome,
                            title = stringResource(R.string.settings_ai),
                            subtitle = state.aiMode.dbValue,
                            onClick = onOpenAiSettings,
                            tag = "settings_nav_ai",
                        )
                    }
                }
            }

            // Security & Alerts
            item {
                SectionHeader(title = stringResource(R.string.settings_security))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(AppTheme.SpacingMd),
                        verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                    ) {
                        SettingsSwitchRow(
                            icon = Icons.Rounded.Fingerprint,
                            title = stringResource(R.string.settings_biometric_lock),
                            checked = state.biometricLockEnabled,
                            onCheckedChange = { onSetFlag(AppSettingKeys.BIOMETRIC_LOCK, it) },
                            tag = "settings_biometric_switch",
                        )
                        SettingsSwitchRow(
                            icon = Icons.Rounded.NotificationsActive,
                            title = stringResource(R.string.settings_budget_alerts),
                            checked = state.budgetAlertsEnabled,
                            onCheckedChange = {
                                if (it) ensureNotificationPermission()
                                onSetFlag(AppSettingKeys.BUDGET_ALERTS_ENABLED, it)
                            },
                            tag = "settings_budget_alerts_switch",
                        )
                        SettingsSwitchRow(
                            icon = Icons.Rounded.NotificationsActive,
                            title = stringResource(R.string.settings_bill_alerts),
                            checked = state.billAlertsEnabled,
                            onCheckedChange = {
                                if (it) ensureNotificationPermission()
                                onSetFlag(AppSettingKeys.BILL_ALERTS_ENABLED, it)
                            },
                            tag = "settings_bill_alerts_switch",
                        )
                    }
                }
            }

            // Demo Data & Reset
            item {
                SectionHeader(title = stringResource(R.string.settings_demo_section))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                ) {
                    OutlinedButton(
                        onClick = onLoadDemoData,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("settings_load_demo"),
                    ) {
                        Icon(Icons.Rounded.Science, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_load_demo))
                    }
                    Button(
                        onClick = { showResetConfirm = true },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("settings_reset_data"),
                    ) {
                        Text(stringResource(R.string.action_reset_data))
                    }
                }
            }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text(stringResource(R.string.action_reset_data)) },
            text = { Text(stringResource(R.string.settings_reset_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetConfirm = false
                        onResetAllData()
                    },
                ) {
                    Text(stringResource(R.string.action_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun SettingsNavRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    tag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = AppTheme.SpacingMd, vertical = 14.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(modifier = Modifier.width(AppTheme.SpacingMd))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(modifier = Modifier.width(AppTheme.SpacingMd))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MerchantRulesScreen(
    state: MainUiState,
    onAddRule: (pattern: String, matchType: MatchType, normalized: String, categoryId: String?) -> Unit,
    onDeleteRule: (String) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)

    var showAddSheet by remember { mutableStateOf(false) }
    val categoriesById = remember(state.categories) { state.categories.associateBy { it.id } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.rules_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("rules_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = { showAddSheet = true }, modifier = Modifier.testTag("rules_add_button")) {
                        Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.rules_add))
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(AppTheme.SpacingMd),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
        ) {
            if (state.merchantRules.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.AutoMirrored.Rounded.Rule,
                        title = stringResource(R.string.rules_title),
                        subtitle = stringResource(R.string.rules_empty),
                    )
                }
            } else {
                items(state.merchantRules, key = { it.id }) { rule ->
                    val catName = rule.categoryId?.let { categoriesById[it]?.name } ?: stringResource(R.string.activity_uncategorized)
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(AppTheme.SpacingMd),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${rule.matchPattern} → ${rule.normalizedMerchant ?: rule.matchPattern}",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = "${rule.matchType.dbValue} • $catName",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { onDeleteRule(rule.id) },
                                modifier = Modifier.testTag("delete_rule_${rule.id}"),
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.action_delete))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        AddMerchantRuleSheet(
            categories = state.categories,
            onDismiss = { showAddSheet = false },
            onSave = { pattern, matchType, normalized, catId ->
                onAddRule(pattern, matchType, normalized, catId)
                showAddSheet = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddMerchantRuleSheet(
    categories: List<CategoryRecord>,
    onDismiss: () -> Unit,
    onSave: (String, MatchType, String, String?) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var pattern by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var matchType by remember { mutableStateOf(MatchType.CONTAINS) }
    var selectedCategoryId by remember { mutableStateOf(categories.firstOrNull()?.id) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppTheme.SpacingMd)
                .padding(bottom = AppTheme.SpacingLg),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
        ) {
            Text(text = stringResource(R.string.rules_add), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = pattern,
                onValueChange = { pattern = it },
                label = { Text(stringResource(R.string.rules_pattern)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text(stringResource(R.string.rules_display_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                items(MatchType.entries) { mt ->
                    FilterChip(
                        selected = matchType == mt,
                        onClick = { matchType = mt },
                        label = { Text(mt.dbValue) },
                    )
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                items(categories, key = { it.id }) { cat ->
                    FilterChip(
                        selected = selectedCategoryId == cat.id,
                        onClick = { selectedCategoryId = cat.id },
                        label = { Text(cat.name) },
                    )
                }
            }
            Button(
                onClick = { onSave(pattern, matchType, displayName, selectedCategoryId) },
                enabled = pattern.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}
