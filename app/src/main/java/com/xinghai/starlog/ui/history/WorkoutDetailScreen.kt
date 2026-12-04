package com.xinghai.starlog.ui.history

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.domain.WorkoutSession
import com.xinghai.starlog.ui.theme.starGlassBorder
import com.xinghai.starlog.ui.theme.starGlassSheen

@Composable
fun WorkoutDetailScreen(workout: WorkoutSession, onBack: () -> Unit, onDelete: () -> Unit) {
    val stats = remember(workout) { workout.historyStats() }
    LazyColumn(
        modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item(key = "navigation") {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, null)
                    Text("返回日历", Modifier.padding(start = 8.dp))
                }
                Text("训练详情", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface)
                IconButton(onClick = onDelete) {
                    Box(Modifier.size(38.dp).background(MaterialTheme.colorScheme.surface, CircleShape),
                        contentAlignment = Alignment.Center) { Icon(Icons.Outlined.DeleteOutline, "删除本次训练", tint = MaterialTheme.colorScheme.onSurface) }
                }
            }
        }
        item(key = "title") {
            Card(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp), shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface),
                border = BorderStroke(1.dp, starGlassBorder()),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
                Column(Modifier.fillMaxWidth().starGlassSheen().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(workout.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("训练日期 · ${workout.calendarDate}", style = MaterialTheme.typography.bodyMedium)
                    Text("实际开始 · ${historyDate(workout.startedAt)}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    workout.finishedAt?.let { Text("结束于 ${historyDate(it)}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        item(key = "metrics") {
            Surface(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.68f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, starGlassBorder())) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    HistoryMetricPair("有效时长", historyDuration(stats.durationMs), "实际完成", "${stats.completedSets} 组")
                    HistoryMetricPair("训练容量", "${historyNumber(stats.volumeKg)} kg", "累计次数", "${stats.reps} 次")
                    if (stats.timedSeconds > 0) HistoryMetricPair("计时动作", historyDuration(stats.timedSeconds * 1000),
                        "完成动作", "${stats.exerciseCount} 个")
                    Text("仅统计已完成组。容量 = 重量 × 次数；计时动作独立统计。有效时长不含暂停时间。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item(key = "setsHeading") {
            Text("实际表现", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
        }
        if (workout.exercises.isEmpty()) item(key = "noSets") {
            Text("这次训练没有动作记录。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        workout.exercises.forEach { exercise ->
            val completedSets = exercise.sets.withIndex().filter { it.value.completed }
            item(key = "exercise:${exercise.id}") { HistoryExerciseHeader(exercise) }
            items(completedSets, key = { "set:${exercise.id}:${it.value.id}" }) { indexed ->
                HistorySetRow(exercise, indexed.value, indexed.index + 1, last = indexed.index == completedSets.last().index)
            }
        }
        if (workout.notes.isNotBlank()) item(key = "notes") {
            Card(shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("当时的训练笔记", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(workout.notes, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
