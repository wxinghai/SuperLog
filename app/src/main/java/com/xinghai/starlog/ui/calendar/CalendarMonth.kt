package com.xinghai.starlog.ui.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xinghai.starlog.ui.theme.starSelectedBorder
import com.xinghai.starlog.ui.theme.starSelectedFill
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.flow.distinctUntilChanged

internal data class CalendarDayDots(
    val colors: List<Color>,
    val selectedFill: Color? = null,
    val selectedBorder: Color? = null,
)

@Composable
internal fun CalendarMonth(
    month: YearMonth,
    selectedDate: LocalDate,
    today: LocalDate,
    pendingDates: Set<String>,
    unfinishedStatuses: Map<String, List<String>>,
    completedDates: Set<String>,
    dayDots: Map<String, CalendarDayDots> = emptyMap(),
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToday: () -> Unit,
    onMonthChange: (YearMonth) -> Unit,
    onSelect: (LocalDate) -> Unit,
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val baseMonth = remember { YearMonth.from(today) }
    val totalPages = 2401
    val basePage = totalPages / 2
    var pickerYear by rememberSaveable { mutableStateOf<Int?>(null) }
    val firstMonth = baseMonth.minusMonths(basePage.toLong())
    val lastMonth = baseMonth.plusMonths(basePage.toLong())
    pickerYear?.let { year ->
        AlertDialog(onDismissRequest = { pickerYear = null }, title = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { pickerYear = year - 1 }, enabled = year > firstMonth.year) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上一年")
                }
                Text("${year}年")
                IconButton(onClick = { pickerYear = year + 1 }, enabled = year < lastMonth.year) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "下一年")
                }
            }
        }, text = {
            Column {
                (1..12).chunked(4).forEach { months ->
                    Row(Modifier.fillMaxWidth()) {
                        months.forEach { number ->
                            val choice = YearMonth.of(year, number)
                            val current = choice == month
                            TextButton(onClick = { pickerYear = null; onMonthChange(choice) }, enabled = choice in firstMonth..lastMonth,
                                modifier = Modifier.weight(1f), contentPadding = PaddingValues(0.dp),
                                colors = ButtonDefaults.textButtonColors(containerColor = if (current) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    contentColor = if (current) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)) { Text("${number}月") }
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { pickerYear = null }) { Text("关闭") } })
    }
    val targetPage = (basePage + ChronoUnit.MONTHS.between(baseMonth, month).toInt())
        .coerceIn(0, totalPages - 1)
    val pagerState = rememberPagerState(initialPage = targetPage, pageCount = { totalPages })
    val latestMonth by rememberUpdatedState(month)
    val latestOnMonthChange by rememberUpdatedState(onMonthChange)
    LaunchedEffect(targetPage) {
        if (pagerState.currentPage != targetPage) {
            pagerState.animateScrollToPage(targetPage)
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                val settledMonth = baseMonth.plusMonths((page - basePage).toLong())
                if (settledMonth != latestMonth) latestOnMonthChange(settledMonth)
            }
    }
    // Keep the compact calendar grid while giving each date a 48dp-high touch target.
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = if (dark) 0.88f else 0.94f),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (dark) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)
            else Color.White.copy(alpha = 0.88f),
        ),
        shadowElevation = if (dark) 0.dp else 3.dp,
    ) {
    Column(
        Modifier.fillMaxWidth()
            .then(
                if (dark) Modifier
                else Modifier.background(
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.Transparent)),
                    RoundedCornerShape(26.dp),
                ),
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            // Keep the original single accessible label while stacking the visual year and month.
            Column(Modifier.weight(1f).testTag("calendar-month").clickable(onClickLabel = "选择年月", role = Role.Button) { pickerYear = month.year }.padding(start = 8.dp)
                .clearAndSetSemantics { text = AnnotatedString("${month.year}年 ${month.monthValue}月") }) {
                Text("${month.year}年", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${month.monthValue}月", style = MaterialTheme.typography.headlineSmall.copy(lineHeight = 30.sp),
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            }
            TextButton(
                onClick = onToday,
                modifier = Modifier.heightIn(min = 48.dp).testTag("calendar-today"),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Box(
                    Modifier.height(32.dp)
                        .shadow(if (dark) 0.dp else 2.dp, CircleShape)
                        .background(if (dark) MaterialTheme.colorScheme.surface else Color.White, CircleShape)
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f), CircleShape)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("今天", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface)
                }
            }
            IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp).testTag("calendar-previous-month")) {
                Box(Modifier.size(32.dp)
                    .shadow(if (dark) 0.dp else 2.dp, CircleShape)
                    .background(if (dark) MaterialTheme.colorScheme.surface else Color.White, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上个月", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
            IconButton(onClick = onNext, modifier = Modifier.size(48.dp).testTag("calendar-next-month")) {
                Box(Modifier.size(32.dp)
                    .shadow(if (dark) 0.dp else 2.dp, CircleShape)
                    .background(if (dark) MaterialTheme.colorScheme.surface else Color.White, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "下个月", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("一", "二", "三", "四", "五", "六", "日").forEach { day ->
                Text(day, Modifier.weight(1f), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) { page ->
            val pageMonth = baseMonth.plusMonths((page - basePage).toLong())
            val offset = pageMonth.atDay(1).dayOfWeek.value - 1
            val weeks = (offset + pageMonth.lengthOfMonth() + 6) / 7
            val firstDate = pageMonth.atDay(1).minusDays(offset.toLong())
            Column(Modifier.fillMaxWidth()) {
                repeat(weeks) { week ->
                    Row(Modifier.fillMaxWidth()) {
                        repeat(7) { column ->
                            val date = firstDate.plusDays((week * 7 + column).toLong())
                            val iso = date.toString()
                            val inMonth = YearMonth.from(date) == pageMonth
                            val selected = date == selectedDate
                            val pending = iso in pendingDates
                            val active = iso in unfinishedStatuses
                            val completed = iso in completedDates
                            val dayStyle = dayDots[iso]
                            val dots = dayStyle?.colors.orEmpty().take(5)
                            val fallbackKey = when {
                                active -> "胸部"
                                pending -> "肩部"
                                completed -> "背部"
                                else -> iso
                            }
                            val selectedFill = dayStyle?.selectedFill ?: starSelectedFill(fallbackKey)
                            val selectedBorder = dayStyle?.selectedBorder ?: starSelectedBorder(fallbackKey)
                            val description = buildList {
                                add(iso)
                                if (date == today) add("今天")
                                if (pending) add("待训练")
                                if (active) addAll(unfinishedStatuses[iso].orEmpty())
                                if (completed) add("已完成")
                            }.joinToString("，")
                            val isCurrentMonthPage = page == pagerState.currentPage
                            val dayModifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                .then(if (isCurrentMonthPage) Modifier.selectable(
                                    selected, role = Role.Button, onClick = { onSelect(date) },
                                ) else Modifier)
                                .testTag(if (isCurrentMonthPage) "calendar-day-$iso" else "calendar-adjacent-day-$page-$iso")
                                .semantics(mergeDescendants = true) { contentDescription = description }
                            Box(dayModifier,
                                contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Box(Modifier.size(32.dp)
                                        .background(if (selected) selectedFill else Color.Transparent, CircleShape)
                                        .then(
                                            when {
                                                selected -> Modifier.border(1.5.dp, selectedBorder, CircleShape)
                                                date == today -> Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                                                else -> Modifier
                                            },
                                        ),
                                        contentAlignment = Alignment.Center) {
                                        Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (inMonth) FontWeight.SemiBold else FontWeight.Normal,
                                            color = when {
                                                selected -> Color.White
                                                !inMonth -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f)
                                                date == today -> MaterialTheme.colorScheme.primary
                                                else -> MaterialTheme.colorScheme.onSurface
                                            })
                                    }
                                    DayDotCluster(dots)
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

@Composable
private fun DayDotCluster(dots: List<Color>) {
    Row(
        Modifier.height(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        dots.take(3).forEach { color ->
            Box(Modifier.size(4.dp).background(color, CircleShape))
        }
    }
}
