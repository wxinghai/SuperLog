package com.xinghai.starlog.ui.exercises

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.domain.Exercise

private val LibraryMuscleGroups = listOf(
    "腿", "胸", "背", "小腿", "腹部", "二头", "三头", "肩", "臀", "手臂", "全身", "其他",
)

private fun libraryMuscleGroup(muscle: String): String {
    val value = muscle.trim().lowercase()
    return when {
        value.contains("小腿") || value.contains("腓肠") || value.contains("比目鱼") -> "小腿"
        value.contains("二头") || value.contains("肱二") -> "二头"
        value.contains("三头") || value.contains("肱三") -> "三头"
        value.contains("腹") || value.contains("核心") || value.contains("腰") -> "腹部"
        value.contains("胸") -> "胸"
        value.contains("背") -> "背"
        value.contains("腿") || value.contains("股四") || value.contains("股二") || value.contains("腘绳") -> "腿"
        value.contains("肩") -> "肩"
        value.contains("臀") -> "臀"
        value.contains("手臂") || value.contains("前臂") || value.contains("肱肌") -> "手臂"
        value.contains("全身") -> "全身"
        else -> "其他"
    }
}
private val LibraryEquipmentSeparator = Regex("[,，、/／]+")
private val LibrarySearchSeparator = Regex("[\\s,，、/／]+")
private val LibraryBodyWeight = Regex("body\\s*weight", RegexOption.IGNORE_CASE)

private fun libraryEquipmentToken(value: String): String {
    val trimmed = value.trim()
    return if (trimmed == "徒手" || trimmed == "自重" || LibraryBodyWeight.matches(trimmed)) {
        "自重"
    } else {
        trimmed
    }
}

private data class LibraryExerciseEntry(val exercise: Exercise, val equipment: List<String>)

