package com.xinghai.starlog.ui.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import com.xinghai.starlog.R
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.domain.*
import com.xinghai.starlog.data.ExerciseImportResult
import com.xinghai.starlog.ui.components.StarConfirmationSheet
import com.xinghai.starlog.ui.components.StarConfirmationDialog
import com.xinghai.starlog.ui.components.StarFullScreenSheet
import kotlinx.coroutines.launch
import com.xinghai.starlog.ui.theme.StarPalette

@Composable
fun ProfileScreen(
    state: StoreSnapshot,
    onSettings: (UserSettings) -> Unit,
    onMemory: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onNotifications: () -> Unit,
    onExactAlarm: () -> Unit,
    overlayEnabled: Boolean = false,
    overlayPermissionGranted: Boolean = false,
    onOverlayToggle: (Boolean) -> Unit = {},
    onOverlayPermission: () -> Unit = {},
    onImportExercises: suspend (String) -> ExerciseImportResult = { ExerciseImportResult(0, 0) },
    onStarAgent: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    var importConfirm by rememberSaveable { mutableStateOf(false) }
    var exerciseImportOpen by rememberSaveable { mutableStateOf(false) }
    var exerciseImportDraft by rememberSaveable { mutableStateOf("") }
    var exerciseImportError by rememberSaveable { mutableStateOf<String?>(null) }
    var exerciseImportMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var exerciseImportComplete by rememberSaveable { mutableStateOf(false) }
    var exerciseImporting by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("profile-list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(painterResource(R.drawable.buddy_squad), null, Modifier.fillMaxWidth().height(76.dp))
                    Text("Super Log", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("累计完成 ${state.workouts.size} 次训练 · ${state.memory.size} 条记忆", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { ProfileSectionTitle("助手与记忆") }
        item {
            ProfileGroupCard {
                ProfileAction("训练助手", Icons.Outlined.AutoAwesome, onStarAgent)
                ProfileDivider()
                ProfileAction("长期记忆", Icons.Outlined.Psychology, onMemory, subtitle = "${state.memory.size} 条记忆")
            }
        }
        item { ProfileSectionTitle("休息与提醒") }
        item {
            ProfileGroupCard {
                SettingSwitch("休息结束提示音", state.settings.restSound, icon = Icons.Outlined.VolumeUp) { onSettings(state.settings.copy(restSound = it)) }
                ProfileDivider()
                SettingSwitch("休息结束振动", state.settings.restVibration, icon = Icons.Outlined.Vibration) { onSettings(state.settings.copy(restVibration = it)) }
                ProfileDivider()
                SettingSwitch(
                    title = "桌面休息球",
                    checked = overlayEnabled,
                    icon = Icons.Outlined.BubbleChart,
                    subtitle = when {
                        !overlayPermissionGranted -> "未授权悬浮窗权限"
                        overlayEnabled -> "已开启"
                        else -> "已授权"
                    },
                    modifier = Modifier.testTag("profile-overlay-toggle"),
                    onChange = onOverlayToggle,
                )
                if (overlayEnabled && !overlayPermissionGranted) {
                    ProfileDivider()
                    ProfileAction("授予悬浮窗权限", Icons.Outlined.OpenInNew, onOverlayPermission,
                        modifier = Modifier.testTag("profile-overlay-permission"))
                }
            }
        }
        item { ProfileSectionTitle("系统权限与数据") }
        item {
            ProfileGroupCard {
                ProfileAction("允许训练提醒通知", Icons.Outlined.Notifications, onNotifications)
                ProfileDivider()
                ProfileAction("设置准时提醒权限", Icons.Outlined.Schedule, onExactAlarm)
                ProfileDivider()
                ProfileAction("导出完整备份", Icons.Outlined.FileUpload, onExport)
                ProfileDivider()
                ProfileAction("从备份恢复", Icons.Outlined.FileDownload, { importConfirm = true })
                ProfileDivider()
                ProfileAction("导入动作库 JSON", Icons.Outlined.FitnessCenter, {
                    exerciseImportOpen = true
                    exerciseImportError = null
                    exerciseImportMessage = null
                    exerciseImportComplete = false
                }, subtitle = "粘贴动作列表文本")
            }
        }
    }
    if (importConfirm) StarConfirmationDialog(
        onDismissRequest = { importConfirm = false },
        title = { Text("恢复会替换当前数据") },
        text = { Text("请先导出当前备份。选择有效备份后，本机计划、训练、记忆和设置将被替换；文件校验失败不会修改现有数据。") },
        confirmButton = { TextButton(onClick = { importConfirm = false; onImport() }) { Text("选择备份") } },
        dismissButton = { TextButton(onClick = { importConfirm = false }) { Text("取消") } },
    )
    if (exerciseImportOpen) {
        StarFullScreenSheet(onDismissRequest = { exerciseImportOpen = false }) {
            Column(
                Modifier.fillMaxSize().imePadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("导入动作库", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "粘贴 JSON 数组，或带 exercises 数组的对象。每个动作填写 name，也可填写 muscle、equipment、instructions 和 trackingType。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = exerciseImportDraft,
                    onValueChange = { value ->
                        if (value.length <= 512 * 1024) exerciseImportDraft = value
                        exerciseImportError = null
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f).testTag("profile-exercise-import-json"),
                    label = { Text("JSON 文本") },
                    placeholder = { Text("[{\"name\":\"杠铃深蹲\",\"muscle\":\"腿部\",\"equipment\":\"杠铃\"}]") },
                    isError = exerciseImportError != null,
                    supportingText = { Text(exerciseImportError ?: exerciseImportMessage ?: "${exerciseImportDraft.length}/524288") },
                    minLines = 8,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { exerciseImportOpen = false }) { Text("取消") }
                    Button(
                        onClick = {
                            keyboard?.hide()
                            scope.launch {
                                exerciseImporting = true
                                try {
                                    val result = onImportExercises(exerciseImportDraft)
                                    exerciseImportDraft = ""
                                    exerciseImportError = null
                                    exerciseImportMessage = "已导入 ${result.added} 个动作，跳过重复项 ${result.skipped} 个"
                                    exerciseImportComplete = true
                                } catch (error: Exception) {
                                    exerciseImportError = error.message ?: "JSON 无效"
                                } finally {
                                    exerciseImporting = false
                                }
                            }
                        },
                        enabled = exerciseImportDraft.isNotBlank() && !exerciseImporting && !exerciseImportComplete,
                        modifier = Modifier.testTag("profile-exercise-import-confirm"),
                    ) { Text(if (exerciseImporting) "正在导入…" else "导入动作") }
                }
            }
        }
    }
}

@Composable
private fun ProfileSectionTitle(title: String) {
    Text(title, Modifier.padding(start = 4.dp, top = 4.dp), style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ProfileGroupCard(content: @Composable ColumnScope.() -> Unit) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(25.dp),
        color = if (dark) MaterialTheme.colorScheme.surfaceContainer else Color.White,
        shadowElevation = if (dark) 0.dp else 2.dp,
        border = if (dark) BorderStroke(1.dp, Color.White.copy(alpha = .14f))
            else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), content = content)
    }
}

