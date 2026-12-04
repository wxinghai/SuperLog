package com.xinghai.starlog.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkoutTimerEditDialog(
    startedAt: Long,
    durationMs: Long,
    onReset: () -> Unit,
    onSave: (Long, Long, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    var start by remember(startedAt) {
        mutableStateOf(Instant.ofEpochMilli(startedAt).atZone(zone).toLocalDateTime())
    }
    var end by remember(durationMs, startedAt) { mutableStateOf(start.plusNanos(durationMs.coerceAtLeast(0L) * 1_000_000L)) }
    var pickerTarget by remember { mutableStateOf<String?>(null) }
    var resetDone by remember { mutableStateOf(false) }
    val duration = java.time.Duration.between(start, end).toMillis().coerceAtLeast(0L)
    val durationText = remember(duration) { clockText(duration) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = { Text("训练时间") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("时长", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.alpha(if (resetDone) 0.55f else 1f))
                Text(durationText, style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.alpha(if (resetDone) 0.55f else 1f))
                TimeRow("开始", start, onClick = { pickerTarget = "date:start" })
                TimeRow("结束", end, onClick = { pickerTarget = "date:end" })
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    onReset()
                    val now = LocalDateTime.now(zone)
                    start = now
                    end = now
                    resetDone = true
                }) { Text("重置") }
                Button(onClick = {
                    onSave(start.atZone(zone).toInstant().toEpochMilli(), duration, resetDone)
                    onDismiss()
                }) { Text("完成") }
            }
        },
    )

    if (pickerTarget?.startsWith("date:") == true) {
        val target = pickerTarget!!.substringAfter(':')
        val current = if (target == "start") start else end
        val dateState = rememberDatePickerState(
            initialSelectedDateMillis = current.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { pickerTarget = null },
            confirmButton = {
                TextButton(onClick = {
                    val selectedMillis = dateState.selectedDateMillis
                    if (selectedMillis != null) {
                        val date = Instant.ofEpochMilli(selectedMillis).atZone(ZoneOffset.UTC).toLocalDate()
                        val changed = LocalDateTime.of(date, current.toLocalTime())
                        if (target == "start") start = changed else end = changed
                    }
                    pickerTarget = "time:$target"
                }) { Text("下一步") }
            },
            dismissButton = { TextButton(onClick = { pickerTarget = null }) { Text("取消") } },
        ) {
            DatePicker(
                state = dateState,
                showModeToggle = false,
                title = {
                    Text(
                        if (target == "start") "选择开始日期" else "选择结束日期",
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp),
                    )
                },
            )
        }
    }
    if (pickerTarget?.startsWith("time:") == true) {
        val target = pickerTarget!!.substringAfter(':')
        val current = if (target == "start") start else end
        TimeSelectDialog(
            title = if (target == "start") "选择开始时间" else "选择结束时间",
            initialTime = current.toLocalTime(),
            onDismiss = { pickerTarget = null },
            onConfirm = { picked ->
                val changed = LocalDateTime.of(current.toLocalDate(), picked)
                if (target == "start") start = changed else end = changed
                pickerTarget = null
            },
        )
    }
}

@Composable
private fun TimeSelectDialog(
    title: String,
    initialTime: LocalTime,
    onDismiss: () -> Unit,
    onConfirm: (LocalTime) -> Unit,
) {
    var hour by remember(initialTime) { mutableIntStateOf(initialTime.hour) }
    var minute by remember(initialTime) { mutableIntStateOf(initialTime.minute) }
    var second by remember(initialTime) { mutableIntStateOf(initialTime.second) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        String.format(Locale.ROOT, "%02d:%02d:%02d", hour, minute, second),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TimeNumberColumn("时", 24, hour, Modifier.weight(1f)) { hour = it }
                    TimeNumberColumn("分", 60, minute, Modifier.weight(1f)) { minute = it }
                    TimeNumberColumn("秒", 60, second, Modifier.weight(1f)) { second = it }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(LocalTime.of(hour, minute, second)) }) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun TimeNumberColumn(
    label: String,
    count: Int,
    selected: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (selected - 1).coerceAtLeast(0))
    val scheme = MaterialTheme.colorScheme
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .height(184.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(scheme.surfaceContainerLow)
                .padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(count) { value ->
                val active = value == selected
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) scheme.primary else scheme.surfaceContainerLow)
                        .clickable { onSelect(value) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        String.format(Locale.ROOT, "%02d", value),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) scheme.onPrimary else scheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun TimeRow(label: String, value: LocalDateTime, onClick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(
                value.format(dateTimeFormatter),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