@Composable
internal fun ExerciseLibraryBrowser(
    exercises: List<Exercise>,
    onDetails: (Exercise) -> Unit,
    onCreate: () -> Unit,
    modifier: Modifier = Modifier,
    onArtworkDetails: ((Exercise, () -> Rect?) -> Unit)? = null,
    activeArtworkId: String? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var muscle by rememberSaveable { mutableStateOf<String?>(null) }
    val gridState = rememberLazyGridState()
    // This is deliberately transient: restoring saved filters must not reset a restored grid.
    var userFilterChange by remember { mutableIntStateOf(0) }
    LaunchedEffect(userFilterChange) {
        if (userFilterChange > 0) gridState.scrollToItem(0)
    }
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val entries = remember(exercises) {
        exercises.map { exercise ->
            LibraryExerciseEntry(
                exercise,
                exercise.equipment.split(LibraryEquipmentSeparator)
                    .map(::libraryEquipmentToken)
                    .filter(String::isNotEmpty)
                    .distinctBy { it.lowercase() },
            )
        }
    }
    val muscles = remember(exercises) {
        val actualGroups = exercises.map { libraryMuscleGroup(it.muscle) }.toSet()
        LibraryMuscleGroups.filter { it in actualGroups }
    }
    val muscleEntries = remember(entries, muscle) {
        entries.filter { muscle == null || libraryMuscleGroup(it.exercise.muscle) == muscle }
    }
    val searchTokens = remember(query) {
        LibraryBodyWeight.replace(query, "自重").trim().split(LibrarySearchSeparator)
            .filter(String::isNotBlank).map(::libraryEquipmentToken)
    }
    val visibleEntries = remember(muscleEntries, searchTokens) {
        muscleEntries.filter { entry ->
            searchTokens.all { token ->
                entry.exercise.name.contains(token, ignoreCase = true) ||
                    entry.exercise.muscle.contains(token, ignoreCase = true) ||
                    entry.exercise.equipment.contains(token, ignoreCase = true) ||
                    entry.equipment.any { it.contains(token, ignoreCase = true) }
            }
        }
    }
    val filtersActive = query.isNotEmpty() || muscle != null
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val pageColor = if (dark) colors.background else Color(0xFFF6F4EE)
    val controlBorder = if (dark) colors.outlineVariant else Color(0xFFEBE6DC)
    val accent = if (dark) colors.secondary else Color(0xFF16845B)
    val mutedInk = if (dark) colors.onSurfaceVariant else Color(0xFF64748B)

    Column(Modifier.background(pageColor).then(modifier).fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.xinghai.starlog.R.drawable.buddy_coral), null, Modifier.size(42.dp))
            Text("动作库", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = query,
                onValueChange = {
                    if (query != it) {
                        query = it
                        userFilterChange++
                    }
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .shadow(if (dark) 0.dp else 1.dp, CircleShape)
                    .background(colors.surface, CircleShape)
                    .border(1.dp, controlBorder, CircleShape)
                    .testTag("library-search"),
                textStyle = MaterialTheme.typography.bodySmall.copy(color = colors.onSurface),
                cursorBrush = SolidColor(accent),
                singleLine = true,
                decorationBox = { innerTextField ->
                    Row(
                        Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = mutedInk,
                        )
                        Box(Modifier.weight(1f)) {
                            if (query.isEmpty()) {
                                Text(
                                    "搜索动作、肌群或器械",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = mutedInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            innerTextField()
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    keyboard?.hide()
                    focusManager.clearFocus()
                }),
            )
            Surface(
                onClick = onCreate,
                modifier = Modifier.size(48.dp).testTag("library-add"),
                shape = CircleShape,
                color = colors.surface,
                contentColor = accent,
                border = BorderStroke(1.dp, controlBorder),
                shadowElevation = if (dark) 0.dp else 1.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Add, contentDescription = "创建自定义动作", modifier = Modifier.size(20.dp))
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LazyColumn(
                modifier = Modifier.width(62.dp * fontScale.coerceAtMost(1.5f)).fillMaxHeight()
                    .selectableGroup().testTag("library-muscles"),
                contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item(key = "all") {
                    LibraryMuscleItem("全部", "all", muscle == null, dark, accent, mutedInk) {
                        if (muscle != null) {
                            muscle = null
                            userFilterChange++
                        }
                    }
                }
                items(muscles, key = { "muscle:$it" }) { value ->
                    LibraryMuscleItem(value, value, muscle == value, dark, accent, mutedInk) {
                        if (muscle != value) {
                            muscle = value
                            userFilterChange++
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                // Match the prototype's two columns on phones that can fit them. At large font
                // scales and narrow windows the card name needs room to wrap without clipping.
                val columns = when {
                    maxWidth < 210.dp * fontScale -> GridCells.Fixed(1)
                    maxWidth < 440.dp -> GridCells.Fixed(2)
                    else -> GridCells.Adaptive(minSize = 140.dp * fontScale)
                }
                LazyVerticalGrid(
                    columns = columns,
                    state = gridState,
                    modifier = Modifier.fillMaxSize().testTag("library-grid"),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(visibleEntries, key = { it.exercise.id }) { entry ->
                        val exercise = entry.exercise
                        var artworkCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
                        Card(
                            onClick = {
                                if (onArtworkDetails == null) {
                                    onDetails(exercise)
                                } else {
                                    keyboard?.hide()
                                    focusManager.clearFocus()
                                    onArtworkDetails(exercise) { artworkCoordinates?.artworkBoundsOnScreen() }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                                .testTag("library-exercise-${exercise.id}"),
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, if (dark) controlBorder else Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = if (dark) 0.dp else 1.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = colors.surface,
                                contentColor = colors.onSurface,
                            ),
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (dark) colors.surfaceContainerLow else Color(0xFFFFF0E9),
                                ) {
                                    ExerciseArtwork(
                                        exercise,
                                        modifier = Modifier.fillMaxWidth().height(76.dp)
                                            .then(if (onArtworkDetails != null && activeArtworkId == exercise.id) Modifier.alpha(0f) else Modifier)
                                            .then(if (onArtworkDetails == null) Modifier else Modifier.onGloballyPositioned {
                                                artworkCoordinates = it
                                            }),
                                        compact = true,
                                    )
                                }
                                Text(
                                    exercise.name,
                                    modifier = Modifier.fillMaxWidth(),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    maxLines = if (fontScale > 1.3f) 4 else 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (visibleEntries.isEmpty()) {
                    Column(
                        Modifier.align(Alignment.Center).padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            if (exercises.isEmpty()) "暂无动作" else "没有匹配的动作",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        if (filtersActive) {
                            TextButton(
                                onClick = {
                                    query = ""
                                    muscle = null
                                    userFilterChange++
                                    keyboard?.hide()
                                    focusManager.clearFocus()
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("library-reset"),
                            ) { Text("重置筛选") }
                        }
                    }
                }
            }
        }
    }
}

internal fun LayoutCoordinates.artworkBoundsOnScreen(requireUnclipped: Boolean = true): Rect? {
    if (!isAttached || size.width <= 0 || size.height <= 0) return null
    val origin = positionOnScreen()
    if (!origin.x.isFinite() || !origin.y.isFinite()) return null
    if (requireUnclipped) {
        val visible = boundsInWindow()
        if (visible.width + 1 < size.width || visible.height + 1 < size.height) return null
    }
    return Rect(origin.x, origin.y, origin.x + size.width, origin.y + size.height)
}

@Composable
private fun LibraryMuscleItem(
    label: String,
    tag: String,
    selected: Boolean,
    dark: Boolean,
    accent: Color,
    mutedInk: Color,
    onClick: () -> Unit,
) {
    val selectionColor = if (dark) MaterialTheme.colorScheme.primaryContainer else Color(0xFFE6FBF2)
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) selectionColor else Color.Transparent)
            .testTag("library-muscle-$tag")
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            label,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) accent else mutedInk,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            softWrap = true,
        )
    }
}

