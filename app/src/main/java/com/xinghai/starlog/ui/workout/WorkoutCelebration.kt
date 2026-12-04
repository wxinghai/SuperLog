package com.xinghai.starlog.ui.workout

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.xinghai.starlog.R
import com.xinghai.starlog.domain.WorkoutEngine
import com.xinghai.starlog.domain.WorkoutSession

@Composable
fun WorkoutCelebration(record: WorkoutSession, onDismiss: () -> Unit) {
    if (record.finishedAt == null) return
    val done = WorkoutEngine.completedSets(record)
    val total = record.exercises.sumOf { it.sets.size }
    val stats = listOf("训练时长" to clockText(WorkoutEngine.elapsedMs(record)),
        "完成组数" to "$done / $total", "训练容量" to "${weightText(WorkoutEngine.volumeKg(record))} kg")
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().testTag("workout-celebration")) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(painterResource(R.drawable.buddy_sunny), null, Modifier.size(84.dp))
                Text("训练完成", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
                Text(record.name, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                stats.forEach { (label, value) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
                Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().testTag("workout-celebration-done"),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF191A1E), contentColor = Color.White)) { Text("收下") }
            }
        }
    }
}
