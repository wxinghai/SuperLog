package com.xinghai.starlog.ui.exercises

import com.xinghai.starlog.ui.anatomy.MuscleMap
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import com.xinghai.starlog.R
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.ui.components.StarFullScreenSheet
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.domain.TrackingType
import com.xinghai.starlog.ui.theme.StarAmbientBackground
import com.xinghai.starlog.ui.theme.starGlassColor
import com.xinghai.starlog.ui.theme.starGlassBorder
import com.xinghai.starlog.ui.theme.starPastel

/** Shared editor surface. Each caller supplies one scrolling body. */
@Composable
internal fun ExerciseWorkspaceDialog(
    title: String,
    onDismiss: () -> Unit,
    action: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    StarFullScreenSheet(onDismissRequest = onDismiss) {
        StarAmbientBackground(subdued = true) {
            ExerciseWorkspaceContent(title, onDismiss, action = action, content = content)
        }
    }
}

@Composable
internal fun ExerciseWorkspaceContent(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    action: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().background(starGlassColor("全部")).padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "关闭$title") }
            Text(title, Modifier.weight(1f).then(titleModifier), style = MaterialTheme.typography.titleMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            action()
        }
        HorizontalDivider(color = starGlassBorder())
        content()
    }
}

@Composable
internal fun ExerciseFilterRow(label: String, values: List<String>, selected: String?, onSelect: (String?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { ExerciseFilterChip(selected == null, { onSelect(null) }, label = "全部") }
            items(values, key = { it }) { value ->
                ExerciseFilterChip(selected == value, { onSelect(if (selected == value) null else value) }, label = value)
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun ExerciseDetailDialog(exercise: Exercise, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null) {
    var female by rememberSaveable(exercise.id) { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = null, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(exercise.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                IconButton(onDismiss) { Icon(Icons.Default.Close, "关闭动作详情") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExerciseFilterChip(!female, { female = false }, "男性")
                ExerciseFilterChip(female, { female = true }, "女性")
            }
            MuscleMap(exercise.muscle, Modifier.fillMaxWidth().height(216.dp), body = if (female) "female" else "male")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(exercise.equipment, if (exercise.trackingType == TrackingType.TIME) "计时" else "重量 × 次数").filter(String::isNotBlank).forEach { label ->
                    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Text(label, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            if (exercise.instructions.isNotBlank()) Text(exercise.instructions, style = MaterialTheme.typography.bodyMedium)
            if (onDelete != null) TextButton(onClick = onDelete) {
                Icon(Icons.Outlined.DeleteOutline, null, tint = MaterialTheme.colorScheme.error)
                Text("删除动作", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** One visual treatment for filters in the library, selection workspace and custom form. */
@Composable
internal fun ExerciseFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(50),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            selectedContainerColor = starPastel(label),
            selectedLabelColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = Color.Transparent,
            selectedBorderColor = MaterialTheme.colorScheme.primary,
        ),
    )
}

@Composable
internal fun exerciseFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = MaterialTheme.colorScheme.surface,
    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
    errorContainerColor = MaterialTheme.colorScheme.surface,
    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
)
