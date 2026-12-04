package com.xinghai.starlog.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.domain.TrackingType
import com.xinghai.starlog.domain.WeightUnit
import com.xinghai.starlog.domain.WorkoutExercise
import com.xinghai.starlog.domain.WorkoutSession
import com.xinghai.starlog.ui.theme.starPastel
import com.xinghai.starlog.ui.theme.starGlassColor
import com.xinghai.starlog.ui.theme.StarPalette
import com.xinghai.starlog.ui.theme.starGlassSheen
import com.xinghai.starlog.domain.WorkoutSet
import com.xinghai.starlog.ui.workout.rpeText
import com.xinghai.starlog.ui.workout.weightText
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class HistoryStats(
    val durationMs: Long,
    val completedSets: Int,
    val exerciseCount: Int,
    val volumeKg: Double,
    val reps: Long,
    val timedSeconds: Long,
)

internal fun WorkoutSession.historyStats(): HistoryStats {
    val strength = exercises.filter { it.trackingType == TrackingType.REPS }.flatMap { it.sets }.filter { it.completed }
    val timed = exercises.filter { it.trackingType == TrackingType.TIME }.flatMap { it.sets }.filter { it.completed }
    val end = finishedAt ?: pausedAt ?: startedAt
    val ongoingPause = pausedAt?.let { (end - it).coerceAtLeast(0) } ?: 0
    return HistoryStats(
        durationMs = (end - startedAt - pausedDurationMs - ongoingPause).coerceAtLeast(0),
        completedSets = strength.size + timed.size,
        exerciseCount = exercises.count { it.sets.any { set -> set.completed } },
        volumeKg = strength.sumOf { if (it.weightKg.isFinite()) it.weightKg.coerceAtLeast(0.0) * it.reps.coerceAtLeast(0) else 0.0 },
        reps = strength.sumOf { it.reps.coerceAtLeast(0).toLong() },
        timedSeconds = timed.sumOf { it.seconds.coerceAtLeast(0).toLong() },
    )
}

internal fun historyDate(time: Long): String = DateTimeFormatter.ofPattern("yyyy年M月d日 EEEE HH:mm", Locale.CHINA)
    .format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))

private fun historyTime(time: Long): String = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
    .format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))

internal fun historyNumber(number: Double): String = NumberFormat.getNumberInstance(Locale.CHINA).apply {
    maximumFractionDigits = 2
}.format(number)

internal fun historyDuration(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return when {
        seconds >= 3600 -> "${seconds / 3600} 小时 ${seconds / 60 % 60} 分"
        seconds >= 60 -> "${seconds / 60} 分 ${seconds % 60} 秒"
        else -> "$seconds 秒"
    }
}

@Composable
internal fun HistoryMetricPair(firstLabel: String, firstValue: String, secondLabel: String, secondValue: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(firstLabel to firstValue, secondLabel to secondValue).forEach { (label, value) ->
            Surface(modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                color = starGlassColor(label)) {
                Column(Modifier.starGlassSheen().padding(vertical = 10.dp, horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@Composable
internal fun HistoryExerciseHeader(exercise: WorkoutExercise) {
    val completed = exercise.sets.count { it.completed }
    val skipped = exercise.sets.size - completed
    Surface(color = starPastel(exercise.exerciseId),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp,
            bottomStart = if (completed == 0) 16.dp else 0.dp, bottomEnd = if (completed == 0) 16.dp else 0.dp),
        modifier = Modifier.padding(bottom = if (completed == 0) 10.dp else 0.dp)) {
        Column(Modifier.fillMaxWidth().starGlassSheen().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(exercise.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("${if (exercise.trackingType == TrackingType.TIME) "计时" else "力量"} · 已完成 $completed 组" +
                if (skipped > 0) " · $skipped 组未完成，未计入统计" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun HistorySetRow(exercise: WorkoutExercise, set: WorkoutSet, number: Int, last: Boolean = true) {
    Surface(color = starGlassColor(exercise.exerciseId),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(bottomStart = if (last) 16.dp else 0.dp, bottomEnd = if (last) 16.dp else 0.dp),
        modifier = Modifier.padding(bottom = if (last) 10.dp else 0.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.CheckCircle, "已完成", modifier = Modifier.size(18.dp), tint = StarPalette.GreenInk)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("$number.", style = MaterialTheme.typography.labelMedium)
                val unitLabel = if (exercise.weightUnit == WeightUnit.LBS) "lbs" else "kg"
                val summary = if (exercise.trackingType == TrackingType.TIME) "${set.seconds} 秒"
                else "${weightText(set.weightKg, exercise.weightUnit)} $unitLabel × ${set.reps} 次"
                val withRpe = set.rpe?.let { "$summary · RPE ${rpeText(it)}" } ?: summary
                Text(withRpe,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            set.completedAt?.let { Text(historyTime(it), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
