package com.xinghai.starlog.ui.ai

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.compose.Markdown
import com.mikepenz.markdown.model.DefaultMarkdownColors
import com.mikepenz.markdown.model.DefaultMarkdownTypography
import com.xinghai.starlog.R
import com.xinghai.starlog.ai.AiApiProtocol
import com.xinghai.starlog.ai.AiProviderConfig
import com.xinghai.starlog.ai.AiProviderStore
import com.xinghai.starlog.ai.IflytekConfig
import com.xinghai.starlog.ai.voice.VoiceOverlay
import com.xinghai.starlog.ai.voice.VoiceResult
import com.xinghai.starlog.ai.voice.rememberVoiceInput
import com.xinghai.starlog.domain.*
import com.xinghai.starlog.ui.components.StarFullScreenSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
@OptIn(ExperimentalLayoutApi::class)
@Suppress("UNUSED_PARAMETER")
fun StarAgentScreen(
    messages: List<ChatMessage>,
    exercises: List<Exercise>,
    busy: Boolean,
    config: AiProviderConfig,
    apiKeyConfigured: Boolean,
    onSend: suspend (String, List<ChatAttachment>) -> Unit,
    onLeave: () -> Unit,
    supportsVision: Boolean,
    progress: String?,
    settingsOpen: Boolean,
    onCloseSettings: () -> Unit,
    onClearMessages: () -> Unit,
    onSaveConfig: suspend (AiProviderConfig, String?) -> Unit,
    onLoadModels: suspend (AiProviderConfig, String) -> List<String>,
    pendingPlans: List<PendingPlanChange> = emptyList(),
    pendingExercises: List<PendingExerciseChange> = emptyList(),
    onReview: suspend (String, Boolean) -> String = { _, _ -> "" },
    onOpenSettings: () -> Unit = {},
) {
    DisposableEffect(Unit) { onDispose(onLeave) }
    val scope = rememberCoroutineScope()
    var draft by rememberSaveable { mutableStateOf("") }
    var failedPrompt by remember { mutableStateOf<String?>(null) }
    var failedAttachments by remember { mutableStateOf<List<ChatAttachment>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var voiceError by remember { mutableStateOf<String?>(null) }
    var voiceInputMode by rememberSaveable { mutableStateOf(false) }
    var attachments by remember { mutableStateOf<List<ChatAttachment>>(emptyList()) }
    var attachmentError by remember { mutableStateOf<String?>(null) }
    var readingAttachment by remember { mutableStateOf(false) }
    val appContext = LocalContext.current.applicationContext
    val providerStore = remember(appContext) { AiProviderStore(appContext) }
    var iflytekConfig by remember { mutableStateOf(providerStore.readIflytek()) }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }

    suspend fun sendCoachPrompt(prompt: String, files: List<ChatAttachment>) {
        try {
            onSend(prompt, files)
            failedPrompt = null
            failedAttachments = emptyList()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "发送失败"
        }
    }

    val voice = rememberVoiceInput(
        enabled = apiKeyConfigured && !busy && !readingAttachment,
        iflytekConfig = iflytekConfig,
        onTap = {
            voiceError = null
            if (!voiceInputMode) {
                if (iflytekConfig.appId.isBlank() || iflytekConfig.apiKey.isBlank() || iflytekConfig.apiSecret.isBlank()) {
                    voiceError = "请先在右上角「更多菜单 → 模型与语音设置」中配置讯飞语音"
                } else {
                    voiceInputMode = true
                    keyboardController?.hide()
                }
            } else {
                voiceError = "请按住说话，松开发送"
            }
        },
        onSystemDictation = {
            voiceError = "请先在右上角「更多菜单 → 模型与语音设置」中配置讯飞语音"
        },
    ) { result ->
        when (result) {
            is VoiceResult.Transcript -> {
                if (result.text.isBlank()) voiceError = "没有听清，请再试一次"
                else {
                    val prompt = result.text.trim()
                    failedPrompt = prompt
                    failedAttachments = emptyList()
                    error = null
                    scope.launch { sendCoachPrompt(prompt, emptyList()) }
                }
            }
            is VoiceResult.Failed -> voiceError = result.reason
            VoiceResult.Cancelled -> Unit
            VoiceResult.TooShort -> voiceError = "说话时间太短，请再试一次"
        }
    }

    val messageListState = rememberLazyListState()
    val reversedMessages = remember(messages) { messages.sortedByDescending { it.createdAt } }
    val showScrollToBottom by remember { derivedStateOf { messageListState.firstVisibleItemIndex > 1 } }
    LaunchedEffect(reversedMessages.firstOrNull()?.id, busy) {
        if ((reversedMessages.isNotEmpty() || busy) && messageListState.firstVisibleItemIndex <= 1) {
            messageListState.scrollToItem(0)
        }
    }

    val colors = MaterialTheme.colorScheme
    val composerInteraction = remember { MutableInteractionSource() }
    val composerFocused by composerInteraction.collectIsFocusedAsState()

    Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize().imePadding()) {
            if (!apiKeyConfigured) {
                Surface(
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = colors.primaryContainer,
                    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.25f)),
                ) {
                    Text(
                        "尚未配置模型服务，点击前往设置",
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.primary,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            error?.let { message ->
                ErrorBanner(
                    text = message,
                    canRetry = failedPrompt != null || failedAttachments.isNotEmpty(),
                    retryEnabled = !busy,
                    onRetry = {
                        error = null
                        val prompt = failedPrompt.orEmpty()
                        val files = failedAttachments
                        scope.launch { sendCoachPrompt(prompt, files) }
                    },
                    onDismiss = { error = null },
                )
            }
            voiceError?.let { msg ->
                ErrorBanner(text = msg, canRetry = false, retryEnabled = false, onRetry = {}, onDismiss = { voiceError = null })
            }
            attachmentError?.let { msg ->
                ErrorBanner(text = msg, canRetry = false, retryEnabled = false, onRetry = {}, onDismiss = { attachmentError = null })
            }

            if (reversedMessages.isEmpty() && !busy) {
                Box(
                    Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.buddy_coral),
                            contentDescription = null,
                            modifier = Modifier.size(72.dp),
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "你好，随时开始对话",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "直接发消息或按住麦克风说话即可。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        state = messageListState,
                        reverseLayout = true,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
                    ) {
                        if (busy) item(key = "assistant-progress") { AssistantProgress(progress ?: "正在思考") }
                        items(reversedMessages, key = { it.id }) { message ->
                            AgentMessageBubble(message = message)
                        }
                    }
                    if (showScrollToBottom) {
                        SmallFloatingActionButton(
                            onClick = { scope.launch { messageListState.animateScrollToItem(0) } },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                            shape = CircleShape,
                            containerColor = Color.White,
                            contentColor = colors.primary,
                        ) {
                            Icon(Icons.Outlined.ArrowDownward, "回到底部")
                        }
                    }
                }
            }

            if (attachments.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    attachments.forEachIndexed { index, attachment ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, colors.outlineVariant),
                        ) {
                            Row(Modifier.padding(start = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (attachment.mimeType.startsWith("image/")) Icons.Outlined.Image else Icons.Outlined.Description,
                                    contentDescription = null,
                                    tint = colors.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    attachment.name,
                                    Modifier.widthIn(max = 145.dp).padding(horizontal = 6.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                IconButton(
                                    onClick = { attachments = attachments.filterIndexed { itemIndex, _ -> itemIndex != index } },
                                    modifier = Modifier.size(28.dp),
                                ) { Icon(Icons.Outlined.Close, "移除附件", modifier = Modifier.size(15.dp)) }
                            }
                        }
                    }
                }
            }

            val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) scope.launch {
                    readingAttachment = true
                    attachmentError = null
                    runCatching { readChatAttachment(appContext, uri, supportsVision, config.protocol == AiApiProtocol.OPENAI_RESPONSES) }
                        .onSuccess { attachment ->
                            if (attachments.size >= 4) attachmentError = "每条消息最多添加 4 个附件"
                            else attachments = attachments + attachment
                        }
                        .onFailure { attachmentError = it.message ?: "无法读取附件" }
                    readingAttachment = false
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = Color.White,
            ) {
                Column {
                    HorizontalDivider(thickness = 1.dp, color = colors.outlineVariant)
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = if (composerFocused) Color.White else colors.background,
                        border = BorderStroke(
                            1.5.dp,
                            if (composerFocused) colors.primary else colors.outlineVariant,
                        ),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            IconButton(
                                modifier = Modifier.size(40.dp),
                                enabled = !busy && !readingAttachment && attachments.size < 4,
                                onClick = {
                                    attachmentPicker.launch(documentPickerTypes + arrayOf("image/*", "application/pdf"))
                                },
                            ) {
                                if (readingAttachment) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Icon(Icons.Outlined.Add, "添加附件", tint = colors.onSurfaceVariant)
                            }
                            if (voiceInputMode && !busy) {
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                        .padding(horizontal = 4.dp)
                                        .then(voice.gestureModifier)
                                        .semantics { contentDescription = "按住说话" },
                                    shape = RoundedCornerShape(20.dp),
                                    color = if (voice.voiceState != null) colors.primaryContainer else Color.White,
                                    border = BorderStroke(
                                        1.dp,
                                        if (voice.voiceState != null) colors.primary else colors.outlineVariant,
                                    ),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = if (voice.voiceState != null) "松开 结束" else "按住 说话",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (voice.voiceState != null) colors.primary else colors.onSurface,
                                        )
                                    }
                                }
                                IconButton(
                                    modifier = Modifier.size(40.dp),
                                    onClick = {
                                        voiceInputMode = false
                                        voiceError = null
                                    },
                                ) {
                                    Icon(Icons.Outlined.Keyboard, "切换文字输入", tint = colors.onSurfaceVariant)
                                }
                            } else {
                                Box(
                                    Modifier.weight(1f)
                                        .heightIn(min = 40.dp, max = 220.dp)
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = 4.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    if (draft.isEmpty()) {
                                        Text(
                                            "发消息…",
                                            color = colors.outline,
                                            style = MaterialTheme.typography.bodyLarge,
                                        )
                                    }
                                    BasicTextField(
                                        value = draft,
                                        onValueChange = { draft = it; voiceError = null },
                                        modifier = Modifier.fillMaxWidth()
                                            .focusRequester(focusRequester)
                                            .semantics { contentDescription = "消息" },
                                        interactionSource = composerInteraction,
                                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                                            color = colors.onSurface,
                                            lineHeight = MaterialTheme.typography.bodyLarge.lineHeight * 1.15f,
                                        ),
                                        cursorBrush = SolidColor(colors.primary),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                        keyboardActions = KeyboardActions(onSend = {
                                            if ((draft.isNotBlank() || attachments.isNotEmpty()) && !busy && apiKeyConfigured) {
                                                val prompt = draft.trim()
                                                val files = attachments
                                                draft = ""
                                                attachments = emptyList()
                                                keyboardController?.hide()
                                                error = null
                                                failedPrompt = prompt
                                                failedAttachments = files
                                                scope.launch { sendCoachPrompt(prompt, files) }
                                            }
                                        }),
                                        maxLines = Int.MAX_VALUE,
                                        decorationBox = { innerTextField -> innerTextField() },
                                    )
                                }
                                if (!busy) {
                                    Box(
                                        Modifier.size(40.dp).then(voice.gestureModifier).semantics {
                                            contentDescription = "语音输入"
                                            onClick {
                                                voiceInputMode = true
                                                keyboardController?.hide()
                                                true
                                            }
                                        },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Outlined.Mic, null, tint = colors.onSurfaceVariant)
                                    }
                                }
                                if (busy) {
                                    IconButton(onClick = onLeave, modifier = Modifier.size(40.dp)) {
                                        Icon(Icons.Outlined.Stop, "停止回复", tint = colors.primary)
                                    }
                                } else {
                                    FilledIconButton(
                                        enabled = (draft.isNotBlank() || attachments.isNotEmpty()) && !busy && apiKeyConfigured && voice.voiceState == null,
                                        modifier = Modifier.padding(bottom = 1.dp).size(38.dp),
                                        colors = IconButtonDefaults.filledIconButtonColors(
                                            containerColor = colors.primary,
                                            contentColor = Color.White,
                                            disabledContainerColor = colors.surfaceContainerHighest,
                                            disabledContentColor = Color.White,
                                        ),
                                        onClick = {
                                            val prompt = draft.trim()
                                            val files = attachments
                                            draft = ""
                                            attachments = emptyList()
                                            keyboardController?.hide()
                                            error = null
                                            failedPrompt = prompt
                                            failedAttachments = files
                                            scope.launch { sendCoachPrompt(prompt, files) }
                                        },
                                    ) {
                                        Icon(Icons.AutoMirrored.Outlined.Send, "发送", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val voiceFrame = voice.voiceState
        if (voice.overlayMounted && voiceFrame != null) {
            VoiceOverlay(state = voiceFrame, visible = true, modifier = Modifier.fillMaxSize())
        }
    }

    if (settingsOpen) {
        val currentApiKey = remember(config, settingsOpen) { providerStore.getApiKey(config) }
        ProviderSettings(
            initial = config,
            initialApiKey = currentApiKey,
            initialIflytek = iflytekConfig,
            keyConfigured = apiKeyConfigured,
            onDismiss = onCloseSettings,
            onClearMessages = onClearMessages,
            onSave = onSaveConfig,
            onSaveIflytek = { updated ->
                providerStore.saveIflytek(updated)
                iflytekConfig = updated
            },
            onLoadModels = onLoadModels,
        )
    }
}

@Composable
private fun ErrorBanner(
    text: String,
    canRetry: Boolean,
    retryEnabled: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        shape = RoundedCornerShape(14.dp),
        color = colors.errorContainer,
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onErrorContainer)
            if (canRetry) {
                TextButton(enabled = retryEnabled, onClick = onRetry) { Text("重试") }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Outlined.Close, "关闭提示", modifier = Modifier.size(16.dp), tint = colors.onErrorContainer)
            }
        }
    }
}

