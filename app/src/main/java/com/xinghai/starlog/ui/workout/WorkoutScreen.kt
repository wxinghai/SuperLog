package com.xinghai.starlog.ui.workout

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.toMutableStateMap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.domain.WorkoutEngine
import com.xinghai.starlog.domain.WeightUnit
import com.xinghai.starlog.domain.WorkoutExercise
import com.xinghai.starlog.domain.WorkoutSession
import com.xinghai.starlog.ui.components.StarConfirmationDialog
import com.xinghai.starlog.ui.exercises.ExerciseDetailDialog
import com.xinghai.starlog.ui.exercises.ExerciseSelectionDialog
import com.xinghai.starlog.ui.theme.StarPalette
import kotlinx.coroutines.delay

private val draftSaver = listSaver<SnapshotStateMap<String, String>, String>(
    save = { map -> map.entries.flatMap { listOf(it.key, it.value) } },
    restore = { entries -> entries.chunked(2).map { it[0] to it[1] }.toMutableStateMap() },
)

private data class Removal(val exerciseId: String, val setId: String?, val label: String)

/** Parent owns persistence, finalization and notifications; parent Scaffold supplies system insets. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkoutScreen(
    session: WorkoutSession,
    exercises: List<Exercise>,
    previousWorkouts: List<WorkoutSession>,
    onUpdate: (WorkoutSession, WorkoutSession) -> Unit,
    onDiscard: () -> Unit,
    onAdjustRest: (String, Int) -> Unit,
    onBack: () -> Unit = {},
    onSaveAndReturn: (WorkoutSession) -> Unit = { onBack() },
    onStartWorkout: () -> Unit = {},
    onDeletePlan: () -> Unit = {},
    onFinishWorkout: () -> Unit = {},
) {
    val update by rememberUpdatedState(onUpdate)
    val drafts = rememberSaveable(session.id, saver = draftSaver) { mutableStateMapOf<String, String>() }
    val editor = remember(session.id) {
        WorkoutEditor(session, drafts) { edited, baseline -> update(edited, baseline) }
    }
    SideEffect { editor.receive(session) }
    val current = editor.session
    val finished = current.finishedAt != null
    var now by remember(session.id) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(session.id, finished, current.hasStarted, current.pausedAt) {
        if (!finished && current.hasStarted && current.pausedAt == null) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1000L - now % 1000L)
            }
        }
    }
    val previous = remember(previousWorkouts, session.id) {
        buildMap<String, WorkoutExercise> {
            previousWorkouts.filter { it.id != session.id && it.finishedAt != null }
                .sortedByDescending { it.finishedAt ?: it.startedAt }.forEach { workout ->
                    workout.exercises.forEach { exercise ->
                        if (exercise.sets.any { it.completed } && !containsKey(exercise.exerciseId))
                            put(exercise.exerciseId, exercise.copy(sets = exercise.sets.filter { it.completed }))
                    }
                }
        }
    }
    val catalog = remember(exercises) { exercises.associateBy { it.id } }
    val rememberedRest = remember(previousWorkouts) { WorkoutEngine.rememberedRestSeconds(previousWorkouts) }
    var expandedIds by rememberSaveable(session.id,
        stateSaver = listSaver<List<String>, String>(save = { listOf("expanded-state") + it }, restore = { it.drop(1) })) {
        mutableStateOf(listOfNotNull(current.exercises.firstOrNull {
            it.sets.isEmpty() || it.sets.any { set -> !set.completed }
        }?.id ?: current.exercises.firstOrNull()?.id))
    }
    var detailId by rememberSaveable(session.id) { mutableStateOf<String?>(null) }
    var replaceId by rememberSaveable(session.id) { mutableStateOf<String?>(null) }
    var replacementId by rememberSaveable(session.id) { mutableStateOf<String?>(null) }
    var notice by rememberSaveable(session.id) { mutableStateOf<String?>(null) }
    var showPicker by rememberSaveable(session.id) { mutableStateOf(false) }
    var showWorkoutSettings by rememberSaveable(session.id) { mutableStateOf(false) }
    var timerEditorOpen by rememberSaveable(session.id) { mutableStateOf(false) }
    var dateEditorOpen by rememberSaveable(session.id) { mutableStateOf(false) }
    var showDiscard by rememberSaveable(session.id) { mutableStateOf(false) }
    var confirmFinish by rememberSaveable(session.id) { mutableStateOf(false) }
    var deletePlan by rememberSaveable(session.id) { mutableStateOf(false) }
    var removal by remember(session.id) { mutableStateOf<Removal?>(null) }
    var numberField by remember(session.id) { mutableStateOf<WorkoutNumberField?>(null) }
    var replaceNumberInput by remember(session.id) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun leaveWorkout() {
        focus.clearFocus()
        editor.commitAll()
        if (current.hasStarted && !finished) onBack()
        else onSaveAndReturn(editor.session)
    }
    fun requestFinish() {
        focus.clearFocus()
        editor.commitAll()
        val done = WorkoutEngine.completedSets(editor.session)
        when {
            done == 0 -> notice = "请至少完成一组再结算。"
            done < editor.session.exercises.sumOf { it.sets.size } -> confirmFinish = true
            else -> onFinishWorkout()
        }
    }
    fun addExercises(selected: List<Exercise>) {
        val added = editor.addExercises(selected, rememberedRest = rememberedRest)
        added.firstOrNull()?.let { expandedIds = (expandedIds + it).distinct() }
    }
    BackHandler(onBack = ::leaveWorkout)

    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val primaryFill = if (dark) scheme.surfaceContainerHigh else Color(0xFF111318)
    val softFill = if (dark) scheme.surfaceContainerHigh else StarPalette.Mist
    BoxWithConstraints(Modifier.fillMaxSize().background(if (dark) scheme.background else Color(0xFFF6F4EE)).imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 760.dp).fillMaxSize(),
        ) {
            val summary: @Composable () -> Unit = { SessionSummary(
                current,
                now,
                editor = editor,
                isPlanDraft = !current.hasStarted,
                onBack = ::leaveWorkout,
                onPause = {
                    val tick = System.currentTimeMillis()
                    now = tick
                    editor.togglePause(tick)
                },
                onStart = {
                    focus.clearFocus()
                    if (editor.commitAll()) onStartWorkout()
                },
                onTimerEditor = {
                    timerEditorOpen = true
                },
                onEditDate = { dateEditorOpen = true },
                onFinish = ::requestFinish,
            ) }
            // Large text or a short landscape window can otherwise consume the whole list viewport.
            val scrollHeader = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f || this@BoxWithConstraints.maxHeight < 420.dp
            if (!scrollHeader) summary()
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f).testTag("workout-list"),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (scrollHeader) item(key = "summary") { summary() }
                // Rest controls are hosted by the app-level floating orb.
                if (current.exercises.isEmpty()) item(key = "empty") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                        Button(onClick = { focus.clearFocus(); showPicker = true },
                            shape = CircleShape, colors = ButtonDefaults.buttonColors(
                                containerColor = primaryFill, contentColor = Color.White,
                            )) {
                            Icon(Icons.Outlined.Add, null)
                            Text("点击下方加动作", Modifier.padding(start = 6.dp))
                        }
                    }
                }
                current.exercises.forEachIndexed { index, exercise ->
                    val last = previous[exercise.exerciseId]?.takeIf { it.trackingType == exercise.trackingType }
                    item(key = "exercise:${exercise.id}") {
                        WorkoutExerciseCard(
                            modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                            exercise = exercise,
                            catalogExercise = catalog[exercise.exerciseId],
                            expanded = exercise.id in expandedIds,
                            canMoveUp = index > 0,
                            canMoveDown = index < current.exercises.lastIndex,
                            onAdjustRest = if (finished) null else { delta -> onAdjustRest(exercise.id, delta) },
                            onToggle = {
                                focus.clearFocus()
                                expandedIds = if (exercise.id in expandedIds) expandedIds - exercise.id
                                    else expandedIds + exercise.id
                            },
                            onDetails = { focus.clearFocus(); detailId = exercise.exerciseId },
                            // Dispatch an intent to the latest parent state, never a replayable editor patch.
                            onToggleUnit = {
                                focus.clearFocus()
                                editor.toggleWeightUnit(exercise.id)
                            },
                            onReplace = {
                                focus.clearFocus()
                                val latest = editor.session.exercises.find { it.id == exercise.id }
                                if (latest?.sets?.any { it.completed } == true)
                                    notice = "这个动作已有完成记录，不能替换。可添加新动作继续训练，保留已有记录。"
                                else if (latest != null) { replacementId = null; replaceId = exercise.id }
                            },
                            onMove = { direction -> focus.clearFocus(); editor.moveExercise(exercise.id, direction) },
                            onRemove = {
                                focus.clearFocus()
                                removal = Removal(exercise.id, null, exercise.name)
                            },
                        ) {
                            exercise.sets.forEachIndexed { setIndex, set ->
                                key(set.id) {
                                    SetRow(editor, exercise, set, setIndex, last?.sets?.getOrNull(setIndex),
                                        onNumberFocus = { field, focused ->
                                            if (focused) {
                                                if (numberField?.key != field.key) replaceNumberInput = true
                                                numberField = field
                                            } else if (numberField?.key == field.key) numberField = null
                                        },
                                        onNumberType = { numberField = it },
                                        onRemove = {
                                            focus.clearFocus()
                                            removal = Removal(exercise.id, set.id, "${exercise.name} · 第 ${setIndex + 1} 组")
                                        })
                                }
                            }
                            AddSetButton {
                                focus.clearFocus()
                                editor.addSet(exercise.id)
                            }
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp)
            ) {
                Surface(shape = CircleShape, color = scheme.surface, shadowElevation = 4.dp) {
                    Row(
                        Modifier.fillMaxWidth().padding(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TextButton(
                            onClick = ::leaveWorkout,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = scheme.onSurfaceVariant),
                        ) {
                            Icon(Icons.Outlined.KeyboardArrowDown, null, modifier = Modifier.size(16.dp))
                            Text("返回", Modifier.padding(start = 5.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = { focus.clearFocus(); showPicker = true },
                            modifier = Modifier.weight(1.2f).heightIn(min = 48.dp).testTag("workout-add-exercise"),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = primaryFill, contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Outlined.Add, null, modifier = Modifier.size(17.dp))
                            Text("加动作", Modifier.padding(start = 5.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                        TextButton(
                            onClick = { focus.clearFocus(); showWorkoutSettings = true },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("workout-settings"),
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = scheme.onSurfaceVariant),
                        ) {
                            Icon(Icons.Outlined.Settings, null, modifier = Modifier.size(16.dp))
                            Text("设置", Modifier.padding(start = 5.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
    if (showWorkoutSettings) {
        WorkoutBottomSheet("训练设置", onDismiss = { showWorkoutSettings = false }) {
            androidx.compose.material3.OutlinedTextField(value = editor.drafts["notes"] ?: current.notes,
                onValueChange = { editor.edit("notes", it) }, label = { Text("训练备注") }, modifier = Modifier.fillMaxWidth())
            if (!finished && current.exercises.isNotEmpty()) Button(
                onClick = { showWorkoutSettings = false; requestFinish() }, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF167451), contentColor = Color.White),
            ) { Text("立即完成并结算") }
            Button(
                onClick = {
                    focus.clearFocus()
                    editor.commitAll()
                    showWorkoutSettings = false
                    onSaveAndReturn(editor.session)
                },
                enabled = true,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("workout-save"),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = primaryFill, contentColor = Color.White),
            ) {
                Icon(Icons.Outlined.Check, null, modifier = Modifier.size(18.dp), tint = Color(0xFF34D399))
                Text("保存返回", Modifier.padding(start = 8.dp))
            }
            if (current.planId != null && !current.hasStarted) TextButton(onClick = { showWorkoutSettings = false; deletePlan = true },
                modifier = Modifier.fillMaxWidth()) { Text("删除计划", color = scheme.error) }
            Button(
                onClick = {
                    showWorkoutSettings = false
                    focus.clearFocus()
                    if (!current.hasStarted) onDiscard() else showDiscard = true
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (dark) scheme.errorContainer else Color(0xFFFEF2F2),
                    contentColor = if (dark) scheme.onErrorContainer else Color(0xFFB91C1C),
                ),
            ) {
                Icon(Icons.Outlined.DeleteOutline, null, modifier = Modifier.size(18.dp))
                Text(
                    when {
                        !current.hasStarted -> if (current.planId == null) "取消新建" else "放弃编辑"
                        finished -> "删除训练记录"
                        else -> "删除训练"
                    },
                    Modifier.padding(start = 8.dp),
                )
            }
        }
    }
    val activeNumberField = numberField
    if (activeNumberField != null) {
        val numberExercise = current.exercises.firstOrNull { it.id == activeNumberField.exerciseId }
        val numberSetIndex = numberExercise?.sets?.indexOfFirst { it.id == activeNumberField.setId } ?: -1
        val numberSet = numberExercise?.sets?.getOrNull(numberSetIndex)
        if (numberExercise != null && numberSet != null && numberSetIndex >= 0) {
            Box(Modifier.fillMaxSize()) {
                WorkoutNumberPad(
                    kind = activeNumberField.kind,
                    setNumber = numberSetIndex + 1,
                    unit = if (numberExercise.weightUnit == WeightUnit.LBS) "lbs" else "kg",
                        canApplyUp = numberSetIndex > 0,
                        canApplyDown = numberSetIndex < numberExercise.sets.lastIndex,
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
                    onKey = { key ->
                        val replaceValue = replaceNumberInput
                        val value = editor.drafts[activeNumberField.key]
                            ?: if (activeNumberField.kind == WorkoutNumberKind.Weight)
                                weightText(numberSet.weightKg, numberExercise.weightUnit)
                            else numberSet.reps.toString()
                        editor.edit(activeNumberField.key,
                            workoutNumberInput(value, key, activeNumberField.kind, replaceValue))
                        replaceNumberInput = false
                    },
                    onToggleUnit = {
                        editor.toggleWeightUnit(numberExercise.id)
                    },
                    onApplyUp = {
                        val field = if (activeNumberField.kind == WorkoutNumberKind.Weight) "weight" else "reps"
                        val raw = editor.drafts[activeNumberField.key]
                            ?: if (activeNumberField.kind == WorkoutNumberKind.Weight)
                                weightText(numberSet.weightKg, numberExercise.weightUnit)
                            else numberSet.reps.toString()
                        editor.applySetValueToDirection(numberExercise.id, numberSet.id, field, raw, -1)
                        replaceNumberInput = false
                    },
                    onApplyDown = {
                        val field = if (activeNumberField.kind == WorkoutNumberKind.Weight) "weight" else "reps"
                        val raw = editor.drafts[activeNumberField.key]
                            ?: if (activeNumberField.kind == WorkoutNumberKind.Weight)
                                weightText(numberSet.weightKg, numberExercise.weightUnit)
                            else numberSet.reps.toString()
                        editor.applySetValueToDirection(numberExercise.id, numberSet.id, field, raw, 1)
                        replaceNumberInput = false
                    },
                    onDone = {
                        editor.commit(activeNumberField.key)
                        numberField = null
                        focus.clearFocus()
                    },
                )
            }
        } else numberField = null
    }
    if (showPicker) ExerciseSelectionDialog(
        exercises = exercises,
        excludedIds = current.exercises.map { it.exerciseId }.toSet(),
        onDismiss = { showPicker = false },
        onConfirm = { selected ->
            addExercises(selected)
            showPicker = false
        },
    )
    if (dateEditorOpen && !current.hasStarted) com.xinghai.starlog.ui.plans.PlanDatePicker(current.calendarDate,
        onDismiss = { dateEditorOpen = false }, onConfirm = { date -> editor.update { it.copy(calendarDate = date) }; dateEditorOpen = false })
    if (timerEditorOpen && current.hasStarted) WorkoutTimerEditDialog(
        startedAt = current.startedAt,
        durationMs = WorkoutEngine.elapsedMs(current, now),
        onReset = { if (finished) editor.setWorkoutStartTime(now, 0, now) else editor.resetWorkoutTimer(now) },
        onSave = { startedAt, duration, wasReset ->
            if (!wasReset) editor.setWorkoutStartTime(startedAt, duration, now)
        },
        onDismiss = { timerEditorOpen = false },
    )
    detailId?.let { id -> catalog[id]?.let { ExerciseDetailDialog(it, onDismiss = { detailId = null }) } }
    replaceId?.let { id ->
        val target = current.exercises.find { it.id == id }
        if (target != null && replacementId == null) ExerciseSelectionDialog(
            exercises = exercises,
            excludedIds = current.exercises.map { it.exerciseId }.toSet(),
            onConfirm = { selected ->
                selected.singleOrNull()?.let { replacementId = it.id }
            },
            onDismiss = { replaceId = null },
            maxSelection = 1,
            title = "替换动作",
        )
        val replacement = replacementId?.let { catalog[it] }
        if (target != null && replacement != null) StarConfirmationDialog(
            onDismissRequest = { replaceId = null; replacementId = null },
            title = { Text(if (editor.hasExerciseDrafts(id)) "放弃未提交输入并替换？" else "替换动作？") },
            text = { Text(buildString {
                append("将「${target.name}」替换为「${replacement.name}」，保留位置和组间休息，重建未完成组的重量、次数或时长。")
                if (editor.hasExerciseDrafts(id)) append("该动作尚未提交的输入（包括无效输入）会被丢弃。")
            }) },
            confirmButton = { TextButton(onClick = {
                if (editor.replaceExercise(id, replacement, discardDrafts = true)) {
                    expandedIds = (expandedIds + id).distinct()
                } else notice = "无法替换：动作可能已有完成记录，或所选动作已在训练中。原记录和输入已保留。"
                replaceId = null
                replacementId = null
            }) { Text("确认替换") } },
            dismissButton = { TextButton(onClick = { replaceId = null; replacementId = null }) { Text("保留原动作") } },
        )
    }
    notice?.let { message -> StarConfirmationDialog(
        onDismissRequest = { notice = null }, title = { Text("保留训练记录") }, text = { Text(message) },
        confirmButton = { TextButton(onClick = { notice = null }) { Text("知道了") } },
    ) }
    if (confirmFinish) StarConfirmationDialog(onDismissRequest = { confirmFinish = false },
        title = { Text("结束并结算本次训练？") },
        text = { Text("已完成 ${WorkoutEngine.completedSets(current)}/${current.exercises.sumOf { it.sets.size }} 组。确认后将结束计时并保存训练记录。") },
        confirmButton = { TextButton(onClick = { confirmFinish = false; onFinishWorkout() }) { Text("确认完成") } },
        dismissButton = { TextButton(onClick = { confirmFinish = false }) { Text("继续训练") } })
    if (deletePlan) StarConfirmationDialog(onDismissRequest = { deletePlan = false }, title = { Text("删除计划？") },
        text = { Text("将删除 ${current.calendarDate} 的「${current.name}」。此操作无法撤销。") },
        confirmButton = { TextButton(onClick = { deletePlan = false; onDeletePlan() }) { Text("删除计划", color = scheme.error) } },
        dismissButton = { TextButton(onClick = { deletePlan = false }) { Text("保留") } })
    if (showDiscard) StarConfirmationDialog(
        onDismissRequest = { showDiscard = false }, title = { Text(if (finished) "删除训练记录？" else "删除本次训练？") },
        text = { Text("本次训练的组数、计时和笔记将被删除，无法撤销。" + if (current.planId != null) "原计划会恢复为待训练计划。" else "") },
        confirmButton = { TextButton(onClick = { showDiscard = false; onDiscard() }) {
            Text(if (finished) "删除记录" else "确认删除", color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(onClick = { showDiscard = false }) { Text("继续训练") } },
    )
    removal?.let { target ->
        StarConfirmationDialog(onDismissRequest = { removal = null }, title = { Text("移除${if (target.setId == null) "动作" else "本组"}？") },
            text = { Text("将移除「${target.label}」及对应记录，此操作无法撤销。") },
            confirmButton = { TextButton(onClick = {
                if (target.setId == null) {
                    editor.removeExercise(target.exerciseId)
                    expandedIds = expandedIds - target.exerciseId
                }
                else editor.removeSet(target.exerciseId, target.setId)
                removal = null
            }) { Text("移除", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { removal = null }) { Text("保留") } })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkoutBottomSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = scheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = null,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Box(Modifier.size(28.dp).background(scheme.surfaceContainer, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Close, "关闭$title", Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
                    }
                }
            }
            content()
        }
    }
}

