package com.example.features.ai

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.designsystem.AppTheme
import com.example.designsystem.MoneyText
import com.example.features.AiChatSession
import com.example.features.ChatMessage
import com.example.features.MainUiState
import com.moneymanager.core.ai.AiEngineMode
import com.moneymanager.core.ai.AiMiniChart
import com.moneymanager.core.ai.CloudAiVendor
import com.moneymanager.core.ai.GeminiModelOption
import com.moneymanager.core.ai.GeminiThinkingEffort
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinanceAiChatScreen(
    state: MainUiState,
    onAsk: (String) -> Unit,
    onNewChat: () -> Unit,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onUpdateGeminiConfig: (GeminiModelOption, GeminiThinkingEffort) -> Unit,
    onSaveMessageAsReport: (String) -> Unit,
    onOpenReportsTab: (segment: Int) -> Unit,
    onOpenAiSettings: () -> Unit,
    onVoiceUnavailable: (String) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)

    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }
    var showGeminiPicker by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }

    val voicePromptText = stringResource(R.string.ai_voice_prompt)
    val voiceUnavailableText = stringResource(R.string.ai_voice_unavailable)
    val speechLanguage = remember(state.appLanguage) {
        when (state.appLanguage) {
            "ru" -> "ru-RU"
            "en" -> "en-US"
            else -> if (Locale.getDefault().language.equals("ru", ignoreCase = true)) "ru-RU" else "en-US"
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                input = if (input.isBlank()) spoken else "${input.trimEnd()} $spoken"
            }
        }
    }

    val quickPrompts = listOf(
        stringResource(R.string.ai_chip_create_report),
        stringResource(R.string.ai_chip_create_budgets),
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

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("ai_chat_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = stringResource(R.string.ai_chat_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showHistorySheet = true },
                        modifier = Modifier.testTag("ai_chat_history_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = stringResource(R.string.ai_chat_history),
                        )
                    }
                    IconButton(
                        onClick = {
                            onNewChat()
                            input = ""
                        },
                        modifier = Modifier.testTag("ai_new_chat_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.EditNote,
                            contentDescription = stringResource(R.string.ai_new_chat),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(
                        onClick = onOpenAiSettings,
                        modifier = Modifier.testTag("ai_chat_settings_chip"),
                    ) {
                        Icon(
                            imageVector = when (state.aiMode) {
                                AiEngineMode.BUILTIN_GEMINI -> Icons.Rounded.Tune
                                AiEngineMode.CLOUD_BYOK -> Icons.Rounded.Cloud
                                AiEngineMode.DETERMINISTIC, AiEngineMode.ON_DEVICE_NANO -> Icons.Rounded.VerifiedUser
                            },
                            contentDescription = stringResource(R.string.ai_settings_title),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .navigationBarsPadding(),
        ) {
            // Model & Thinking Effort Bar
            if (state.aiMode == AiEngineMode.BUILTIN_GEMINI) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AppTheme.SpacingMd),
                ) {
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
                                    imageVector = Icons.Rounded.AutoAwesome,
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
                        if (state.aiChatSessions.isNotEmpty()) {
                            AssistChip(
                                onClick = { showHistorySheet = true },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.History,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = {
                                    Text("${stringResource(R.string.ai_chat_history)} (${state.aiChatSessions.size})")
                                },
                                modifier = Modifier.testTag("ai_history_chip"),
                            )
                        }
                    }

                    AnimatedVisibility(visible = showGeminiPicker) {
                        Column(modifier = Modifier.padding(top = AppTheme.SpacingXs, bottom = AppTheme.SpacingXs)) {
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
            }

            // Full-Height Chat Message Feed
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingSm),
                contentPadding = PaddingValues(
                    horizontal = AppTheme.SpacingMd,
                    vertical = AppTheme.SpacingSm,
                ),
            ) {
                if (state.chatMessages.isEmpty()) {
                    item(key = "ai_welcome_empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = AppTheme.SpacingLg),
                            verticalArrangement = Arrangement.spacedBy(AppTheme.SpacingMd),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                            Text(
                                text = stringResource(R.string.ai_chat_title),
                                style = MaterialTheme.typography.headlineSmall,
                            )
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
                            Spacer(modifier = Modifier.height(AppTheme.SpacingXs))
                            quickPrompts.forEach { prompt ->
                                Surface(
                                    onClick = { if (!state.isAiThinking) onAsk(prompt) },
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ai_quick_prompt"),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = AppTheme.SpacingMd, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = prompt,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    items(state.chatMessages, key = { it.id }) { msg ->
                        ChatBubble(
                            message = msg,
                            masked = state.maskAmounts,
                            onSaveAsReport = { onSaveMessageAsReport(msg.id) },
                            onOpenReportsTab = onOpenReportsTab,
                        )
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

            // Quick Follow-Up Chips when chat already started
            if (state.chatMessages.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = AppTheme.SpacingMd),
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
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            // Bottom Composer with Voice Recognition + Send
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AppTheme.SpacingMd, vertical = AppTheme.SpacingSm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(
                    onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, speechLanguage)
                            putExtra(RecognizerIntent.EXTRA_PROMPT, voicePromptText)
                        }
                        try {
                            voiceLauncher.launch(intent)
                        } catch (_: ActivityNotFoundException) {
                            onVoiceUnavailable(voiceUnavailableText)
                        }
                    },
                    enabled = !state.isAiThinking,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("ai_voice_input_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = stringResource(R.string.ai_voice_input),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }

                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text(stringResource(R.string.ai_input_hint)) },
                    maxLines = 4,
                    shape = RoundedCornerShape(24.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitInput() }),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_chat_input"),
                )

                IconButton(
                    onClick = submitInput,
                    enabled = input.isNotBlank() && !state.isAiThinking,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("ai_chat_send_button"),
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

    if (showHistorySheet) {
        AiChatHistorySheet(
            sessions = state.aiChatSessions,
            activeSessionId = state.activeAiChatSessionId,
            onNewChat = {
                onNewChat()
                input = ""
                showHistorySheet = false
            },
            onSelectSession = { sessionId ->
                onSelectSession(sessionId)
                showHistorySheet = false
            },
            onDeleteSession = onDeleteSession,
            onDismiss = { showHistorySheet = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiChatHistorySheet(
    sessions: List<AiChatSession>,
    activeSessionId: String?,
    onNewChat: () -> Unit,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = AppTheme.SpacingLg),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AppTheme.SpacingMd, vertical = AppTheme.SpacingXs),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ai_chat_history),
                    style = MaterialTheme.typography.titleLarge,
                )
                FilledTonalButton(
                    onClick = onNewChat,
                    modifier = Modifier.testTag("ai_history_new_chat_btn"),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.ai_new_chat))
                }
            }
            Spacer(modifier = Modifier.height(AppTheme.SpacingXs))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (sessions.isEmpty()) {
                Text(
                    text = stringResource(R.string.ai_chat_history_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(AppTheme.SpacingLg),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp),
                    contentPadding = PaddingValues(vertical = AppTheme.SpacingXs),
                ) {
                    items(sessions, key = { it.id }) { session ->
                        val isActive = session.id == activeSessionId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectSession(session.id) }
                                .background(
                                    if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                                    else Color.Transparent
                                )
                                .padding(horizontal = AppTheme.SpacingMd, vertical = 12.dp)
                                .testTag("ai_history_item_${session.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ChatBubbleOutline,
                                contentDescription = null,
                                tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = session.title,
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${session.updatedAtIso.take(10)} · ${stringResource(R.string.ai_chat_messages_count, session.messages.size)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { onDeleteSession(session.id) },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.action_delete),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    message: ChatMessage,
    masked: Boolean,
    onSaveAsReport: () -> Unit,
    onOpenReportsTab: (segment: Int) -> Unit,
) {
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

                // Saved Report confirmation badge (tappable -> jumps to Reports tab)
                if (!message.isUser && !message.savedReportId.isNullOrBlank()) {
                    Surface(
                        onClick = { onOpenReportsTab(0) },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_saved_report_badge"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.ai_saved_report_badge),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                if (!message.savedReportTitle.isNullOrBlank()) {
                                    Text(
                                        text = message.savedReportTitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.Rounded.OpenInNew,
                                contentDescription = stringResource(R.string.ai_open_reports),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }

                // Created Budgets confirmation badge (tappable -> jumps to Budgets segment)
                if (!message.isUser && message.createdBudgetNames.isNotEmpty()) {
                    Surface(
                        onClick = { onOpenReportsTab(1) },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_saved_budgets_badge"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.ai_saved_budgets_badge, message.createdBudgetNames.size),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Text(
                                    text = message.createdBudgetNames.joinToString(", "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.OpenInNew,
                                contentDescription = stringResource(R.string.ai_open_budgets),
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }

                if (!message.isUser && !message.providerLabel.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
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

                        if (!message.isError && !message.isStreaming && message.savedReportId == null && message.text.length >= 30) {
                            Surface(
                                onClick = onSaveAsReport,
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                                modifier = Modifier.testTag("save_chat_as_report_button"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.BookmarkAdd,
                                        contentDescription = stringResource(R.string.ai_save_as_report),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.ai_save_as_report),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AiMiniChartView(chart: AiMiniChart, masked: Boolean) {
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