@Composable
private fun AssistantProgress(label: String) {
    val colors = MaterialTheme.colorScheme
    val transition = rememberInfiniteTransition(label = "assistant-progress")
    val pulse by transition.animateFloat(
        0.35f,
        1f,
        infiniteRepeatable(tween(750), repeatMode = RepeatMode.Reverse),
        label = "assistant-progress-pulse",
    )
    Surface(
        shape = RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp),
        color = Color.White,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp, color = colors.primary)
            Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(3) { index ->
                    Box(Modifier.size(4.dp).clip(CircleShape).background(colors.primary.copy(alpha = pulse * (1f - index * 0.18f))))
                }
            }
        }
    }
}

internal suspend fun readChatAttachment(context: Context, uri: Uri, supportsVision: Boolean, supportsPdf: Boolean): ChatAttachment =
    withContext(Dispatchers.IO) {
        val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            ?: uri.lastPathSegment?.substringAfterLast('/') ?: "附件"
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
        require(name.length <= 200) { "附件文件名过长" }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val data = input.readNBytes(MAX_ATTACHMENT_BYTES + 1)
            require(data.size <= MAX_ATTACHMENT_BYTES) { "附件不能超过 4 MB" }
            data
        } ?: error("无法读取附件")
        val textType = textDocumentType(name, mime)
        when {
            textType != null -> {
                val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
                require(text.length <= MAX_TEXT_CHARS) { "文本附件最多 120,000 字符" }
                ChatAttachment(name, textType, markdownText = text)
            }
            mime == "application/pdf" || name.endsWith(".pdf", true) -> {
                require(supportsPdf) { "PDF 附件需要支持文件输入的 Responses 模型" }
                ChatAttachment(name, "application/pdf", imageBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP))
            }
            mime.startsWith("image/") || name.substringAfterLast('.', "").lowercase() in
                setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif") -> {
                val compressed = AiProviderStore.compressImage(bytes)
                require(compressed.size <= MAX_IMAGE_BYTES) { "图片压缩后仍超过 2 MB" }
                ChatAttachment(
                    name,
                    "image/jpeg",
                    imageBase64 = Base64.encodeToString(compressed, Base64.NO_WRAP),
                    serviceName = if (supportsVision) null else
                        "当前模型服务不支持图片理解。图片已保存在本机聊天记录中，本条消息没有发送图片。",
                    sendToModel = supportsVision,
                )
            }
            else -> error("请选择文本、Markdown、JSON、YAML、图片或 PDF 文件")
        }
    }

