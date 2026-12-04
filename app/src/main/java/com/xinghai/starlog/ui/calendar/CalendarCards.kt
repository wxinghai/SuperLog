package com.xinghai.starlog.ui.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.R
import com.xinghai.starlog.domain.TrainingPlan
import com.xinghai.starlog.domain.WorkoutSession
import com.xinghai.starlog.ui.history.historyDuration
import com.xinghai.starlog.ui.history.historyStats
import com.xinghai.starlog.ui.workout.clockText
import kotlinx.coroutines.delay

private val ScheduleInk = Color(0xFF111318)
private val ScheduleAccentSurface = Color(0xFFFFF0E9)

internal val WorkoutSession.calendarStatus: String get() = when {
    !hasStarted -> "待训练"
    pausedAt != null -> "暂停中"
    else -> "进行中"
}

@Composable
internal fun CalendarAddTrainingRow(onAdd: () -> Unit, buttonTag: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    Surface(
        onClick = onAdd,
        modifier = modifier.fillMaxWidth().testTag(buttonTag),
        shape = RoundedCornerShape(16.dp),
        color = if (dark) colors.surfaceContainerHigh else Color(0xFFFAF8F3),
        contentColor = colors.primary,
        border = BorderStroke(1.dp, if (dark) colors.outlineVariant else Color(0xFFEBE6DC)),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("新增训练", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun PendingPlanCard(
    plan: TrainingPlan,
    exercises: Map<String, Exercise>,
    canEnter: Boolean = true,
    onOpen: () -> Unit,
    onGo: () -> Unit = onOpen,
) {
    val subtitle = if (plan.exercises.isNotEmpty()) {
        plan.exercises.take(4).joinToString(" · ") { exercises[it.exerciseId]?.name ?: "动作已不可用" }
    } else plan.notes.ifBlank { null }
    SummaryRow(
        tag = "plan-${plan.id}",
        artwork = R.drawable.buddy_mint,
        name = plan.name,
        trailing = "${plan.exercises.size} 动作 · ${plan.exercises.sumOf { it.sets.toLong() }} 组",
        subtitle = subtitle,
        goTag = if (canEnter) "go-plan-${plan.id}" else null,
        onGo = if (canEnter) onGo else null,
        onOpen = onOpen,
    )
}

@Composable
internal fun ActiveWorkoutCard(
    workout: WorkoutSession,
    canEnter: Boolean = true,
    onOpen: () -> Unit,
    onGo: () -> Unit = onOpen,
) {
    val done = workout.exercises.sumOf { exercise -> exercise.sets.count { it.completed } }
    val total = workout.exercises.sumOf { it.sets.size }
    SummaryRow(
        tag = "active-${workout.id}",
        artwork = R.drawable.buddy_coral,
        name = workout.name,
        trailing = if (total > 0) "$done/$total 组" else "$done 组",
        subtitle = null,
        goTag = if (canEnter) "go-workout:${workout.id}" else null,
        onGo = if (canEnter) onGo else null,
        onOpen = onOpen,
    )
}

@Composable
internal fun ActiveWorkoutBanner(workout: WorkoutSession, onOpen: () -> Unit) {
    var now by remember(workout.id) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(workout.id, workout.pausedAt) {
        while (workout.pausedAt == null) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val paused = workout.pausedAt != null
    val elapsed = ((workout.pausedAt ?: now) - workout.startedAt - workout.pausedDurationMs).coerceAtLeast(0L)
    Surface(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth().testTag("calendar-active-banner"),
        shape = CircleShape,
        color = ScheduleInk,
        contentColor = Color.White,
        shadowElevation = 4.dp,
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).background(if (paused) Color(0xFFFFC857) else Color(0xFF6EE7B7), CircleShape))
            Column(Modifier.weight(1f)) {
                Text(workout.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (paused) "训练未完成" else "训练进行中", style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFBDC6D7))
            }
            Text(clockText(elapsed), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = Color(0xFFAAC7FD), maxLines = 1, softWrap = false)
            Icon(Icons.Outlined.ExpandLess, "展开训练", modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun CompletedWorkoutCard(workout: WorkoutSession, onOpen: () -> Unit) {
    val stats = workout.historyStats()
    SummaryRow(
        tag = "completed-${workout.id}",
        artwork = R.drawable.buddy_sunny,
        name = workout.name,
        trailing = "${historyDuration(stats.durationMs)} · ${stats.completedSets} 组",
        subtitle = workout.exercises.take(4).joinToString(" · ") { it.name }.ifBlank { null },
        onOpen = onOpen,
    )
}

@Composable
private fun SummaryRow(
    tag: String,
    artwork: Int,
    name: String,
    trailing: String,
    subtitle: String?,
    goTag: String? = null,
    onGo: (() -> Unit)? = null,
    onOpen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    Surface(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth().testTag(tag),
        shape = RoundedCornerShape(16.dp),
        color = if (dark) colors.surfaceContainerHigh else Color(0xFFFAF8F3),
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, if (dark) colors.outlineVariant else Color(0xFFEBE6DC)),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Image(painterResource(artwork), null, Modifier.size(36.dp))
        Column(Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    trailing,
                    Modifier.background(if (dark) colors.primaryContainer else ScheduleAccentSurface, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (dark) colors.onPrimaryContainer else colors.primary,
                )
            }
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onGo != null) {
            Button(
                onClick = onGo,
                modifier = Modifier.heightIn(min = 34.dp).then(if (goTag != null) Modifier.testTag(goTag) else Modifier),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text("GO!!", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.ExtraBold)
            }
        }
        }
    }
}
