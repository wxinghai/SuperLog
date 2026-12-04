package com.xinghai.starlog.ui.exercises

import com.xinghai.starlog.ui.anatomy.MuscleMap

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import com.xinghai.starlog.ui.components.StarConfirmationDialog
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.domain.TrackingType
import com.xinghai.starlog.domain.newId
import com.xinghai.starlog.ui.theme.starGlassBorder
import com.xinghai.starlog.ui.theme.starPastel

/** Stateless data boundary: the host persists additions and supplies the updated exercise list. */
@Composable
fun ExerciseLibraryScreen(
    exercises: List<Exercise>,
    onAddExercise: (Exercise) -> Unit,
    onDeleteExercise: (String) -> Unit = {},
) {
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    Surface(Modifier.fillMaxSize(), color = Color.Transparent) {
        ExerciseLibraryBrowser(
            exercises = exercises,
            onDetails = { detailId = it.id },
            onCreate = { showCreate = true },
            modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
        )
    }
    if (showCreate) CustomExerciseDialog(exercises, onDismiss = { showCreate = false }, onSave = {
        onAddExercise(it)
        showCreate = false
    })
    exercises.firstOrNull { it.id == detailId }?.let { exercise ->
        key(exercise.id) {
            ExerciseDetailDialog(
                exercise = exercise,
                onDismiss = { detailId = null },
                onDelete = { deleteId = exercise.id; detailId = null },
            )
        }
    }
    deleteId?.let { id ->
        val exercise = exercises.firstOrNull { it.id == id }
        StarConfirmationDialog(
            onDismissRequest = { deleteId = null },
            title = { Text("删除动作？") },
            text = { Text("删除「${exercise?.name ?: "这个动作"}」后无法恢复。已经完成的训练记录会保留；如果训练计划或进行中的训练还在使用它，需要先移出后才能删除。") },
            confirmButton = { TextButton(onClick = { onDeleteExercise(id); deleteId = null }) {
                Text("删除", color = MaterialTheme.colorScheme.error)
            } },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text("取消") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomExerciseDialog(exercises: List<Exercise>, onDismiss: () -> Unit, onSave: (Exercise) -> Unit) {
    val draftId = rememberSaveable { newId() }
    var name by rememberSaveable { mutableStateOf("") }
    var muscle by rememberSaveable { mutableStateOf("") }
    var equipment by rememberSaveable { mutableStateOf("") }
    var instructions by rememberSaveable { mutableStateOf("") }
    var timed by rememberSaveable { mutableStateOf(false) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val dirty = name.isNotEmpty() || muscle.isNotEmpty() || equipment.isNotEmpty() || instructions.isNotEmpty() || timed
    val duplicate = exercises.any { it.name.trim().equals(name.trim(), ignoreCase = true) }
    val nameError = when {
        name.isBlank() -> "请输入动作名称"
        name.trim().length > 60 -> "动作名称最多 60 字"
        duplicate -> "已有同名动作，请换一个名称"
        else -> null
    }
    val muscleError = when { muscle.isBlank() -> "请输入目标肌群"; muscle.trim().length > 40 -> "肌群最多 40 字"; else -> null }
    val equipmentError = when { equipment.isBlank() -> "请输入器械；无需器械可填写「自重」"; equipment.trim().length > 40 -> "器械最多 40 字"; else -> null }
    val instructionsError = if (instructions.length > 4000) "动作说明最多 4000 字" else null
    val valid = nameError == null && muscleError == null && equipmentError == null && instructionsError == null
    val requestClose = { if (dirty) confirmDiscard = true else onDismiss() }
    ExerciseWorkspaceDialog("创建自定义动作", requestClose, action = {
        Button(onClick = {
            submitted = true
            if (valid) onSave(Exercise(id = draftId, name = name.trim(), muscle = muscle.trim(), equipment = equipment.trim(),
                instructions = instructions.trim(), trackingType = if (timed) TrackingType.TIME else TrackingType.REPS, custom = true))
        }) { Text("保存") }
    }) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                FormSectionCard {
                    CustomTextField(name, { name = it }, "动作名称", "例如：哑铃上斜卧推", if (submitted) nameError else null)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("记录方式", style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(
                            Modifier.fillMaxWidth().selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TrackingModePill(
                                label = "计次",
                                selected = !timed,
                                onClick = { timed = false },
                                modifier = Modifier.weight(1f),
                            )
                            TrackingModePill(
                                label = "计时",
                                selected = timed,
                                onClick = { timed = true },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
            item {
                FormSectionCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("目标肌群", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        if (submitted && muscleError != null) {
                            Text(muscleError, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Box(
                        Modifier.fillMaxWidth().height(110.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow),
                        contentAlignment = Alignment.Center,
                    ) {
                        MuscleMap(muscle.ifBlank { "全身" }, Modifier.fillMaxSize().padding(6.dp))
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("胸部", "背部", "肩部", "手臂", "腿部", "臀部", "核心", "全身").forEach { option ->
                            QuickOptionPill(
                                label = option,
                                selected = muscle.trim() == option,
                                onClick = { muscle = if (muscle.trim() == option) "" else option },
                            )
                        }
                    }
                    CustomTextField(muscle, { muscle = it }, "自定义肌群", "输入其他部位", if (submitted) muscleError else null)
                }
            }
            item {
                FormSectionCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("训练器械", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        if (submitted && equipmentError != null) {
                            Text(equipmentError, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error)
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("自重", "哑铃", "杠铃", "固定器械", "弹力带", "壶铃").forEach { option ->
                            QuickOptionPill(
                                label = option,
                                selected = equipment.trim() == option,
                                onClick = { equipment = if (equipment.trim() == option) "" else option },
                            )
                        }
                    }
                    CustomTextField(equipment, { equipment = it }, "自定义器械", "如：龙门架、史密斯机", if (submitted) equipmentError else null)
                }
            }
            item {
                FormSectionCard {
                    OutlinedTextField(
                        value = instructions,
                        onValueChange = { instructions = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("动作说明（选填）") },
                        placeholder = { Text("动作要点与注意事项") },
                        minLines = 2,
                        maxLines = 5,
                        shape = RoundedCornerShape(16.dp),
                        colors = exerciseFieldColors(),
                        isError = submitted && instructionsError != null,
                        supportingText = if (submitted && instructionsError != null) ({ Text(instructionsError) }) else null,
                    )
                }
            }
        }
    }
    if (confirmDiscard) StarConfirmationDialog(onDismissRequest = { confirmDiscard = false }, title = { Text("放弃这个动作草稿？") },
        text = { Text("尚未保存的动作将不会被保留。") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("放弃") } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("继续编辑") } })
}

@Composable
private fun FormSectionCard(content: @Composable ColumnScope.() -> Unit) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = if (dark) MaterialTheme.colorScheme.surface else Color.White.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, starGlassBorder()),
        shadowElevation = if (dark) 0.dp else 2.dp,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun TrackingModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.heightIn(min = 44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun QuickOptionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val container = if (selected) starPastel(label) else MaterialTheme.colorScheme.surfaceContainerLow
    val border = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f) else Color.Transparent
    Box(
        modifier = Modifier.heightIn(min = 38.dp)
            .clip(RoundedCornerShape(50))
            .background(container)
            .border(1.dp, border, RoundedCornerShape(50))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CustomTextField(value: String, onChange: (String) -> Unit, label: String, placeholder: String, error: String?) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) },
        placeholder = { Text(placeholder) }, isError = error != null,
        shape = RoundedCornerShape(16.dp), colors = exerciseFieldColors(),
        supportingText = if (error == null) null else ({ Text(error) }),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
}