private const val MAX_ATTACHMENT_BYTES = 4 * 1024 * 1024
private const val MAX_IMAGE_BYTES = 2 * 1024 * 1024
private const val MAX_TEXT_CHARS = 120_000

private fun formatMessageTime(epochMillis: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMillis))

@Composable
private fun AgentMessageBubble(message: ChatMessage) {
    val colors = MaterialTheme.colorScheme
    val outgoing = message.role == ChatRole.USER
    var expandedFile by remember(message.id) { mutableStateOf<ChatAttachment?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (outgoing) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth(),
            contentAlignment = if (outgoing) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            val bubbleShape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (outgoing) 18.dp else 4.dp,
                bottomEnd = if (outgoing) 4.dp else 18.dp,
            )
            val bubbleModifier = Modifier
                .widthIn(max = maxWidth * 0.85f)
                .clip(bubbleShape)

            if (outgoing) {
                Box(
                    modifier = bubbleModifier.background(
                        Brush.linearGradient(listOf(Color(0xFF2563EB), Color(0xFF3B82F6))),
                    ),
                ) {
                    SelectionContainer {
                        MessageBubbleContent(message = message, outgoing = true, onExpandFile = { expandedFile = it })
                    }
                }
            } else {
                Surface(
                    modifier = bubbleModifier,
                    shape = bubbleShape,
                    color = Color.White,
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    shadowElevation = 1.dp,
                    contentColor = colors.onSurface,
                ) {
                    SelectionContainer {
                        MessageBubbleContent(message = message, outgoing = false, onExpandFile = { expandedFile = it })
                    }
                }
            }
        }
        Text(
            text = formatMessageTime(message.createdAt),
            style = MaterialTheme.typography.labelSmall,
            color = colors.outline,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }

    expandedFile?.let { file ->
        StarFullScreenSheet(onDismissRequest = { expandedFile = null }) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(file.name, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    IconButton(onClick = { expandedFile = null }) { Icon(Icons.Outlined.Close, "关闭") }
                }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (file.mimeType == "text/markdown") AssistantMarkdown(file.markdownText.orEmpty())
                    else Text(file.markdownText.orEmpty())
                }
            }
        }
    }
}

