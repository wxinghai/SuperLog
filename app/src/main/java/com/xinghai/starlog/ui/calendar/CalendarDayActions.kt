package com.xinghai.starlog.ui.calendar

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.domain.*
import com.xinghai.starlog.ui.components.StarFullScreenSheet
import com.xinghai.starlog.ui.workout.actualSetText
import com.xinghai.starlog.ui.workout.clockText
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private data class PreviewExercise(val name: String, val sets: List<String>)

@Composable
internal fun CalendarDayActions(
    date: LocalDate, plans: List<TrainingPlan>, workouts: List<WorkoutSession>, unfinished: List<WorkoutSession>,
    initialKey: String, exercises: Map<String, Exercise>,
    canAdd: Boolean = true,
    canEditItem: (String) -> Boolean = { true },
    onDismiss: () -> Unit, onAdd: () -> Unit,
    onEditPlan: (String) -> Unit, onEditWorkout: (String) -> Unit,
) {
    val keys = unfinished.map { "workout:${it.id}" } + plans.map { "plan:${it.id}" } + workouts.map { "workout:${it.id}" }
    val pager = rememberPagerState(initialPage = keys.indexOf(initialKey).coerceAtLeast(0)) { keys.size }
    StarFullScreenSheet(onDismissRequest = onDismiss) {
        Surface(Modifier.fillMaxSize().testTag("calendar-day-actions"), shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
            Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(date.format(DateTimeFormatter.ofPattern("yyyy年M月d日 · EEE", Locale.CHINA)), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (keys.size > 1) Text("${pager.currentPage + 1}/${keys.size}", style = MaterialTheme.typography.labelMedium)
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("calendar-actions-close")) { Icon(Icons.Default.Close, "关闭日期菜单") }
                }
                if (keys.isEmpty()) {
                    if (canAdd) CalendarAddTrainingRow(onAdd, "calendar-add-plan")
                }
                else HorizontalPager(pager, pageSpacing = 12.dp, key = { keys[it] },
                    modifier = Modifier.weight(1f).testTag("calendar-preview-pager")) { index ->
                    val key = keys[index]
                    val id = key.substringAfter(':')
                    val plan = if (key.startsWith("plan:")) plans.first { it.id == id } else null
                    val workout = if (plan == null) (unfinished + workouts).first { it.id == id } else null
                    val history = workout?.finishedAt != null
                    val groups = remember(plan, workout, exercises) {
                        plan?.exercises?.map { slot ->
                            val ex = exercises[slot.exerciseId]
                            PreviewExercise(ex?.name ?: "未知动作", slot.setTargets().map { set ->
                                actualSetText(set.weightKg, set.reps, set.seconds, set.rpe, ex?.trackingType ?: TrackingType.REPS, slot.weightUnit)
                            })
                        } ?: workout!!.exercises.map { ex -> PreviewExercise(ex.name, ex.sets.map { set ->
                            actualSetText(set, ex.trackingType, ex.weightUnit) + if (set.completed) "  ✓" else ""
                        }) }
                    }
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(plan?.name ?: workout!!.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                val status = if (history) "已完成" else workout?.calendarStatus ?: "待训练"
                                Text(buildString {
                                    append("$status · ${groups.size} 个动作 · ${groups.sumOf { it.sets.size }} 组")
                                    if (workout?.hasStarted == true) append(" · ${clockText(WorkoutEngine.elapsedMs(workout))}")
                                }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Surface(Modifier.weight(1f).fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                            LazyColumn(Modifier.fillMaxSize().testTag("preview-sets-$key"), contentPadding = PaddingValues(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (groups.isEmpty()) item { Text("暂无动作", style = MaterialTheme.typography.bodyMedium) }
                                groups.forEachIndexed { group, exercise ->
                                    item {
                                        if (group > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                                        Text(exercise.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    }
                                    itemsIndexed(exercise.sets) { number, detail ->
                                        Text("${number + 1}.  $detail", style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
                                    }
                                }
                                val notes = plan?.notes ?: workout?.notes.orEmpty()
                                if (notes.isNotBlank()) item { Text(notes, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                        if (canAdd || canEditItem(key)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (canAdd) OutlinedButton(onAdd, Modifier.weight(1f).testTag("calendar-add-plan")) { Icon(Icons.Default.Add, null); Text("新增训练") }
                            if (canEditItem(key)) Button(onClick = { if (plan != null) onEditPlan(id) else onEditWorkout(id) },
                                modifier = Modifier.weight(1f).testTag("edit-${if (plan != null) "plan" else "workout"}-$id")) {
                                Icon(Icons.Default.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("编辑")
                            }
                        }
                    }
                }
            }
        }
    }
}
