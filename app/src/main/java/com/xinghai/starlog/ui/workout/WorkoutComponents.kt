package com.xinghai.starlog.ui.workout

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import com.xinghai.starlog.R
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.layout.onSizeChanged
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.domain.TrackingType
import com.xinghai.starlog.domain.WeightUnit
import com.xinghai.starlog.domain.WorkoutExercise
import com.xinghai.starlog.domain.WorkoutEngine
import com.xinghai.starlog.domain.WorkoutSession
import com.xinghai.starlog.ui.theme.StarPalette
import com.xinghai.starlog.domain.WorkoutSet
import com.xinghai.starlog.ui.exercises.ExerciseArtwork

@Composable
internal fun SessionSummary(
    session: WorkoutSession,
    now: Long,
    editor: WorkoutEditor,
    isPlanDraft: Boolean,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onTimerEditor: () -> Unit,
    onEditDate: () -> Unit,
    onFinish: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val elapsed = WorkoutEngine.elapsedMs(session, now)
    val title: @Composable (Modifier) -> Unit = { modifier ->
        var wasFocused by remember(session.id) { mutableStateOf(false) }
        val text = editor.drafts["name"] ?: session.name
        val titleStyle = MaterialTheme.typography.titleMedium.copy(
            color = scheme.onSurface,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Start,
        )
        BasicTextField(
            value = text,
            onValueChange = { editor.edit("name", it) },
            singleLine = true,
            textStyle = titleStyle,
            cursorBrush = SolidColor(scheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { editor.commit("name"); focus.clearFocus() }),
            modifier = modifier
                .semantics { contentDescription = "训练名称" }
                .onFocusChanged {
                    if (wasFocused && !it.isFocused) editor.commit("name")
                    wasFocused = it.isFocused
                },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (text.isBlank()) Text("训练名称", style = titleStyle, color = scheme.onSurfaceVariant)
                    inner()
                }
            },
        )
    }
    val back: @Composable () -> Unit = {
        Box(
            Modifier.size(48.dp).testTag("workout-back").clip(CircleShape)
                .clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Surface(Modifier.size(36.dp), shape = CircleShape, color = scheme.surface, shadowElevation = 1.dp) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", Modifier.size(17.dp), tint = scheme.onSurface)
                }
            }
        }
    }
    val timer: @Composable () -> Unit = {
        val finished = session.finishedAt != null
        val started = session.hasStarted && !isPlanDraft
        val running = started && !finished && session.pausedAt == null
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(
                Modifier.heightIn(min = 42.dp).clip(CircleShape).testTag("workout-elapsed")
                    .clickable(
                        enabled = started && (session.pausedAt != null || finished),
                        role = Role.Button,
                        onClick = onTimerEditor,
                    )
                    .semantics {
                        contentDescription = if (session.pausedAt != null || finished) "编辑训练时间" else "训练已用时间"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Surface(shape = CircleShape, color = scheme.surface, shadowElevation = 1.dp) {
                    Row(
                        Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(7.dp).background(
                            if (running) Color(0xFF10B981) else scheme.outline,
                            CircleShape,
                        ))
                        Text(
                            clockText(elapsed),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            fontWeight = FontWeight.ExtraBold,
                            color = scheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            IconButton(
                onClick = if (finished || !started) onStart else onPause,
                modifier = Modifier.size(40.dp).testTag(if (running) "workout-pause" else "workout-start"),
            ) {
                Icon(
                    imageVector = if (running) Icons.Outlined.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (running) "暂停训练" else "开始训练",
                    tint = scheme.primary,
                )
            }
        }
    }
    val setCount = session.exercises.sumOf { it.sets.size }
    val completedCount = session.exercises.sumOf { it.sets.count { set -> set.completed } }
    val dark = scheme.surface.luminance() < 0.5f
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            back()
            title(Modifier.weight(1f).padding(horizontal = 5.dp))
            if (session.finishedAt == null && session.exercises.isNotEmpty()) {
                Button(
                    onClick = onFinish,
                    modifier = Modifier.testTag("workout-finish"),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (dark) scheme.primary else StarPalette.ActionBlue,
                        contentColor = if (dark) scheme.onPrimary else Color.White,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Text("完成", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Surface(shape = RoundedCornerShape(22.dp), color = if (dark) scheme.surfaceContainer else Color(0xFFFFE8D9)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Image(painterResource(if (session.finishedAt == null) R.drawable.buddy_coral else R.drawable.buddy_sunny), null, Modifier.size(46.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(session.calendarDate, Modifier.clickable(enabled = isPlanDraft, onClick = onEditDate),
                        style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    Text("${session.exercises.size} 个动作 · $completedCount/$setCount 组", style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold, color = scheme.onSurface)
                }
                timer()
            }
        }
    }
}

/** Removes two circles from the card so the real page background shows through the notches. */
private class WorkoutTicketShape(private val seamPx: Int) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val outline = RoundedCornerShape(22.dp).createOutline(size, layoutDirection, density)
        val radius = with(density) { 9.dp.toPx() }
        val seam = seamPx.toFloat()
        if (outline !is Outline.Rounded || seam <= radius || seam + radius >= size.height) return outline
        val card = Path().apply { addRoundRect(outline.roundRect) }
        val notches = Path().apply {
            addOval(Rect(-radius, seam - radius, radius, seam + radius))
            addOval(Rect(size.width - radius, seam - radius, size.width + radius, seam + radius))
        }
        return Outline.Generic(Path.combine(PathOperation.Difference, card, notches))
    }
}

@Composable
internal fun WorkoutExerciseCard(
    modifier: Modifier = Modifier,
    exercise: WorkoutExercise,
    catalogExercise: Exercise?,
    expanded: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onAdjustRest: ((Int) -> Unit)?,
    onToggle: () -> Unit,
    onDetails: () -> Unit,
    onToggleUnit: () -> Unit,
    onReplace: () -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
    content: @Composable () -> Unit,
) {
    var menu by remember(exercise.id) { mutableStateOf(false) }
    var seamPx by remember(exercise.id) { mutableIntStateOf(0) }
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val fieldColor = if (dark) scheme.surfaceContainerHigh else StarPalette.Mist
    val shape = remember(expanded, seamPx) {
        if (expanded) WorkoutTicketShape(seamPx) else RoundedCornerShape(22.dp)
    }
    val fontScale = LocalDensity.current.fontScale
    val done = exercise.sets.count { it.completed }
    Surface(
        modifier.fillMaxWidth().testTag("workout-card:${exercise.id}"),
        shape = shape,
        color = scheme.surface,
        contentColor = scheme.onSurface,
        shadowElevation = if (expanded) 2.dp else 1.dp,
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().onSizeChanged { seamPx = it.height }.padding(start = 14.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).heightIn(min = 72.dp)
                        .testTag("workout-expand:${exercise.id}")
                        .semantics { stateDescription = if (expanded) "已展开" else "已折叠" }
                        .clickable(role = Role.Button, onClickLabel = if (expanded) "折叠动作" else "展开动作", onClick = onToggle)
                        .padding(top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(15.dp),
                        color = if (dark) scheme.surfaceContainerHigh else StarPalette.BlueTint,
                    ) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                            ExerciseArtwork(catalogExercise, Modifier.size(38.dp), compact = true)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(exercise.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (expanded) "$done/${exercise.sets.size}" else "$done/${exercise.sets.size} 组 · 已折叠",
                            style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (fontScale < 1.4f) {
                            if (expanded) Text("收起", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                            else Text("展开", Modifier.background(fieldColor, CircleShape).padding(horizontal = 9.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = scheme.primary)
                        }
                        Icon(
                            if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                            null, Modifier.size(17.dp), tint = scheme.onSurfaceVariant,
                        )
                    }
                }
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.size(width = 36.dp, height = 48.dp)
                        .testTag("workout-menu:${exercise.id}")) {
                        Icon(Icons.Outlined.MoreVert, "${exercise.name}更多操作", Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("动作详情") }, leadingIcon = { Icon(Icons.Outlined.Info, null) },
                            enabled = catalogExercise != null, onClick = { menu = false; onDetails() })
                        DropdownMenuItem(text = { Text("替换动作") }, leadingIcon = { Icon(Icons.Outlined.SwapHoriz, null) },
                            onClick = { menu = false; onReplace() })
                        DropdownMenuItem(text = { Text("上移") }, leadingIcon = { Icon(Icons.Outlined.ArrowUpward, null) },
                            enabled = canMoveUp, onClick = { menu = false; onMove(-1) })
                        DropdownMenuItem(text = { Text("下移") }, leadingIcon = { Icon(Icons.Outlined.ArrowDownward, null) },
                            enabled = canMoveDown, onClick = { menu = false; onMove(1) })
                        DropdownMenuItem(text = { Text("删除动作", color = scheme.error) },
                            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = scheme.error) },
                            onClick = { menu = false; onRemove() })
                    }
                }
            }
            if (expanded) {
                Canvas(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp)) {
                    drawLine(
                        color = scheme.outlineVariant,
                        start = Offset(0f, 0f), end = Offset(size.width, 0f),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                    )
                }
                BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 5.dp)) {
                    val constraints = this.constraints
                    Column(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
                        if (constraints.maxWidth >= with(LocalDensity.current) { 280.dp.toPx() * fontScale }) {
                            SetTableHeading(exercise.id, exercise.trackingType, exercise.weightUnit, onToggleUnit)
                        }
                        content()
                    }
                }
            }
        }
    }
}