@Composable
private fun MessageBubbleContent(
    message: ChatMessage,
    outgoing: Boolean,
    onExpandFile: (ChatAttachment) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (outgoing) {
            Text(
                message.content,
                style = MaterialTheme.typography.bodyMedium.copy(color = Color.White, lineHeight = 22.sp),
            )
        } else {
            AssistantMarkdown(message.content)
        }
        message.attachments.forEach { attachment ->
            attachment.markdownText?.let { text ->
                Surface(
                    onClick = { onExpandFile(attachment) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (outgoing) Color.White.copy(alpha = 0.16f) else colors.background,
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            attachment.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (outgoing) Color.White else colors.primary,
                        )
                        Text(
                            text,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (outgoing) Color.White.copy(alpha = 0.85f) else colors.onSurfaceVariant,
                        )
                    }
                }
            }
            attachment.imageBase64?.let { encoded ->
                if (attachment.mimeType == "application/pdf") {
                    Text(
                        attachment.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (outgoing) Color.White else colors.primary,
                    )
                } else {
                    ImageAttachmentPreview(encoded, attachment.name)
                }
                if (!attachment.sendToModel) {
                    Text(
                        attachment.serviceName ?: "${attachment.name} · 仅保存在本机",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (outgoing) Color.White.copy(alpha = 0.8f) else colors.onSurfaceVariant,
                    )
                }
            }
            if (attachment.imageBase64 == null && attachment.markdownText == null) {
                Text(
                    attachment.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (outgoing) Color.White else colors.primary,
                )
            }
        }
    }
}

