package com.xinghai.starlog.ui.plans

import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Material date-picker timestamps describe UTC calendar dates, never local instants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlanDatePicker(date: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = LocalDate.parse(date).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onConfirm(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
            }, enabled = state.selectedDateMillis != null) { Text("确定日期") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    ) {
        DatePicker(state = state, title = { Text("训练日期", Modifier.padding(start = 24.dp, top = 16.dp)) })
    }
}