@Composable
private fun SetTableHeading(
    exerciseId: String,
    trackingType: TrackingType,
    weightUnit: WeightUnit,
    onToggleUnit: () -> Unit,
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("组", Modifier.width(22.dp), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (trackingType == TrackingType.REPS) {
            Box(Modifier.weight(1.15f), contentAlignment = Alignment.Center) {
                Row(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = if (dark) 0.12f else 0.55f))
                        .border(0.75.dp, Color.White.copy(alpha = if (dark) 0.22f else 0.75f), RoundedCornerShape(50))
                        .clickable(role = Role.Button, onClick = onToggleUnit)
                        .testTag("workout-unit-toggle:$exerciseId")
                        .semantics {
                            contentDescription = "切换重量单位，当前 ${if (weightUnit == WeightUnit.LBS) "磅" else "千克"}"
                        }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        if (weightUnit == WeightUnit.LBS) "lbs" else "kg",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Icon(
                        Icons.Outlined.SwapHoriz,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Text(if (trackingType == TrackingType.REPS) "次" else "秒", Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center)
        Text("RPE", Modifier.weight(0.85f), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Text("完成", Modifier.width(40.dp), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.width(36.dp))
    }
}

@Composable
internal fun SetRow(
    editor: WorkoutEditor,
    exercise: WorkoutExercise,
    set: WorkoutSet,
    index: Int,
    previous: WorkoutSet?,
    onNumberFocus: (WorkoutNumberField, Boolean) -> Unit,
    onNumberType: (WorkoutNumberField) -> Unit,
    onRemove: () -> Unit,
) {
    val focus = LocalFocusManager.current
    val fontScale = LocalDensity.current.fontScale
    var menu by remember(set.id) { mutableStateOf(false) }
    val unitLabel = if (exercise.weightUnit == WeightUnit.LBS) "lbs" else "kg"
    val unitName = if (exercise.weightUnit == WeightUnit.LBS) "磅" else "千克"
    val actions: @Composable () -> Unit = {
        val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        val completedColor = if (dark) Color(0xFF345577) else StarPalette.ActionBlue
        val checkColor = Color.White
        val emptyBorder = if (dark) Color(0xFF77828A) else Color(0xFF9AA3A8)
        val completedSurface by animateColorAsState(
            targetValue = if (set.completed) completedColor else Color.Transparent,
            animationSpec = tween(durationMillis = 170),
            label = "set-completion-surface",
        )
        val checkScale by animateFloatAsState(
            targetValue = if (set.completed) 1f else 0.72f,
            animationSpec = if (set.completed) spring(dampingRatio = 0.58f, stiffness = 500f) else tween(120),
            label = "set-completion-check",
        )
        Box(Modifier.size(width = 40.dp, height = 48.dp)
            .toggleable(value = set.completed, role = Role.Checkbox,
                onValueChange = {
                    focus.clearFocus()
                    editor.toggleSet(exercise.id, set.id, System.currentTimeMillis())
                })
            .semantics {
                contentDescription = "${exercise.name}第 ${index + 1} 组${if (set.completed) "取消完成" else "标记完成"}"
            }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(26.dp)
                .background(completedSurface, CircleShape)
                .border(1.4.dp, if (set.completed) completedColor else emptyBorder,
                    CircleShape), contentAlignment = Alignment.Center) {
                if (set.completed) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp).scale(checkScale), tint = checkColor)
            }
        }
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(width = 36.dp, height = 48.dp).testTag("workout-set-menu:${set.id}")) {
                Icon(Icons.Outlined.MoreVert, "${exercise.name}第 ${index + 1} 组更多操作")
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("移除本组", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; onRemove() })
            }
        }
    }
    Surface(color = Color.Transparent,
        modifier = Modifier.testTag("workout-set:${set.id}")) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wrapRows = maxWidth < 280.dp * fontScale
            val fields: @Composable RowScope.() -> Unit = {
                if (exercise.trackingType == TrackingType.REPS) {
                    val weightField = WorkoutNumberField(exercise.id, set.id, WorkoutNumberKind.Weight)
                    val repsField = WorkoutNumberField(exercise.id, set.id, WorkoutNumberKind.Reps)
                    DraftField(editor, "${exercise.id}:${set.id}:weight", weightText(set.weightKg, exercise.weightUnit),
                        unitLabel, KeyboardType.Decimal, Modifier.weight(1.15f), compact = true,
                        description = "${exercise.name}，第 ${index + 1} 组，重量，$unitName", showLabel = wrapRows,
                        onNumberFocus = { onNumberFocus(weightField, it) }, onNumberType = { onNumberType(weightField) })
                    DraftField(editor, "${exercise.id}:${set.id}:reps", set.reps.toString(),
                        "次", KeyboardType.Number, Modifier.weight(1f), compact = true,
                        description = "${exercise.name}，第 ${index + 1} 组，次数", showLabel = wrapRows,
                        onNumberFocus = { onNumberFocus(repsField, it) }, onNumberType = { onNumberType(repsField) })
                } else {
                    DraftField(editor, "${exercise.id}:${set.id}:seconds", set.seconds.toString(),
                        "秒", KeyboardType.Number, Modifier.weight(1f), compact = true,
                        description = "${exercise.name}，第 ${index + 1} 组，时长，秒", showLabel = wrapRows)
                }
                DraftField(editor, "${exercise.id}:${set.id}:rpe", rpeText(set.rpe),
                    "RPE", KeyboardType.Decimal, Modifier.weight(0.85f), compact = true,
                    description = "${exercise.name}，第 ${index + 1} 组，RPE", showLabel = wrapRows, placeholder = "-")
            }
            Column(Modifier.fillMaxWidth()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                if (wrapRows) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("第 ${index + 1} 组", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        actions()
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { fields() }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${index + 1}", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                            modifier = Modifier.width(22.dp).semantics { contentDescription = "第 ${index + 1} 组" })
                        fields()
                        actions()
                    }
                }
                if (previous != null) Text("上次：${actualSetText(previous, exercise.trackingType, exercise.weightUnit)}",
                    modifier = Modifier.padding(start = if (wrapRows) 0.dp else 26.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Drafts live above LazyColumn items, so scrolling cannot throw away an uncommitted edit. */
@Composable
internal fun DraftField(
    editor: WorkoutEditor,
    fieldKey: String,
    value: String,
    label: String,
    keyboardType: KeyboardType,
    modifier: Modifier = Modifier,
    multiline: Boolean = false,
    compact: Boolean = false,
    description: String = label,
    showLabel: Boolean = false,
    placeholder: String = "",
    onNumberFocus: ((Boolean) -> Unit)? = null,
    onNumberType: (() -> Unit)? = null,
) {
    val focus = LocalFocusManager.current
    var wasFocused by remember(fieldKey) { mutableStateOf(false) }
    if (compact) {
        var focused by remember(fieldKey) { mutableStateOf(false) }
        var selectAll by remember(fieldKey) { mutableStateOf(false) }
        val text = editor.drafts[fieldKey] ?: value
        LaunchedEffect(text) { if (focused) selectAll = false }
        Column(modifier) {
            if (showLabel) Text(label, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            BasicTextField(
                value = TextFieldValue(
                    text = text,
                    selection = if (selectAll) TextRange(0, text.length) else TextRange(text.length),
                ),
                onValueChange = { input ->
                    editor.edit(fieldKey, input.text)
                    onNumberType?.invoke()
                },
                singleLine = true,
                readOnly = onNumberFocus != null,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center,
                    fontFeatureSettings = "tnum"),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(
                    keyboardType = keyboardType,
                    imeAction = ImeAction.Done,
                    showKeyboardOnFocus = onNumberFocus == null,
                ),
                keyboardActions = KeyboardActions(onDone = { editor.commit(fieldKey); focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("workout-field:$fieldKey")
                    .semantics { contentDescription = description }.onFocusChanged {
                        if (wasFocused != it.isFocused) onNumberFocus?.invoke(it.isFocused)
                        if (wasFocused && !it.isFocused) editor.commit(fieldKey)
                        if (it.isFocused && !wasFocused && onNumberFocus != null) selectAll = true
                        wasFocused = it.isFocused
                        focused = it.isFocused
                    },
                decorationBox = { innerTextField ->
                    Box(Modifier.padding(vertical = 6.dp)
                        .background(
                            if (MaterialTheme.colorScheme.surface.luminance() < 0.5f)
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            else StarPalette.Mist,
                            RoundedCornerShape(9.dp),
                        )
                        .border(if (focused) 1.dp else 0.dp,
                            if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(8.dp))
                        .padding(horizontal = 4.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                        if ((editor.drafts[fieldKey] ?: value).isEmpty() && placeholder.isNotEmpty()) {
                            Text(
                                placeholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }
        return
    }
    OutlinedTextField(
        value = editor.drafts[fieldKey] ?: value,
        onValueChange = { editor.edit(fieldKey, it) },
        label = { Text(label) },
        singleLine = !multiline,
        minLines = if (multiline) 3 else 1,
        maxLines = if (multiline) 6 else 1,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType,
            imeAction = if (multiline) ImeAction.Default else ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { editor.commit(fieldKey); focus.clearFocus() }),
        shape = RoundedCornerShape(14.dp),
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
        ),
        modifier = modifier.testTag("workout-field:$fieldKey").onFocusChanged {
            if (wasFocused && !it.isFocused) editor.commit(fieldKey)
            wasFocused = it.isFocused
        },
    )
}

@Composable
internal fun AddSetButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) {
        Icon(Icons.Outlined.Add, null)
        Text("添加一组", Modifier.padding(start = 8.dp))
    }
}
