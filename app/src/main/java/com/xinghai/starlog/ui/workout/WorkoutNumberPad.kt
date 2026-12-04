package com.xinghai.starlog.ui.workout

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal enum class WorkoutNumberKind(val key: String, val label: String) {
    Weight("weight", "重量"),
    Reps("reps", "次数"),
}

internal data class WorkoutNumberField(
    val exerciseId: String,
    val setId: String,
    val kind: WorkoutNumberKind,
) {
    val key: String get() = "$exerciseId:$setId:${kind.key}"
}

private val numberRows = listOf(
    listOf("1", "2", "3"),
    listOf("4", "5", "6"),
    listOf("7", "8", "9"),
    listOf("clear", ".", "0", "delete"),
)

/** First digit replaces the previous value so a set can be edited without selecting its text. */
internal fun workoutNumberInput(value: String, key: String, kind: WorkoutNumberKind, replace: Boolean): String {
    val input = value.replace(',', '.').replace('，', '.')
    if (key == "clear") return ""
    if (key == "delete") return input.dropLast(1)
    val current = if (replace) "" else input
    return when {
        key == "." && kind == WorkoutNumberKind.Weight && '.' !in current -> current.ifEmpty { "0" } + "."
        key.length == 1 && key[0] in '0'..'9' && current.length < 12 ->
            if (current == "0") key else current + key
        else -> value
    }
}

@Composable
internal fun WorkoutNumberPad(
    kind: WorkoutNumberKind,
    setNumber: Int,
    unit: String,
    canApplyUp: Boolean = false,
    canApplyDown: Boolean = false,
    modifier: Modifier = Modifier,
    onKey: (String) -> Unit,
    onToggleUnit: () -> Unit,
    onApplyUp: () -> Unit = {},
    onApplyDown: () -> Unit = {},
    onDone: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth().testTag("workout-number-pad")) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                val rows = numberRows
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Spacer(Modifier.weight(1f))
                        if (kind == WorkoutNumberKind.Weight) {
                            TextButton(onClick = onToggleUnit, modifier = Modifier.testTag("workout-pad-unit")) { Text(unit) }
                        }
                        TextButton(onClick = onApplyUp, enabled = canApplyUp,
                            modifier = Modifier.testTag("workout-pad-up")) { Text("一键改↑") }
                        TextButton(onClick = onApplyDown, enabled = canApplyDown,
                            modifier = Modifier.testTag("workout-pad-down")) { Text("一键改↓") }
                        TextButton(onClick = onDone, modifier = Modifier.testTag("workout-pad-done")) { Text("完成") }
                    }
                    rows.forEach { keys ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            keys.forEach { key ->
                                val enabled = key != "." || kind == WorkoutNumberKind.Weight
                                Surface(
                                    onClick = { onKey(key) },
                                    enabled = enabled,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("workout-pad-$key"),
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (enabled) MaterialTheme.colorScheme.surface
                                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
                                    contentColor = if (enabled) MaterialTheme.colorScheme.onSurface
                                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        when (key) {
                                            "delete" -> Icon(Icons.AutoMirrored.Outlined.Backspace, "退格")
                                            "clear" -> Text("清空", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                            else -> Text(key, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