@Composable
private fun ProfileIcon(icon: ImageVector, color: Color, size: Dp = 30.dp) {
    Surface(Modifier.size(size), shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(if (size > 30.dp) 22.dp else 17.dp), tint = color)
        }
    }
}

private fun profileSettingColor(title: String): Color = when (title) {
    "训练助手", "长期记忆" -> Color(0xFF805DCE)
    "允许训练提醒通知", "设置准时提醒权限", "桌面休息球" -> Color(0xFF218664)
    else -> StarPalette.ActionBlue
}

@Composable
private fun ProfileDivider() {
    HorizontalDivider(Modifier.padding(start = 40.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f))
}

@Composable
private fun ProfileAction(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    Surface(onClick = onClick, modifier = modifier.fillMaxWidth(), color = Color.Transparent,
        shape = RoundedCornerShape(8.dp)) {
        Row(Modifier.heightIn(min = 48.dp).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            ProfileIcon(icon, profileSettingColor(title))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium)
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    checked: Boolean,
    icon: ImageVector,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    onChange: (Boolean) -> Unit,
) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp)
        .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ProfileIcon(icon, profileSettingColor(title))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = checked, onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedTrackColor = StarPalette.ActionBlue,
                checkedThumbColor = Color.White, uncheckedThumbColor = Color.White,
                checkedBorderColor = Color.Transparent))
    }
}