@Composable
private fun AssistantMarkdown(content: String) {
    val colors = MaterialTheme.colorScheme
    val base = TextStyle(fontSize = 14.5.sp, lineHeight = 22.sp, color = colors.onSurface)
    Markdown(
        content = content,
        colors = DefaultMarkdownColors(
            text = colors.onSurface,
            codeText = colors.onSurface,
            inlineCodeText = colors.onSurface,
            linkText = colors.primary,
            codeBackground = colors.surfaceContainerLow,
            inlineCodeBackground = colors.surfaceContainerLow,
            dividerColor = colors.outlineVariant,
            tableText = colors.onSurface,
            tableBackground = colors.surfaceContainerLow,
        ),
        typography = DefaultMarkdownTypography(
            text = base,
            code = base.copy(fontSize = 13.sp, fontFamily = FontFamily.Monospace),
            inlineCode = base.copy(fontSize = 14.sp, fontFamily = FontFamily.Monospace),
            h1 = base.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
            h2 = base.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
            h3 = base.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
            h4 = base.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
            h5 = base.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            h6 = base.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
            quote = base.copy(color = colors.onSurfaceVariant),
            paragraph = base,
            ordered = base,
            bullet = base,
            list = base,
            link = base.copy(color = colors.primary),
        ),
    )
}

