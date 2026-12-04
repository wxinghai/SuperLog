package com.xinghai.starlog.ui.plans

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import com.xinghai.starlog.ui.components.StarConfirmationDialog
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.domain.TrackingType
import com.xinghai.starlog.ui.exercises.ExerciseArtwork
import com.xinghai.starlog.ui.theme.starGlassSheen

@Composable
internal fun PlanExerciseCard(draft: PlanExerciseDraft, exercise: Exercise?, index: Int, count: Int,
                              expanded: Boolean, showErrors: Boolean, onToggle: () -> Unit,
                              onChange: (PlanExerciseDraft) -> Unit, onUp: () -> Unit, onDown: () -> Unit,
                              onRemove: () -> Unit, onReplace: () -> Unit, onDetails: () -> Unit) {
    val timed = exercise?.trackingType == TrackingType.TIME
    var showMenu by remember { mutableStateOf(false) }
    var showRest by rememberSaveable(draft.id) { mutableStateOf(false) }
    Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().testTag("plan-exercise-${draft.id}"),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface)) {
        Row(Modifier.fillMaxWidth().starGlassSheen()
            .clip(RoundedCornerShape(18.dp))
            .semantics { stateDescription = if (expanded) "已展开" else "已折叠" }
            .clickable(role = Role.Button, onClick = onToggle)
            .testTag("plan-expand-${draft.id}")
            .padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(10.dp)) {
                    ExerciseArtwork(exercise, Modifier.size(40.dp), compact = true)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(exercise?.name ?: "动作已不可用", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
                        softWrap = true)
                    Text("${draft.sets} 组 · ${if (timed) "${draft.seconds} 秒" else "${draft.weight} kg × ${draft.reps}"}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Box {
                IconButton(onClick = { showMenu = true }, modifier = Modifier.size(48.dp).testTag("plan-menu-${draft.id}")) {
                    Icon(Icons.Outlined.MoreHoriz, "动作菜单 ${exercise?.name.orEmpty()}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(text = { Text("动作详情") }, leadingIcon = { Icon(Icons.Outlined.Info, null) },
                        enabled = exercise != null, onClick = { showMenu = false; onDetails() })
                    DropdownMenuItem(text = { Text("组间休息 · ${draft.rest}s") }, leadingIcon = { Icon(Icons.Outlined.Timer, null) },
                        modifier = Modifier.testTag("plan-rest-${draft.id}"), onClick = { showMenu = false; showRest = true })
                    DropdownMenuItem(text = { Text("替换动作") }, leadingIcon = { Icon(Icons.Outlined.SwapHoriz, null) },
                        onClick = { showMenu = false; onReplace() })
                    DropdownMenuItem(text = { Text("上移") }, leadingIcon = { Icon(Icons.Outlined.ArrowUpward, null) },
                        enabled = index > 0, onClick = { showMenu = false; onUp() })
                    DropdownMenuItem(text = { Text("下移") }, leadingIcon = { Icon(Icons.Outlined.ArrowDownward, null) },
                        enabled = index < count - 1, onClick = { showMenu = false; onDown() })
                    DropdownMenuItem(text = { Text("移除动作", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { showMenu = false; onRemove() })
                }
            }
        }
        if (expanded) {
            Column(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (exercise == null) Text("请选择可用动作", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                val fontScale = LocalDensity.current.fontScale
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val fields: @Composable (Modifier) -> Unit = { fieldModifier ->
                        PlanNumericField(draft.sets, { onChange(draft.copy(sets = it)) }, "组数", "组数",
                            showErrors && !positiveInt(draft.sets, 30), fieldModifier, context = "${exercise?.name ?: "动作已不可用"}，计划总组数")
                        PlanNumericField(draft.weight, { onChange(draft.copy(weight = it)) }, "kg", "负重（kg）",
                            showErrors && !validWeight(draft.weight), fieldModifier, decimal = true,
                            context = "${exercise?.name ?: "动作已不可用"}，每一组")
                        if (timed) PlanNumericField(draft.seconds, { onChange(draft.copy(seconds = it)) }, "秒", "每组时长（秒）",
                            showErrors && !positiveInt(draft.seconds, 86400), fieldModifier,
                            context = "${exercise?.name ?: "动作已不可用"}，每一组")
                        else PlanNumericField(draft.reps, { onChange(draft.copy(reps = it)) }, "次数", "每组次数",
                            showErrors && !positiveInt(draft.reps, 999), fieldModifier,
                            context = "${exercise?.name ?: "动作已不可用"}，每一组")
                    }
                    if (maxWidth < 260.dp * fontScale) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            fields(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            fields(Modifier.weight(1f))
                        }
                    }
                }
                if (showErrors && !draft.valid(exercise)) Text("组数 1–30；重量 0–2000 kg；次数 1–999；时长 1–86400 秒；休息 0–3600 秒。",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (showRest) {
        var restDraft by rememberSaveable(draft.id) { mutableStateOf(draft.rest) }
        StarConfirmationDialog(onDismissRequest = { showRest = false }, title = { Text("组间休息") },
            text = { OutlinedTextField(restDraft, { restDraft = it }, label = { Text("组间休息（秒）") },
                modifier = Modifier.testTag("plan-rest-input"), singleLine = true, isError = !validRest(restDraft),
                supportingText = { Text("0–3600 秒，0 表示不计时") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = { TextButton(onClick = { onChange(draft.copy(rest = restDraft)); showRest = false }, enabled = validRest(restDraft)) { Text("确定") } },
            dismissButton = { TextButton(onClick = { showRest = false }) { Text("取消") } })
    }
}

@Composable
private fun PlanNumericField(value: String, onChange: (String) -> Unit, label: String, description: String,
                             error: Boolean, modifier: Modifier, decimal: Boolean = false, context: String) {
    OutlinedTextField(value, onChange, modifier.heightIn(min = 48.dp).semantics {
        contentDescription = description
        stateDescription = context
    }, label = { Text(label) },
        singleLine = true, isError = error, shape = RoundedCornerShape(10.dp),
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum", textAlign = TextAlign.Center),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
        ),
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number, imeAction = ImeAction.Next))
}
