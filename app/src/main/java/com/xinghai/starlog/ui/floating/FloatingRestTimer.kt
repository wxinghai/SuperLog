package com.xinghai.starlog.ui.floating

import android.animation.ValueAnimator
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xinghai.starlog.domain.RestTimerEngine
import com.xinghai.starlog.domain.WorkoutSession
import com.xinghai.starlog.R
import com.xinghai.starlog.notifications.RestNotifications
import com.xinghai.starlog.ui.theme.StarPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.roundToInt

/** Lives in the app shell, independently of page scrolling and tab navigation. */
@Composable
fun FloatingRestTimer(
    session: WorkoutSession?, onPause: () -> Unit, onAdjustRest: (Int) -> Unit, onSkip: () -> Unit,
    onReturnToWorkout: () -> Unit, modifier: Modifier = Modifier, showReturn: Boolean = false,
    desktopEnabled: Boolean = false, onEnableDesktop: () -> Unit = {},
    onExpired: (String, Long) -> Unit = { _, _ -> },
) {
    var dockRight by rememberSaveable { mutableStateOf(true) }
    var verticalFraction by rememberSaveable { mutableFloatStateOf(0.73f) }
    var expanded by rememberSaveable(session?.id) { mutableStateOf(false) }
    val hasRest = session?.let { it.restEndsAt != null && it.finishedAt == null } == true
    val active = session?.takeIf { it.restEndsAt != null && it.finishedAt == null }
    val newestCompletion = remember(session?.exercises) {
        session?.exercises?.asSequence()?.flatMap { it.sets.asSequence() }
            ?.filter { it.completed }?.mapNotNull { it.completedAt }?.maxOrNull()
    }
    // Observe the workout even before it has a rest. Its first loaded snapshot is the baseline.
    var previousCompletion by remember(session?.id) { mutableStateOf(newestCompletion) }
    val restStartGlow = remember(session?.id) { Animatable(0f) }
    LaunchedEffect(session?.id, newestCompletion, active != null) {
        val previous = previousCompletion
        previousCompletion = newestCompletion
        restStartGlow.snapTo(0f)
        if (active != null && newestCompletion != null &&
            (previous == null || newestCompletion > previous) &&
            System.currentTimeMillis() - newestCompletion in 0L..2_000L &&
            ValueAnimator.areAnimatorsEnabled()
        ) {
            restStartGlow.animateTo(1f, tween(80))
            restStartGlow.animateTo(0f, tween(200))
        }
    }
    if (session == null || !hasRest && !expanded) return
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(session.id) { while (true) { now = System.currentTimeMillis(); delay(250) } }
    val current = session
    val remaining = if (active == null) 0L else RestTimerEngine.remainingMs(active, now)
    val paused = current.pausedAt != null || current.restPausedAt != null
    val expired = remaining <= 0L
    val context = LocalContext.current
    LaunchedEffect(active?.id, active?.restEndsAt, expired, paused) {
        val ended = active
        if (ended == null || !expired || paused) return@LaunchedEffect
        val deadline = ended.restEndsAt ?: return@LaunchedEffect
        expanded = false
        val reminder = async {
            try {
                RestNotifications.notifyLatest(context, deadline, ended.id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w("FloatingRestTimer", "Could not deliver rest reminder", failure)
            }
        }
        delay(800)
        reminder.await()
        onExpired(ended.id, deadline)
    }
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val ink = if (dark) colors.onSurface else StarPalette.Ink
    val glowColors = listOf(Color(0xFF9CE0FF), Color(0xFF36A8FF), Color(0xFF1678D4))
    val glowBrush = Brush.linearGradient(glowColors)
    val trackColor = if (dark) Color(0xFF3B4348) else Color(0xFFE8EBEA)
    val owner = active?.let(RestTimerEngine::activeRestExercise)
    val panelBrush = Brush.linearGradient(
        if (dark) listOf(Color(0xFA303538), Color(0xFA272B2D), Color(0xFA33383B))
        else listOf(Color(0xFCFFFFFF), Color(0xFAF8F9F8), Color(0xFAF1F4F6)),
    )
    val seconds = (remaining + 999) / 1000
    val timerText = "%02d:%02d".format(seconds / 60, seconds % 60)
    val total = owner?.restSeconds?.coerceAtLeast(1) ?: 90
    val progress = (remaining.toFloat() / (total * 1000f)).coerceIn(0f, 1f)
    BackHandler(enabled = expanded) { expanded = false }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val diameter = 74.dp
        // Keep the glanceable orb legible within its fixed circle; expanded controls retain
        // the full accessibility font scale, and semantics announce the complete time.
        val orbTextScale = density.fontScale.coerceAtMost(1.2f) / density.fontScale
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val sizePx = with(density) { diameter.toPx() }
        val edge = with(density) { 10.dp.toPx() }
        val minX = edge.coerceAtMost((widthPx - sizePx).coerceAtLeast(0f))
        val maxX = (widthPx - sizePx - edge).coerceAtLeast(minX)
        val maxY = (heightPx - sizePx - edge).coerceAtLeast(0f)
        var dragging by remember { mutableStateOf(false) }
        var dragPosition by remember { mutableStateOf<Offset?>(null) }
        var dragEndCount by remember { mutableIntStateOf(0) }
        val dockPosition = Offset(if (dockRight) maxX else minX, verticalFraction * maxY)
        val settledPosition = remember { Animatable(dockPosition, Offset.VectorConverter) }
        val settle = remember { spring<Offset>(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium) }
        LaunchedEffect(dragging, dockPosition, dragEndCount) {
            if (!dragging) {
                // Keep drawing the release point until the animation has taken ownership of it.
                dragPosition?.let { settledPosition.snapTo(it) }
                if (!dragging) {
                    dragPosition = null
                    settledPosition.animateTo(dockPosition, settle)
                }
            }
        }
        var dragStretch by remember { mutableFloatStateOf(0f) }
        var lastMotionEvent by remember { mutableLongStateOf(0L) }
        val shellStretch by animateFloatAsState(dragStretch, tween(90), label = "orb-shell-stretch")
        LaunchedEffect(dragging) {
            if (dragging) {
                snapshotFlow { lastMotionEvent }.collectLatest {
                    delay(70)
                    dragStretch = 0f
                }
            }
        }
        val resistanceRange = with(density) { 44.dp.toPx() }
        val fullStretchSpeed = with(density) { 850.dp.toPx() } / 1000f
        if (expanded) {
            Box(
                modifier = Modifier.fillMaxSize()
                    .background(Color(0xFF20272C).copy(alpha = if (dark) 0.56f else 0.30f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { expanded = false },
                    )
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier.widthIn(max = 316.dp).fillMaxWidth()
                        .shadow(
                            elevation = if (dark) 12.dp else 22.dp,
                            shape = RoundedCornerShape(32.dp),
                            ambientColor = StarPalette.BlueTint,
                            spotColor = StarPalette.ActionBlue.copy(alpha = 0.35f),
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .testTag("rest-controls"),
                    shape = RoundedCornerShape(32.dp),
                    color = Color.Transparent,
                    contentColor = colors.onSurface,
                    border = BorderStroke(
                        1.dp,
                        if (dark) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.92f),
                    ),
                ) {
                    LazyColumn(
                        modifier = Modifier.background(panelBrush),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Image(painterResource(R.drawable.buddy_sky), null, Modifier.size(46.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(owner?.name ?: "组间休息", Modifier.testTag("rest-exercise"),
                                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                        color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(if (remaining == 0L) "休息结束" else if (paused) "休息已暂停" else "组间休息",
                                            Modifier.testTag("rest-panel-status"),
                                        style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                                }
                                IconButton(
                                    onClick = { expanded = false },
                                    modifier = Modifier.size(36.dp)
                                        .background(if (dark) Color(0xFF3A4145) else Color(0xFFF0F3F4), CircleShape)
                                        .testTag("rest-collapse"),
                                ) {
                                    Icon(Icons.Outlined.Close, "收起休息控制", Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                                }
                            }
                        }
                        item {
                            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                                Box(Modifier.size(156.dp), contentAlignment = Alignment.Center) {
                                    Canvas(Modifier.fillMaxSize()) {
                                        val stroke = 8.dp.toPx()
                                        val inset = stroke / 2f
                                        val arcSize = Size(size.width - stroke, size.height - stroke)
                                        drawArc(
                                            color = trackColor,
                                            startAngle = 0f,
                                            sweepAngle = 360f,
                                            useCenter = false,
                                            topLeft = Offset(inset, inset),
                                            size = arcSize,
                                            style = Stroke(stroke, cap = StrokeCap.Round),
                                        )
                                        drawArc(
                                            brush = Brush.linearGradient(glowColors.map { it.copy(alpha = 0.28f) }),
                                            startAngle = -90f,
                                            sweepAngle = progress * 360f,
                                            useCenter = false,
                                            topLeft = Offset(inset, inset),
                                            size = arcSize,
                                            style = Stroke(stroke + 8.dp.toPx(), cap = StrokeCap.Round),
                                        )
                                        drawArc(
                                            brush = glowBrush,
                                            startAngle = -90f,
                                            sweepAngle = progress * 360f,
                                            useCenter = false,
                                            topLeft = Offset(inset, inset),
                                            size = arcSize,
                                            style = Stroke(stroke, cap = StrokeCap.Round),
                                        )
                                    }
                                    Text(timerText, Modifier.testTag("rest-panel-timer"), textAlign = TextAlign.Center,
                                        style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.Bold, color = colors.onSurface)
                                }
                            }
                        }
                        item {
                            val adjustment: @Composable (Int, Modifier) -> Unit = { delta, buttonModifier ->
                                TextButton(onClick = { onAdjustRest(delta) },
                                    enabled = owner != null && active != null && if (delta < 0) owner.restSeconds > 10 else owner.restSeconds < 3600,
                                    modifier = buttonModifier.heightIn(min = 46.dp)
                                        .testTag("rest-${if (delta < 0) "minus" else "plus"}")
                                        .semantics { contentDescription = "${owner?.name.orEmpty()}休息${if (delta < 0) "减少" else "增加"}10秒" },
                                    shape = RoundedCornerShape(23.dp),
                                    colors = ButtonDefaults.textButtonColors(contentColor = ink,
                                        containerColor = if (dark) Color(0xFF3D454A) else StarPalette.BlueTint),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)) {
                                    Text(if (delta < 0) "-10s" else "+10s", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            val finishButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                                Button(
                                    onClick = { expanded = false; onSkip() },
                                    modifier = buttonModifier.heightIn(min = 46.dp).testTag("rest-skip"),
                                    shape = RoundedCornerShape(23.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = StarPalette.ActionBlue,
                                        contentColor = Color.White,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                ) {
                                    Text("完成", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                adjustment(-10, Modifier.weight(1f))
                                adjustment(10, Modifier.weight(1f))
                                finishButton(Modifier.weight(1.15f))
                            }
                        }
                        if (showReturn) item {
                            TextButton(onClick = { expanded = false; onReturnToWorkout() }, modifier = Modifier.fillMaxWidth().testTag("rest-return")) {
                                Text("回到训练")
                            }
                        }
                        if (!desktopEnabled) item {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                TextButton(onClick = { expanded = false; onEnableDesktop() },
                                    modifier = Modifier.heightIn(min = 36.dp).testTag("rest-desktop"),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    colors = ButtonDefaults.textButtonColors(contentColor = colors.onSurfaceVariant)) {
                                    Text("在桌面显示休息球", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!expanded) {
            Box(
                modifier = Modifier.absoluteOffset {
                    val position = dragPosition ?: settledPosition.value
                    IntOffset(position.x.coerceIn(minX, maxX).roundToInt(), position.y.coerceIn(0f, maxY).roundToInt())
                }.size(diameter)
                    .pointerInput(widthPx, heightPx, fullStretchSpeed) {
                        var allowShapeMotion = false
                        detectDragGestures(
                            onDragStart = {
                                allowShapeMotion = ValueAnimator.areAnimatorsEnabled()
                                val position = dragPosition ?: settledPosition.value
                                dragPosition = Offset(position.x.coerceIn(minX, maxX), position.y.coerceIn(0f, maxY))
                                dragging = true
                                dragStretch = 0f
                                expanded = false
                            },
                            onDragEnd = {
                                dragPosition?.let { position ->
                                    dockRight = position.x + sizePx / 2 > widthPx / 2
                                    verticalFraction = if (maxY > 0f) (position.y / maxY).coerceIn(0f, 1f) else 0f
                                }
                                dragStretch = 0f
                                dragging = false
                                dragEndCount++
                            },
                            onDragCancel = {
                                dragStretch = 0f
                                dragging = false
                                dragEndCount++
                            },
                        ) { change, amount ->
                            change.consume()
                            if (allowShapeMotion) {
                                val elapsed = (change.uptimeMillis - change.previousUptimeMillis).coerceIn(8L, 64L)
                                val speed = (amount.x / elapsed / fullStretchSpeed).coerceIn(-1f, 1f)
                                val weight = elapsed / (elapsed + 24f)
                                dragStretch += (speed - dragStretch) * weight
                                lastMotionEvent = change.uptimeMillis
                            }
                            dragPosition?.let { position ->
                                val dx = resistAtEdge(position.x, amount.x, minX, maxX, resistanceRange)
                                val dy = resistAtEdge(position.y, amount.y, 0f, maxY, resistanceRange)
                                dragPosition = Offset(
                                    (position.x + dx).coerceIn(minX, maxX),
                                    (position.y + dy).coerceIn(0f, maxY),
                                )
                            }
                        }
                    },
            ) {
                Box(
                    Modifier.matchParentSize()
                        .graphicsLayer {
                            val stretch = shellStretch
                            scaleX = 1f + abs(stretch) * 0.08f
                            scaleY = 1f - abs(stretch) * 0.035f
                            translationX = 0.8.dp.toPx() * stretch
                        }
                        .shadow(
                            elevation = if (dark) 10.dp else 14.dp,
                            shape = CircleShape,
                            ambientColor = StarPalette.Blue,
                            spotColor = StarPalette.ActionBlue.copy(alpha = 0.35f),
                        )
                        .clip(CircleShape)
                        .background(Brush.radialGradient(glowColors, center = Offset(sizePx * .32f, sizePx * .24f), radius = sizePx * .88f)),
                )
                Box(
                    modifier = Modifier.matchParentSize().clip(CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "展开休息控制") { expanded = true }
                        .testTag("rest-orb")
                        .semantics {
                            contentDescription = "休息悬浮球，${owner?.name.orEmpty()}，$timerText，" +
                                if (paused) "已暂停" else "倒计时中"
                            customActions = listOf(
                                CustomAccessibilityAction("移到左边") { dockRight = false; true },
                                CustomAccessibilityAction("移到右边") { dockRight = true; true },
                                CustomAccessibilityAction("向上移动") { verticalFraction = (verticalFraction - 0.15f).coerceAtLeast(0f); true },
                                CustomAccessibilityAction("向下移动") { verticalFraction = (verticalFraction + 0.15f).coerceAtMost(1f); true },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawOval(Color.White.copy(alpha = .50f), topLeft = Offset(size.width * .22f, size.height * .11f),
                            size = Size(size.width * .29f, size.height * .12f))
                        val stroke = 3.dp.toPx()
                        val inset = 4.dp.toPx()
                        val ringSize = Size(size.width - inset * 2, size.height - inset * 2)
                        drawCircle(
                            color = if (dark) Color.White.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.92f),
                            radius = size.minDimension / 2f - 0.5.dp.toPx(),
                            style = Stroke(1.dp.toPx()),
                        )
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = ringSize,
                            style = Stroke(stroke, cap = StrokeCap.Round),
                        )
                        drawArc(
                            brush = glowBrush,
                            alpha = 0.34f + 0.30f * restStartGlow.value,
                            startAngle = -90f,
                            sweepAngle = progress * 360f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = ringSize,
                            style = Stroke(stroke + 4.dp.toPx(), cap = StrokeCap.Round),
                        )
                        drawArc(
                            brush = glowBrush,
                            startAngle = -90f,
                            sweepAngle = progress * 360f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = ringSize,
                            style = Stroke(stroke, cap = StrokeCap.Round),
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            repeat(2) { Box(Modifier.size(3.dp, 6.dp).background(Color.White, CircleShape)) }
                        }
                        Text(timerText, Modifier.testTag("workout-rest"), color = Color.White, fontSize = 13.5.sp * orbTextScale,
                            fontWeight = FontWeight.Bold, maxLines = 1,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
                        Text(if (paused) "已暂停" else if (expired) "休息结束" else "休息中", color = Color.White,
                            fontSize = 9.sp * orbTextScale, lineHeight = 11.sp * orbTextScale, maxLines = 1)
                    }
                }
            }
        }
    }
}

private fun resistAtEdge(position: Float, delta: Float, minimum: Float, maximum: Float, range: Float): Float {
    if (range <= 0f || delta == 0f) return delta
    val distance = if (delta < 0f) position - minimum else maximum - position
    if (distance >= range) return delta
    val resistance = (0.18f + 0.82f * (distance / range).coerceIn(0f, 1f))
    return delta * resistance
}
