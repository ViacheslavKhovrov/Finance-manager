package com.example.features.ai

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.designsystem.AppTheme
import com.example.designsystem.MoneyText
import com.example.features.ChatMessage
import com.example.features.MainUiState
import com.moneymanager.core.ai.AiEngineMode
import com.moneymanager.core.ai.AiMiniChart
import com.moneymanager.core.ai.CloudAiVendor
import com.moneymanager.core.ai.GeminiModelOption
import com.moneymanager.core.ai.GeminiThinkingEffort
import java.math.BigDecimal
import java.math.RoundingMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinanceAiChatSheet(
    state: MainUiState,
    onAsk: (String) -> Unit,
    onClearChat: () -> Unit,
    onUpdateGeminiConfig: (GeminiModelOption, GeminiThinkingEffort) -> Unit,
    onOpenAiSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }
    var showGeminiPicker by remember { mutableStateOf(false) }

    val quickPrompts = listOf(
        stringResource(R.string.ai_chip_spending),
        stringResource(R.string.ai_chip_bills),
        stringResource(R.string.ai_chip_installments),
        stringResource(R.string.ai_chip_overspending),
    )

    val submitInput = {
        val text = input.trim()
        if (text.isNotEmpty() && !state.isAiThinking) {
            onAsk(text)
            input = ""
        }
    }

    val isStreamingReply = state.chatMessages.any { it.isStreaming }
    val showThinkingIndicator = state.isAiThinking && !isStreamingReply

    LaunchedEffect(state.chatMessages.size, state.chatMessages.lastOrNull()?.text?.length, showThinkingIndicator) {
        val itemCount = state.chatMessages.size + if (showThinkingIndicator) 1 else 0
        if (itemCount > 0) {
            listState.animateScrollToItem(itemCount - 1)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = AppTheme.SpacingMd)
                .padding(bottom = AppTheme.SpacingMd),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.ai_chat_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (state.chatMessages.isNotEmpty()) {
                        IconButton(
                            onClick = onClearChat,
                            modifier = Modifier.testTag("ai_chat_clear_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.ai_clear_chat),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    AssistChip(
                        onClick = onOpenAiSettings,
                        label = {
                            Text(
                                when (state.aiMode) {
                                    AiEngineMode.BUILTIN_GEMINI -> stringResource(R.string.ai_badge_gemini)
                                    AiEngineMode.DETERMINISTIC -> stringResource(R.string.ai_badge_offline)
                                    AiEngineMode.ON_DEVICE_NANO -> stringResource(R.string.ai_badge_on_device)
                                    AiEngineMode.CLOUD_BYOK -> vendorLabel(state.aiCloudVendor)
                                },
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = when (state.aiMode) {
                                    AiEngineMode.BUILTIN_GEMINI -> Icons.Rounded.AutoAwesome
                                    AiEngineMode.CLOUD_BYOK -> Icons.Rounded.Cloud
                                    AiEngineMode.DETERMINISTIC, AiEngineMode.ON_DEVICE_NANO -> Icons.Rounded.VerifiedUser
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        modifier = Modifier.testTag("ai_chat_settings_chip"),
                    )
                }
            }

            if (state.aiMode == AiEngineMode.BUILTIN_GEMINI) {
                Spacer(modifier = Modifier.height(AppTheme.SpacingXs))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                ) {
                    FilterChip(
                        selected = showGeminiPicker,
                        onClick = { showGeminiPicker = !showGeminiPicker },
                        label = {
                            Text("${state.geminiModel.shortName} · ${effortLabel(state.geminiEffort)}")
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        trailingIcon = {
                            Icon(
                                imageVector = if (showGeminiPicker) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        modifier = Modifier.testTag("ai_chat_gemini_config_chip"),
                    )
                }

                AnimatedVisibility(visible = showGeminiPicker) {
                    Column(modifier = Modifier.padding(top = AppTheme.SpacingXs)) {
                        GeminiConfigCard(
                            selectedModel = state.geminiModel,
                            selectedEffort = state.geminiEffort,
                            onSelectModel = { newModel ->
                                onUpdateGeminiConfig(newModel, state.geminiEffort)
                            },
                            onSelectEffort = { newEffort ->
                                onUpdateGeminiConfig(state.geminiModel, newEffort)
                            },
                            showPrivacyNote = false,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(quickPrompts) { prompt ->
                    AssistChip(
                        onClick = { if (!state.isAiThinking) onAsk(prompt) },
                        enabled = !state.isAiThinking,
                        label = { Text(prompt) },
                        modifier = Modifier.testTag("ai_quick_prompt"),
                    )
                }
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                contentPadding = PaddingValues(vertical = AppTheme.SpacingXs),
            ) {
                if (state.chatMessages.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        ) {
                            Column(modifier = Modifier.padding(AppTheme.SpacingMd)) {
                                Text(
                                    text = when (state.aiMode) {
                                        AiEngineMode.BUILTIN_GEMINI -> stringResource(R.string.ai_mode_builtin_gemini_desc)
                                        AiEngineMode.DETERMINISTIC -> stringResource(R.string.ai_mode_offline_desc)
                                        AiEngineMode.ON_DEVICE_NANO -> stringResource(R.string.ai_mode_nano_desc)
                                        AiEngineMode.CLOUD_BYOK -> stringResource(R.string.ai_mode_cloud_desc)
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    items(state.chatMessages, key = { it.id }) { msg ->
                        ChatBubble(message = msg, masked = state.maskAmounts)
                    }
                }

                if (showThinkingIndicator) {
                    item(key = "ai_thinking_indicator") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                            modifier = Modifier.padding(AppTheme.SpacingSm),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("...", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(AppTheme.SpacingSm))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text(stringResource(R.string.ai_input_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitInput() }),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_chat_input"),
                )
                IconButton(
                    onClick = submitInput,
                    enabled = input.isNotBlank() && !state.isAiThinking,
                    modifier = Modifier.testTag("ai_chat_send_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = stringResource(R.string.action_ask_ai),
                        tint = if (input.isNotBlank() && !state.isAiThinking) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage, masked: Boolean) {
    val alignment = if (message.isUser) Alignment.End else Alignment.Start
    val bgColor = when {
        message.isUser -> MaterialTheme.colorScheme.primary
        message.isError -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val textColor = when {
        message.isUser -> MaterialTheme.colorScheme.onPrimary
        message.isError -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val metaColor = if (message.isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = bgColor,
            modifier = Modifier.fillMaxWidth(if (message.isUser) 0.82f else 0.94f),
        ) {
            Column(
                modifier = Modifier.padding(AppTheme.SpacingMd),
                verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
            ) {
                if (message.isUser || message.isError) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                    )
                } else {
                    MarkdownText(
                        markdown = message.text,
                        color = textColor,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (!message.isUser && message.chart != null && message.chart.bars.isNotEmpty()) {
                    AiMiniChartView(chart = message.chart, masked = masked)
                }
                if (!message.isUser && !message.providerLabel.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val badgeIcon = when {
                            message.isError -> Icons.Rounded.ErrorOutline
                            message.providerLabel.startsWith("Gemini") -> Icons.Rounded.AutoAwesome
                            message.isPrivateOnDevice -> Icons.Rounded.VerifiedUser
                            else -> Icons.Rounded.Cloud
                        }
                        Icon(
                            imageVector = badgeIcon,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = metaColor,
                        )
                        Text(
                            text = message.providerLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = metaColor,
                        )
                        if (message.isStreaming) {
                            Spacer(modifier = Modifier.width(4.dp))
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.5.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiMiniChartView(chart: AiMiniChart, masked: Boolean) {
    val maxMinor = chart.bars.maxOfOrNull { it.amountMinor }?.coerceAtLeast(1L) ?: 1L
    val maxBd = BigDecimal(maxMinor)
    val primaryColor = MaterialTheme.colorScheme.primary

    Card(
        shape = MaterialTheme.shapes.small,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppTheme.SpacingSm),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = chart.title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            chart.bars.forEach { bar ->
                val ratio = BigDecimal(bar.amountMinor)
                    .divide(maxBd, 4, RoundingMode.HALF_EVEN)
                    .toFloat()
                    .coerceIn(0.05f, 1f)
                val barColor = AppTheme.parseColorHex(bar.colorHex, primaryColor)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${bar.label} (${bar.sharePct}%)",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        MoneyText(
                            amountMinor = bar.amountMinor,
                            currencyCode = chart.currencyCode,
                            style = MaterialTheme.typography.labelMedium,
                            masked = masked,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(ratio)
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(barColor),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSettingsScreen(
    state: MainUiState,
    onSave: (
        mode: AiEngineMode,
        geminiModel: GeminiModelOption,
        geminiEffort: GeminiThinkingEffort,
        vendor: CloudAiVendor,
        endpoint: String,
        model: String,
        newApiKey: String?,
    ) -> Unit,
    onClearKey: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)

    var mode by remember(state.aiMode) { mutableStateOf(state.aiMode) }
    var geminiModel by remember(state.geminiModel) { mutableStateOf(state.geminiModel) }
    var geminiEffort by remember(state.geminiEffort) { mutableStateOf(state.geminiEffort) }
    var vendor by remember(state.aiCloudVendor) { mutableStateOf(state.aiCloudVendor) }
    var endpoint by remember(state.aiCloudEndpoint) { mutableStateOf(state.aiCloudEndpoint) }
    var model by remember(state.aiCloudModel) { mutableStateOf(state.aiCloudModel) }
    var apiKeyInput by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ai_settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("ai_settings_back")) {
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
            item {
                AiModeOptionCard(
                    selected = mode == AiEngineMode.BUILTIN_GEMINI,
                    icon = Icons.Rounded.AutoAwesome,
                    title = stringResource(R.string.ai_mode_builtin_gemini),
                    description = stringResource(R.string.ai_mode_builtin_gemini_desc),
                    onClick = { mode = AiEngineMode.BUILTIN_GEMINI },
                    tag = "ai_mode_builtin_gemini",
                )
            }
            if (mode == AiEngineMode.BUILTIN_GEMINI) {
                item {
                    GeminiConfigCard(
                        selectedModel = geminiModel,
                        selectedEffort = geminiEffort,
                        onSelectModel = { geminiModel = it },
                        onSelectEffort = { geminiEffort = it },
                        showPrivacyNote = true,
                    )
                }
            }
            item {
                AiModeOptionCard(
                    selected = mode == AiEngineMode.DETERMINISTIC,
                    icon = Icons.Rounded.VerifiedUser,
                    title = stringResource(R.string.ai_mode_offline),
                    description = stringResource(R.string.ai_mode_offline_desc),
                    onClick = { mode = AiEngineMode.DETERMINISTIC },
                    tag = "ai_mode_offline",
                )
            }
            item {
                val nanoStatus = if (state.isGeminiNanoAvailable) " • Ready" else " • Offline fallback"
                AiModeOptionCard(
                    selected = mode == AiEngineMode.ON_DEVICE_NANO,
                    icon = Icons.Rounded.Memory,
                    title = "${stringResource(R.string.ai_mode_nano)}$nanoStatus",
                    description = stringResource(R.string.ai_mode_nano_desc),
                    onClick = { mode = AiEngineMode.ON_DEVICE_NANO },
                    tag = "ai_mode_nano",
                )
            }
            item {
                AiModeOptionCard(
                    selected = mode == AiEngineMode.CLOUD_BYOK,
                    icon = Icons.Rounded.Cloud,
                    title = stringResource(R.string.ai_mode_cloud),
                    description = stringResource(R.string.ai_mode_cloud_desc),
                    onClick = { mode = AiEngineMode.CLOUD_BYOK },
                    tag = "ai_mode_cloud",
                )
            }

            if (mode == AiEngineMode.CLOUD_BYOK) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(AppTheme.SpacingMd),
                            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                        ) {
                            Text(text = stringResource(R.string.ai_cloud_provider), style = MaterialTheme.typography.labelLarge)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                                items(CloudAiVendor.entries) { v ->
                                    FilterChip(
                                        selected = vendor == v,
                                        onClick = {
                                            vendor = v
                                            endpoint = v.defaultEndpoint
                                            model = v.defaultModel
                                        },
                                        label = { Text(vendorLabel(v)) },
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = endpoint,
                                onValueChange = { endpoint = it },
                                label = { Text(stringResource(R.string.ai_cloud_endpoint)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = model,
                                onValueChange = { model = it },
                                label = { Text(stringResource(R.string.ai_cloud_model)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = apiKeyInput,
                                onValueChange = { apiKeyInput = it },
                                label = { Text(stringResource(R.string.ai_cloud_api_key)) },
                                placeholder = { Text(if (state.hasCloudApiKey) "•••••••• (stored in Keystore)" else "sk-...") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("ai_api_key_input"),
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(R.string.ai_privacy_guarantee),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (state.hasCloudApiKey) {
                                OutlinedButton(
                                    onClick = onClearKey,
                                    modifier = Modifier.testTag("ai_clear_key_button"),
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.action_delete))
                                }
                            }
                        }
                    }
                }
            }

            item {
                Button(
                    onClick = {
                        onSave(
                            mode,
                            geminiModel,
                            geminiEffort,
                            vendor,
                            endpoint,
                            model,
                            apiKeyInput.takeIf { it.isNotBlank() },
                        )
                        apiKeyInput = ""
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("ai_settings_save_button"),
                ) {
                    Text(stringResource(R.string.action_save))
                }
            }
        }
    }
}

@Composable
private fun AiModeOptionCard(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    description: String,
    onClick: () -> Unit,
    tag: String,
) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.surface,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppTheme.SpacingMd),
            verticalAlignment = Alignment.Top,
        ) {
            RadioButton(selected = selected, onClick = onClick)
            Spacer(modifier = Modifier.width(AppTheme.SpacingXs))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun GeminiConfigCard(
    selectedModel: GeminiModelOption,
    selectedEffort: GeminiThinkingEffort,
    onSelectModel: (GeminiModelOption) -> Unit,
    onSelectEffort: (GeminiThinkingEffort) -> Unit,
    showPrivacyNote: Boolean,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(AppTheme.SpacingMd),
            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
        ) {
            Text(
                text = stringResource(R.string.ai_gemini_model_label),
                style = MaterialTheme.typography.labelLarge,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                items(GeminiModelOption.entries) { option ->
                    FilterChip(
                        selected = selectedModel == option,
                        onClick = { onSelectModel(option) },
                        label = { Text(option.shortName) },
                        modifier = Modifier.testTag("gemini_model_${option.name.lowercase()}"),
                    )
                }
            }

            Text(
                text = stringResource(R.string.ai_gemini_effort_label),
                style = MaterialTheme.typography.labelLarge,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm)) {
                items(GeminiThinkingEffort.entries) { effort ->
                    FilterChip(
                        selected = selectedEffort == effort,
                        onClick = { onSelectEffort(effort) },
                        label = { Text(effortLabel(effort)) },
                        modifier = Modifier.testTag("gemini_effort_${effort.dbValue}"),
                    )
                }
            }

            if (showPrivacyNote) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.ai_gemini_privacy_note),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun effortLabel(effort: GeminiThinkingEffort): String = when (effort) {
    GeminiThinkingEffort.LOW -> stringResource(R.string.ai_effort_low)
    GeminiThinkingEffort.MEDIUM -> stringResource(R.string.ai_effort_medium)
    GeminiThinkingEffort.HIGH -> stringResource(R.string.ai_effort_high)
}

private fun vendorLabel(vendor: CloudAiVendor): String = when (vendor) {
    CloudAiVendor.CLAUDE -> "Claude"
    CloudAiVendor.OPENAI_COMPATIBLE -> "OpenAI"
    CloudAiVendor.GEMINI -> "Gemini"
}

