package com.xinghai.starlog.ui.exercises

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.ui.theme.starGlassColor
import com.xinghai.starlog.ui.theme.starGlassBorder
import com.xinghai.starlog.ui.theme.starGlassSheen
import com.xinghai.starlog.ui.theme.starPastel

private val SelectionMuscleOrder = listOf(
    "胸部", "背部", "腿部", "肩部", "手臂", "小腿", "臀部", "臀腿", "核心", "全身",
)

/**
 * Stages an ordered, saveable draft. The parent owns persistence and removes this dialog after
 * either callback. Pass existing exercise IDs as [excludedIds], or [maxSelection] = 1 to replace.
 * Confirmation is delivered at most once per dialog instance, even if the parent closes later.
 */
@Composable
internal fun ExerciseSelectionDialog(
    exercises: List<Exercise>,
    excludedIds: Set<String> = emptySet(),
    onConfirm: (List<Exercise>) -> Unit,
    onDismiss: () -> Unit,
    maxSelection: Int = Int.MAX_VALUE,
    title: String = "选择动作",
) {
    var draftIds by rememberSaveable(
        stateSaver = listSaver<List<String>, String>(save = { it }, restore = { it }),
    ) { mutableStateOf(emptyList<String>()) }
    var query by rememberSaveable { mutableStateOf("") }
    var muscle by rememberSaveable { mutableStateOf<String?>(null) }
    var finished by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val limit = maxSelection.coerceAtLeast(0)
    val available = exercises.distinctBy { it.id }.filterNot { it.id in excludedIds }
    val byId = available.associateBy { it.id }
    // Derive validity synchronously so neither the count nor a confirm click can use stale IDs.
    val selectedIds = draftIds.distinct().filter { it in byId }.take(limit)
    val selectedSet = selectedIds.toSet()
    val muscles = remember(available) {
        val actual = available.map { it.muscle }.filter { it.isNotBlank() }.distinct()
        SelectionMuscleOrder.filter { it in actual } + actual.filter { it !in SelectionMuscleOrder }.sorted()
    }
    val activeMuscle = muscle?.takeIf { it in muscles }
    val term = query.trim()
    val results = available.filter { exercise ->
        (activeMuscle == null || exercise.muscle == activeMuscle) &&
            (term.isEmpty() || listOf(exercise.name, exercise.muscle, exercise.equipment)
                .any { it.contains(term, ignoreCase = true) })
    }
    // Prune the stored draft too: an excluded/deleted ID must not reappear selected later.
    SideEffect {
        if (draftIds != selectedIds) draftIds = selectedIds
        if (muscle != activeMuscle) muscle = activeMuscle
    }
    val dismiss: () -> Unit = {
        if (!finished) {
            finished = true
            focusManager.clearFocus()
            onDismiss()
        }
    }

    ExerciseWorkspaceDialog(title, dismiss) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag("exercise-selection-search"),
            singleLine = true,
            placeholder = { Text("搜索动作、肌群或器械") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                    Icon(Icons.Default.Close, "清空搜索")
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            shape = RoundedCornerShape(20.dp),
            colors = exerciseFieldColors(),
        )
        Row(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                modifier = Modifier.width(76.dp * fontScale.coerceAtMost(1.4f)).fillMaxHeight()
                    .selectableGroup(),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "all") {
                    SelectionMuscleItem(
                        label = "全部",
                        selected = activeMuscle == null,
                        onClick = { muscle = null },
                        modifier = Modifier.testTag("exercise-selection-filter-all"),
                    )
                }
                items(muscles, key = { it }) { value ->
                    SelectionMuscleItem(
                        label = value,
                        selected = activeMuscle == value,
                        onClick = { muscle = if (activeMuscle == value) null else value },
                        modifier = Modifier.testTag("exercise-selection-filter-$value"),
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            Box(Modifier.weight(1f).fillMaxHeight().padding(end = 10.dp)) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 112.dp * fontScale),
                    modifier = Modifier.fillMaxSize().testTag("exercise-selection-list"),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (results.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                when {
                                    exercises.isEmpty() -> "动作库还是空的"
                                    available.isEmpty() -> "没有可添加的动作"
                                    else -> "没有找到匹配动作"
                                },
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                when {
                                    exercises.isEmpty() -> "请先在动作库中创建动作。"
                                    available.isEmpty() -> "当前动作已全部加入，请返回继续编辑。"
                                    else -> "换个关键词或部位；已选动作会保留。"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (term.isNotEmpty() || activeMuscle != null) TextButton(onClick = {
                                query = ""
                                muscle = null
                            }) { Text("重置筛选") }
                        }
                    }
                    items(results, key = { it.id }) { exercise ->
                        val selected = exercise.id in selectedSet
                        ExerciseChoiceCard(
                            exercise = exercise,
                            selected = selected,
                            enabled = !finished && (selected || limit == 1 || selectedIds.size < limit),
                            onToggle = {
                                if (!finished) draftIds = when {
                                    selected -> selectedIds - exercise.id
                                    limit == 1 -> listOf(exercise.id)
                                    selectedIds.size < limit -> selectedIds + exercise.id
                                    else -> selectedIds
                                }
                            },
                        )
                    }
                }
            }
        }
        // Outside the scrolling grid; the shared workspace applies IME and system-bar insets.
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        Button(
            onClick = {
                if (!finished) {
                    val selection = selectedIds.mapNotNull(byId::get)
                    if (selection.isNotEmpty()) {
                        finished = true
                        focusManager.clearFocus()
                        onConfirm(selection)
                    }
                }
            },
            enabled = selectedIds.isNotEmpty() && !finished,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                .heightIn(min = 48.dp).testTag("exercise-selection-confirm"),
        ) {
            Text(if (maxSelection == 1) "替换动作" else "添加 ${selectedIds.size} 个动作")
        }
    }
}

@Composable
private fun SelectionMuscleItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxWidth().heightIn(min = 46.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) starPastel(label) else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            softWrap = true,
        )
    }
}

@Composable
private fun ExerciseChoiceCard(
    exercise: Exercise,
    selected: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val largeText = LocalDensity.current.fontScale > 1.3f
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("exercise-choice-${exercise.id}")
            .semantics { this.selected = selected }
            .toggleable(value = selected, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() }),
        shape = RoundedCornerShape(20.dp),
        color = if (selected) starPastel(exercise.muscle) else colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) colors.primary
            else if (dark) colors.outlineVariant else Color.White),
        shadowElevation = if (dark) 0.dp else 1.dp,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (dark) colors.surfaceContainerLow else Color(0xFFFFF0E9),
            ) {
                ExerciseArtwork(exercise, Modifier.fillMaxWidth().height(76.dp), compact = true)
            }
            Text(exercise.name, Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                maxLines = if (largeText) 4 else 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(exercise.muscle, exercise.equipment).filter { it.isNotBlank() }.joinToString(" · "),
                Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                maxLines = if (largeText) 3 else 1, overflow = TextOverflow.Ellipsis,
                color = colors.onSurfaceVariant)
        }
    }
}