@Composable
fun MemoryScreen(memory: List<MemoryNote>, messages: List<ChatMessage>, onRemember: (String) -> Unit, onForget: (String) -> Unit, onClearMessages: () -> Unit, onUpdateMemory: (String, String) -> Unit = { _, _ -> }, previousMemory: String = "") {
    var draft by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var deleteId by remember { mutableStateOf<String?>(null) }
    var clearChat by remember { mutableStateOf(false) }
    val filteredMemory = remember(memory, query) {
        val sorted = memory.sortedByDescending { it.updatedAt }
        if (query.isBlank()) sorted
        else sorted.filter {
            it.content.contains(query, ignoreCase = true) ||
                it.key.contains(query, ignoreCase = true) ||
                it.kind.contains(query, ignoreCase = true) ||
                (it.kind.equals("experience", ignoreCase = true) && "沉淀经验".contains(query))
        }
    }
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("搜索长期记忆关键词…") },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        }
        item {
            ProfileGroupCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("新增记忆", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(value = draft, onValueChange = { if (it.length <= 2000) draft = it }, label = { Text("想让助手记住什么？") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), minLines = 2, supportingText = { Text("${draft.length}/2000") })
                    Button(onClick = { onRemember(draft); draft = "" }, enabled = draft.isNotBlank(), modifier = Modifier.align(Alignment.End)) { Text("保存记忆") }
                }
            }
        }
        item { Text("长期记忆 · ${filteredMemory.size}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        if (previousMemory.isNotBlank()) item { ProfileGroupCard { Text(previousMemory) } }
        if (filteredMemory.isEmpty() && previousMemory.isBlank()) item { Text(if (query.isBlank()) "暂无长期记忆" else "暂无匹配的长期记忆", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(filteredMemory, key = { it.id }) { note ->
            var editing by rememberSaveable(note.id) { mutableStateOf(false) }
            var editedContent by rememberSaveable(note.id) { mutableStateOf(note.content) }
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val isExperience = note.kind.equals("experience", ignoreCase = true)
                    if (isExperience || note.key.isNotBlank()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (isExperience) {
                                Surface(shape = RoundedCornerShape(8.dp), color = StarPalette.GreenTint) {
                                    Text(
                                        "沉淀经验",
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = StarPalette.GreenInk,
                                    )
                                }
                            }
                            if (note.key.isNotBlank()) Text(note.key, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (editing) OutlinedTextField(
                        value = editedContent,
                        onValueChange = { if (it.length <= 2000) editedContent = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                    ) else Text(note.content, Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (editing) {
                            TextButton(onClick = { editedContent = note.content; editing = false }) { Text("取消") }
                            TextButton(onClick = {
                                if (editedContent.isNotBlank()) onUpdateMemory(note.id, editedContent)
                                editing = false
                            }, enabled = editedContent.isNotBlank()) { Text("保存") }
                        } else TextButton(onClick = { editing = true }) { Text("编辑") }
                        IconButton(onClick = { deleteId = note.id }) { Icon(Icons.Outlined.DeleteOutline, "删除记忆") }
                    }
                }
            }
        }
        item {
            Text("对话记录", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        items(messages.sortedBy { it.createdAt }, key = { it.id }) { msg ->
            ProfileGroupCard { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(if (msg.role == ChatRole.USER) "你" else "训练助手", color = MaterialTheme.colorScheme.primary); Text(msg.content) } }
        }
        if (messages.isNotEmpty()) item { TextButton(onClick = { clearChat = true }) { Text("清空对话记录") } }
    }
    if (deleteId != null) StarConfirmationDialog(
        onDismissRequest = { deleteId = null },
        title = { Text("删除这条记忆？") },
        text = { Text("删除后，后续 AI 上下文不会再包含这条记忆。") },
        confirmButton = { TextButton(onClick = { deleteId?.let(onForget); deleteId = null }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { deleteId = null }) { Text("取消") } },
    )
    if (clearChat) StarConfirmationDialog(
        onDismissRequest = { clearChat = false },
        title = { Text("清空全部对话？") },
        confirmButton = { TextButton(onClick = { onClearMessages(); clearChat = false }) { Text("清空") } },
        dismissButton = { TextButton(onClick = { clearChat = false }) { Text("取消") } },
    )
}

