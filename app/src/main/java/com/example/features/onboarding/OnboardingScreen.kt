package com.example.features.onboarding

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.designsystem.AppTheme
import com.example.designsystem.BankBadge
import com.example.features.OnboardingAccountChoice
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.MoneyFormatting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class StarterPreset(
    val key: String,
    val name: String,
    val type: AccountType,
    val bank: BankProvider,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(
    appLanguage: String,
    onSetAppLanguage: (String) -> Unit,
    onComplete: (baseCurrency: String, accounts: List<OnboardingAccountChoice>) -> Unit,
    onLoadDemoData: () -> Unit,
    onImportMmBackup: ((fileName: String, bytes: ByteArray) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(1) }
    var selectedCurrency by remember { mutableStateOf(CurrencyCode.KZT) }

    val mmBackupPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null && onImportMmBackup != null) {
            scope.launch(Dispatchers.IO) {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                val name = runCatching {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: uri.lastPathSegment?.substringAfterLast('/')
                    ?: "backup.mmbackup"
                if (bytes != null) {
                    withContext(Dispatchers.Main) { onImportMmBackup(name, bytes) }
                }
            }
        }
    }

    val presets = remember {
        listOf(
            StarterPreset("kaspi", "Kaspi Gold", AccountType.DEBIT_CARD, BankProvider.KASPI),
            StarterPreset("freedom", "Freedom Card", AccountType.DEBIT_CARD, BankProvider.FREEDOM),
            StarterPreset("halyk", "Halyk Card", AccountType.DEBIT_CARD, BankProvider.HALYK),
            StarterPreset("cash", "Cash", AccountType.CASH, BankProvider.NONE),
        )
    }
    val selectedPresets = remember {
        mutableStateMapOf("kaspi" to true, "freedom" to true, "halyk" to false, "cash" to true)
    }
    val balanceInputs = remember { mutableStateMapOf<String, String>() }

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = AppTheme.SpacingMd)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
        ) {
            Spacer(modifier = Modifier.height(AppTheme.SpacingMd))

            if (step == 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = appLanguage == "ru",
                        onClick = { onSetAppLanguage("ru") },
                        label = { Text(stringResource(R.string.settings_language_ru)) },
                        modifier = Modifier.testTag("onboarding_lang_ru"),
                    )
                    FilterChip(
                        selected = appLanguage == "en",
                        onClick = { onSetAppLanguage("en") },
                        label = { Text(stringResource(R.string.settings_language_en)) },
                        modifier = Modifier.testTag("onboarding_lang_en"),
                    )
                }

                Text(
                    text = stringResource(R.string.onboarding_title_step1),
                    style = MaterialTheme.typography.headlineMedium,
                )
                Text(
                    text = stringResource(R.string.onboarding_subtitle_step1),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text(
                    text = stringResource(R.string.onboarding_select_currency),
                    style = MaterialTheme.typography.titleMedium,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                    verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                ) {
                    CurrencyCode.defaultCurrencies.forEach { cur ->
                        FilterChip(
                            selected = selectedCurrency == cur.code,
                            onClick = { selectedCurrency = cur.code },
                            label = { Text("${cur.symbol} ${cur.code}") },
                            modifier = Modifier.testTag("onboarding_currency_${cur.code}"),
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.onboarding_select_accounts),
                    style = MaterialTheme.typography.titleMedium,
                )

                presets.forEach { preset ->
                    val checked = selectedPresets[preset.key] == true
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Column(modifier = Modifier.padding(AppTheme.SpacingMd)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { selectedPresets[preset.key] = it },
                                    modifier = Modifier.testTag("onboarding_preset_${preset.key}"),
                                )
                                Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                                BankBadge(provider = preset.bank)
                                Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                                Text(
                                    text = preset.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (checked) {
                                Spacer(modifier = Modifier.height(AppTheme.SpacingSm))
                                OutlinedTextField(
                                    value = balanceInputs[preset.key].orEmpty(),
                                    onValueChange = { balanceInputs[preset.key] = it },
                                    label = { Text(stringResource(R.string.onboarding_opening_balance_hint)) },
                                    suffix = { Text(CurrencyCode.symbolFor(selectedCurrency)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = { step = 2 },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("onboarding_continue_btn"),
                ) {
                    Text(stringResource(R.string.action_continue))
                }

                OutlinedButton(
                    onClick = onLoadDemoData,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("onboarding_demo_btn"),
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
                    Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                    Text(stringResource(R.string.action_load_demo))
                }

                if (onImportMmBackup != null) {
                    OutlinedButton(
                        onClick = { mmBackupPicker.launch(arrayOf("*/*")) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("onboarding_import_mmbackup_btn"),
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null)
                        Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                        Text(stringResource(R.string.onboarding_import_mmbackup))
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.onboarding_title_step2),
                    style = MaterialTheme.typography.headlineMedium,
                )
                Text(
                    text = stringResource(R.string.onboarding_subtitle_step2),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(
                        modifier = Modifier.padding(AppTheme.SpacingMd),
                        verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                            Text(
                                text = stringResource(R.string.settings_notification_capture),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = stringResource(R.string.settings_notification_capture_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }
                            },
                            modifier = Modifier.fillMaxWidth().testTag("onboarding_notification_settings_btn"),
                        ) {
                            Text(stringResource(R.string.onboarding_enable_listener))
                        }
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Row(
                        modifier = Modifier.padding(AppTheme.SpacingMd),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.UploadFile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Spacer(modifier = Modifier.width(AppTheme.SpacingSm))
                        Text(
                            text = stringResource(R.string.onboarding_pdf_tip),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }

                val finishAction = {
                    val chosen = presets.filter { selectedPresets[it.key] == true }.map { preset ->
                        val minor = MoneyFormatting.parseMajorToMinor(
                            balanceInputs[preset.key].orEmpty(),
                            CurrencyCode.exponentFor(selectedCurrency),
                        ) ?: 0L
                        OnboardingAccountChoice(
                            name = preset.name,
                            type = preset.type,
                            bankProvider = preset.bank,
                            currencyCode = selectedCurrency,
                            openingBalanceMinor = minor,
                        )
                    }
                    onComplete(selectedCurrency, chosen)
                }

                Button(
                    onClick = finishAction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("onboarding_finish_btn"),
                ) {
                    Text(stringResource(R.string.onboarding_start_app))
                }

                TextButton(
                    onClick = finishAction,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.action_skip))
                }
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingLg))
        }
    }
}
