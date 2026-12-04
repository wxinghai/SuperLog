package com.xinghai.starlog.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** Radial washes are drawn once per size change, without bitmap blur or animation. */
@Composable
fun StarAmbientBackground(
    subdued: Boolean = false,
    calendarHero: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val background = MaterialTheme.colorScheme.background
    val heroBrush = if (calendarHero && background.luminance() >= 0.5f) {
        Brush.verticalGradient(
            0f to Color(0xFFFFD6C0),
            0.24f to Color(0xFFFCE6D7),
            0.44f to Color(0xFFF6EFE6),
            0.62f to Color(0xFFF6F4EE),
            1f to Color(0xFFF6F4EE),
        )
    } else {
        Brush.verticalGradient(listOf(background, background))
    }
    Box(Modifier.fillMaxSize().background(heroBrush), content = content)
}

@Composable
fun StarBottomNavigation(page: String, onSelect: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val navigationBase = if (dark) colors.surface.copy(alpha = 0.96f) else Color.White
    Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)
        .padding(horizontal = 16.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            shape = RoundedCornerShape(50), color = navigationBase,
            contentColor = colors.onSurface,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
            shadowElevation = if (dark) 0.dp else 6.dp,
        ) {
            val tabs = listOf(Triple("calendar", "日历", Icons.Outlined.CalendarMonth),
                Triple("library", "动作", Icons.Outlined.FitnessCenter),
                Triple("profile", "我的", Icons.Outlined.PersonOutline))
            val selectedIndex = tabs.indexOfFirst { it.first == page }
            val target = selectedIndex.coerceAtLeast(0).toFloat()
            val leadingEdge = animateFloatAsState(
                targetValue = target,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 900f),
                label = "tab-leading-edge",
            )
            val trailingEdge = animateFloatAsState(
                targetValue = target,
                animationSpec = spring(dampingRatio = 0.94f, stiffness = 440f),
                label = "tab-trailing-edge",
            )
            val indicatorColor = if (dark) StarPalette.ActionBlue.copy(alpha = 0.28f) else StarPalette.BlueTint
            val railPadding = 8.dp
            Row(Modifier.drawWithCache {
                val railStart = railPadding.roundToPx().toFloat()
                val slotWidth = (size.width - 2 * railStart) / tabs.size
                val indicatorWidth = slotWidth - 6.dp.toPx()
                val indicatorTop = 4.dp.toPx()
                val indicatorHeight = size.height - 2 * indicatorTop
                val maxStretch = minOf(slotWidth * 0.26f, 22.dp.toPx())
                val lastIndex = tabs.lastIndex.toFloat()
                val rtl = layoutDirection == LayoutDirection.Rtl
                onDrawBehind {
                    if (selectedIndex >= 0 && indicatorWidth > 0f && indicatorHeight > 0f) {
                        val lead = leadingEdge.value.coerceIn(0f, lastIndex)
                        val trail = trailingEdge.value.coerceIn(0f, lastIndex)
                        val logicalCenter = railStart + slotWidth * (0.5f + lead * 0.6f + trail * 0.4f)
                        val center = if (rtl) size.width - logicalCenter else logicalCenter
                        // Edge separation stretches the pill in either travel direction, including a retarget.
                        val stretch = (abs(lead - trail) * slotWidth).coerceAtMost(maxStretch)
                        val halfWidth = minOf((indicatorWidth + stretch) / 2, center, size.width - center)
                        drawRoundRect(
                            color = indicatorColor,
                            topLeft = Offset(center - halfWidth, indicatorTop),
                            size = Size(halfWidth * 2, indicatorHeight),
                            cornerRadius = CornerRadius(minOf(halfWidth, indicatorHeight / 2)),
                        )
                    }
                }
            }.selectableGroup().padding(horizontal = railPadding, vertical = 4.dp)) {
                tabs.forEach { (id, title, icon) ->
                    val selected = page == id
                    val tint = if (selected) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.72f)
                    Column(Modifier.weight(1f).heightIn(min = 46.dp).clip(RoundedCornerShape(28.dp))
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(id) })
                        .padding(vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Box(Modifier.size(width = 48.dp, height = 20.dp), contentAlignment = Alignment.Center) {
                            Icon(icon, null, Modifier.size(17.dp), tint = tint)
                        }
                        Text(title, color = tint, style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}

/** Paint-only glass highlight: no blur, offscreen layer, or opacity on child content. */
@Composable
fun Modifier.starGlassSheen(): Modifier = this
