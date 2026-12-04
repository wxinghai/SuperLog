package com.xinghai.starlog.ui.plans

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.*
import com.xinghai.starlog.ui.components.StarConfirmationDialog
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.domain.TrainingPlan
import com.xinghai.starlog.ui.exercises.ExerciseDetailDialog
import com.xinghai.starlog.ui.exercises.ExerciseSelectionDialog
import com.xinghai.starlog.ui.exercises.ExerciseWorkspaceDialog
import com.xinghai.starlog.ui.theme.StarPalette

@Composable
internal fun PlanEditorDialog(initial: PlanDraft, editingExisting: Boolean, exercises: List<Exercise>,
                              onDismiss: () -> Unit, onSave: (TrainingPlan) -> Unit) {
    var draft by rememberSaveable(initial.id, stateSaver = PlanDraft.StateSaver) { mutableStateOf(initial) }
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var expandedId by rememberSaveable { mutableStateOf(initial.exercises.firstOrNull()?.id) }
    var replacementId by rememberSaveable { mutableStateOf<String?>(null) }
    var removalId by rememberSaveable { mutableStateOf<String?>(null) }
    var notesExpanded by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val exerciseById = remember(exercises) { exercises.associateBy { it.id } }
    val invalidRows = draft.exercises.filterNot { it.valid(exerciseById[it.exerciseId]) }
    val nameError = draft.name.trim().length > 60
    val notesError = draft.notes.length > 2000
    val valid = !nameError && !notesError && invalidRows.isEmpty()
    val requestClose = {
        if (!editingExisting && draft.exercises.isEmpty()) onDismiss()
        else if (draft != initial) confirmDiscard = true
        else onDismiss()
    }
    fun updateEntry(updated: PlanExerciseDraft) {
        draft = draft.copy(exercises = draft.exercises.map { if (it.id == updated.id) updated else it })
    }
    fun moveEntry(index: Int, destination: Int) {
        if (index !in draft.exercises.indices || destination !in draft.exercises.indices) return
        val reordered = draft.exercises.toMutableList()
        reordered.add(destination, reordered.removeAt(index))
        draft = draft.copy(exercises = reordered)
    }
    ExerciseWorkspaceDialog(if (editingExisting) "编辑训练计划" else "新建训练计划", requestClose, action = {
        Button(onClick = {
            submitted = true
            if (valid) onSave(draft.toModel())
            else {
                invalidRows.firstOrNull()?.let { expandedId = it.id }
                if (notesError) notesExpanded = true
            }
        }, modifier = Modifier.heightIn(min = 48.dp).testTag("plan-save"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) { Text("保存", maxLines = 1, softWrap = false) }
    }) {
        if (submitted && !valid) Text("请检查标红的参数", Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("plan-editor-list"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "heading") {
                val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                Surface(
                    color = if (dark) MaterialTheme.colorScheme.surface else Color.White,
                    shape = RoundedCornerShape(22.dp),
                    shadowElevation = if (dark) 0.dp else 6.dp,
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("训练名称", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        BasicTextField(
                            value = draft.name,
                            onValueChange = { draft = draft.copy(name = it) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("plan-name"),
                            decorationBox = { inner ->
                                if (draft.name.isEmpty()) {
                                    Text("例如：胸与三头", style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f))
                                }
                                inner()
                            },
                        )
                        if (submitted && nameError) {
                            Text("名称最多 60 字", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f))
                        Surface(onClick = { showDatePicker = true }, color = Color.Transparent,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("plan-date")) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Surface(Modifier.size(28.dp), shape = RoundedCornerShape(8.dp), color = StarPalette.BlueTint) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Outlined.CalendarMonth, null, Modifier.size(16.dp), tint = StarPalette.ActionBlue)
                                    }
                                }
                                Text("日期", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Text(draft.scheduledDate, style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        HorizontalDivider(Modifier.padding(start = 38.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f))
                        Surface(onClick = { notesExpanded = !notesExpanded }, color = Color.Transparent,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("plan-notes-toggle")) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Surface(Modifier.size(28.dp), shape = RoundedCornerShape(8.dp), color = StarPalette.BlueTint) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Outlined.EditNote, null, Modifier.size(16.dp), tint = StarPalette.ActionBlue)
                                    }
                                }
                                Text(if (draft.notes.isBlank()) "备注" else "备注 · 已填写",
                                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Icon(if (notesExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null,
                                    Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (notesExpanded) OutlinedTextField(draft.notes, { draft = draft.copy(notes = it) },
                            modifier = Modifier.fillMaxWidth().testTag("plan-notes"), minLines = 2, maxLines = 4,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                focusedContainerColor = MaterialTheme.colorScheme.surface),
                            label = { Text("训练备注（选填）") }, isError = submitted && notesError,
                            supportingText = if (submitted && notesError) ({ Text("备注最多 2000 字") }) else null)
                    }
                }
            }
            if (draft.exercises.isEmpty()) item(key = "empty") {
                Text("还没有动作", Modifier.padding(vertical = 20.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            itemsIndexed(draft.exercises, key = { _, row -> row.id }) { index, row ->
                PlanExerciseCard(row, exerciseById[row.exerciseId], index, draft.exercises.size,
                    expanded = expandedId == row.id, showErrors = submitted,
                    onToggle = { expandedId = if (expandedId == row.id) null else row.id },
                    onChange = ::updateEntry, onUp = { moveEntry(index, index - 1) }, onDown = { moveEntry(index, index + 1) },
                    onRemove = { removalId = row.id }, onReplace = { replacementId = row.id },
                    onDetails = { detailId = row.exerciseId })
            }
        }
        Button(
            onClick = { showPicker = true },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                .heightIn(min = 50.dp).testTag("plan-add-exercises"),
            shape = RoundedCornerShape(25.dp),
            colors = ButtonDefaults.buttonColors(containerColor = StarPalette.ActionBlue, contentColor = Color.White),
        ) {
            Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text("添加动作")
        }
    }
    if (showDatePicker) PlanDatePicker(draft.scheduledDate, onDismiss = { showDatePicker = false },
        onConfirm = { draft = draft.copy(scheduledDate = it); showDatePicker = false })
    if (showPicker) ExerciseSelectionDialog(exercises, excludedIds = draft.exercises.map { it.exerciseId }.toSet(),
        onConfirm = { selected ->
            val existing = draft.exercises.map { it.exerciseId }.toSet()
            val added = selected.distinctBy { it.id }.filterNot { it.id in existing }.map { PlanExerciseDraft(exerciseId = it.id) }
            draft = draft.copy(exercises = draft.exercises + added)
            added.firstOrNull()?.let { expandedId = it.id }
            showPicker = false
        }, onDismiss = { showPicker = false })
    draft.exercises.firstOrNull { it.id == replacementId }?.let { target ->
        ExerciseSelectionDialog(exercises, excludedIds = draft.exercises.map { it.exerciseId }.toSet(), maxSelection = 1,
            title = "替换动作", onDismiss = { replacementId = null }, onConfirm = { selection ->
                selection.singleOrNull()?.let { exercise ->
                    updateEntry(target.copy(exerciseId = exercise.id, weight = "0", reps = "10", seconds = "30"))
                    expandedId = target.id
                }
                replacementId = null
            })
    }
    draft.exercises.firstOrNull { it.id == removalId }?.let { target ->
        StarConfirmationDialog(onDismissRequest = { removalId = null }, title = { Text("移除动作？") },
            text = { Text("将移除「${exerciseById[target.exerciseId]?.name ?: "此动作"}」及其计划参数。") },
            confirmButton = { TextButton(onClick = {
                draft = draft.copy(exercises = draft.exercises.filterNot { it.id == target.id })
                if (expandedId == target.id) expandedId = draft.exercises.firstOrNull()?.id
                removalId = null
            }) { Text("移除", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { removalId = null }) { Text("取消") } })
    }
    exercises.firstOrNull { it.id == detailId }?.let { ExerciseDetailDialog(it, onDismiss = { detailId = null }) }
    if (confirmDiscard) StarConfirmationDialog(onDismissRequest = { confirmDiscard = false }, title = { Text("放弃尚未保存的修改？") },
        text = { Text("当前草稿尚未保存。") }, confirmButton = { TextButton(onClick = onDismiss) { Text("放弃修改") } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("继续编辑") } })
}