@Composable
private fun ImageAttachmentPreview(encoded: String, name: String) {
    var image by remember(encoded) { mutableStateOf<ImageBitmap?>(null) }
    var fullScreen by remember { mutableStateOf(false) }
    LaunchedEffect(encoded) {
        image = withContext(Dispatchers.Default) {
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }
    }
    image?.let { bitmap ->
        Image(
            bitmap = bitmap,
            contentDescription = name,
            modifier = Modifier
                .sizeIn(maxWidth = 240.dp, maxHeight = 220.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable { fullScreen = true },
        )
        if (fullScreen) {
            StarFullScreenSheet(onDismissRequest = { fullScreen = false }) {
                var scale by remember { mutableFloatStateOf(1f) }
                var offsetX by remember { mutableFloatStateOf(0f) }
                var offsetY by remember { mutableFloatStateOf(0f) }
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0xFF0F172A))
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, 4f)
                                scale = nextScale
                                if (nextScale > 1f) {
                                    offsetX += pan.x
                                    offsetY += pan.y
                                } else {
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                            }
                        },
                ) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = name,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offsetX,
                                translationY = offsetY,
                            ),
                    )
                    IconButton(
                        onClick = { fullScreen = false },
                        modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp),
                    ) {
                        Icon(Icons.Outlined.Close, "关闭大图", tint = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
@Suppress("UNUSED_PARAMETER")
private fun ProviderSettings(
    initial: AiProviderConfig,
    initialApiKey: String,
    initialIflytek: IflytekConfig,
    keyConfigured: Boolean,
    onDismiss: () -> Unit,
    onClearMessages: () -> Unit,
    onSave: suspend (AiProviderConfig, String?) -> Unit,
    onSaveIflytek: (IflytekConfig) -> Unit,
    onLoadModels: suspend (AiProviderConfig, String) -> List<String>,
) {
    val scope = rememberCoroutineScope()
    val customId = initial.provider.takeIf { it != "DeepSeek" } ?: "Custom"
    var provider by remember(initial) { mutableStateOf(initial.provider) }
    var name by remember(initial) { mutableStateOf(initial.name) }
    var baseUrl by remember(initial) { mutableStateOf(initial.baseUrl) }
    var model by remember(initial) { mutableStateOf(initial.model) }
    var apiKey by remember(initial, initialApiKey) { mutableStateOf(initialApiKey) }
    var showApiKey by remember { mutableStateOf(true) }
    var protocol by remember(initial) { mutableStateOf(initial.protocol) }
    var iflytekAppId by remember(initialIflytek) { mutableStateOf(initialIflytek.appId) }
    var iflytekApiKey by remember(initialIflytek) { mutableStateOf(initialIflytek.apiKey) }
    var iflytekApiSecret by remember(initialIflytek) { mutableStateOf(initialIflytek.apiSecret) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val matchingKeyConfigured = keyConfigured && provider == initial.provider &&
        baseUrl.trim().trimEnd('/') == initial.baseUrl.trimEnd('/') && protocol == initial.protocol

    StarFullScreenSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("模型与语音设置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("配置保存在本机，便于自用查看和修改。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                Text("1. 服务商", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = provider == "DeepSeek",
                        onClick = {
                            provider = "DeepSeek"; name = "DeepSeek"; baseUrl = "https://api.deepseek.com"
                            protocol = AiApiProtocol.OPENAI_CHAT
                        },
                        label = { Text("DeepSeek") },
                    )
                    FilterChip(
                        selected = provider != "DeepSeek",
                        onClick = { provider = customId; if (name == "DeepSeek") name = "自定义" },
                        label = { Text("自定义") },
                    )
                }
                if (provider != "DeepSeek") {
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("服务名称") }, singleLine = true)
                    OutlinedTextField(baseUrl, { baseUrl = it }, Modifier.fillMaxWidth(), label = { Text("API 地址") }, singleLine = true)
                }

                Text("2. API 协议", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = protocol == AiApiProtocol.OPENAI_CHAT,
                        onClick = { protocol = AiApiProtocol.OPENAI_CHAT },
                        label = { Text("Chat Completions") },
                    )
                    FilterChip(
                        selected = protocol == AiApiProtocol.OPENAI_RESPONSES,
                        onClick = { protocol = AiApiProtocol.OPENAI_RESPONSES },
                        label = { Text("Responses") },
                    )
                }

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("3. API Key") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                if (showApiKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (showApiKey) "隐藏 API Key" else "显示 API Key",
                            )
                        }
                    },
                )

                OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text("4. 模型 ID") }, singleLine = true)
                OutlinedButton(
                    enabled = !busy && baseUrl.isNotBlank() && (apiKey.isNotBlank() || matchingKeyConfigured),
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            runCatching { onLoadModels(AiProviderConfig(provider, name, baseUrl, model, protocol), apiKey) }
                                .onSuccess { models = it }
                                .onFailure { error = it.message }
                            busy = false
                        }
                    },
                ) { Text(if (busy) "正在获取…" else "获取模型列表") }
                if (models.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        models.forEach { id ->
                            FilterChip(selected = model == id, onClick = { model = id }, label = { Text(id) })
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("5. 讯飞语音转文字", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("配置后在聊天页长按麦克风即可使用讯飞语音识别。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(iflytekAppId, { iflytekAppId = it }, Modifier.fillMaxWidth(), label = { Text("讯飞 AppID") }, singleLine = true)
                OutlinedTextField(
                    iflytekApiKey,
                    { iflytekApiKey = it },
                    Modifier.fillMaxWidth(),
                    label = { Text("讯飞 API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
                OutlinedTextField(
                    iflytekApiSecret,
                    { iflytekApiSecret = it },
                    Modifier.fillMaxWidth(),
                    label = { Text("讯飞 API Secret") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
            }

            Surface(color = Color.White) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                        Button(
                            modifier = Modifier.weight(1.3f),
                            enabled = !busy && baseUrl.isNotBlank() && model.isNotBlank() && (apiKey.isNotBlank() || matchingKeyConfigured),
                            onClick = {
                                scope.launch {
                                    busy = true
                                    onSaveIflytek(IflytekConfig(iflytekAppId.trim(), iflytekApiKey.trim(), iflytekApiSecret.trim()))
                                    runCatching { onSave(AiProviderConfig(provider, name, baseUrl, model, protocol), apiKey.takeIf { it.isNotBlank() }) }
                                        .onSuccess { onDismiss() }
                                        .onFailure { error = it.message }
                                    busy = false
                                }
                            },
                        ) { Text("保存配置") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatHistoryClearDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("清理聊天记录？") },
        text = { Text("删除聊天记录、对话摘要，保留长期记忆。") },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text("清理") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
