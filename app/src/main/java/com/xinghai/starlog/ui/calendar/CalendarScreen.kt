package com.xinghai.starlog.ui.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.domain.*
import com.xinghai.starlog.ui.theme.starDotColor
import com.xinghai.starlog.ui.theme.starSelectedBorder
import com.xinghai.starlog.ui.theme.starSelectedFill
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun CalendarScreen(
    plans: List<TrainingPlan>, workouts: List<WorkoutSession>, activeWorkout: WorkoutSession?,
    exercises: List<Exercise>, inactiveWorkouts: List<WorkoutSession>,
    onEditPlan: (String) -> Unit, onEditWorkout: (String) -> Unit, onCreate: (String) -> Unit,
    returnDate: String? = null, onReturnDateHandled: () -> Unit = {}, onStartPlan: (String) -> Unit = onEditPlan,
    onContinueWorkout: (String) -> Unit = onEditWorkout,
) {
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) { while (true) { today = LocalDate.now(); delay(30_000) } }
    var monthValue by rememberSaveable { mutableStateOf(YearMonth.from(today).toString()) }
    var dateValue by rememberSaveable { mutableStateOf(today.toString()) }
    var preview by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(returnDate) { if (returnDate != null) {
        dateValue = returnDate; monthValue = returnDate.take(7); onReturnDateHandled()
    } }
    val month = YearMonth.parse(monthValue)
    val selected = LocalDate.parse(dateValue)
    val unfinished = listOfNotNull(activeWorkout) + inactiveWorkouts
    val linked = (unfinished + workouts).mapNotNull { it.planId }.toSet()
    val pending = plans.filterNot { it.id in linked }
    val dayPlans = pending.filter { it.scheduledDate == dateValue }
    val dayWorkouts = workouts.filter { it.calendarDate == dateValue }.sortedBy { it.startedAt }
    val dayUnfinished = unfinished.filter { it.calendarDate == dateValue }
    val exerciseById = remember(exercises) { exercises.associateBy { it.id } }
    val counts = (pending.map { it.scheduledDate } + (unfinished + workouts).map { it.calendarDate }).groupingBy { it }.eachCount()
    val dots = counts.mapValues { (_, count) -> CalendarDayDots(List(count.coerceAtMost(3)) { starDotColor("训练") },
        starSelectedFill("训练"), starSelectedBorder("训练")) }
    fun selectMonth(next: YearMonth) {
        monthValue = next.toString()
        dateValue = next.atDay(selected.dayOfMonth.coerceAtMost(next.lengthOfMonth())).toString()
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("calendar-list"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp)) {
                item(key = "summary") {
                    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(24.dp)).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.xinghai.starlog.R.drawable.buddy_coral), null, Modifier.size(54.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Super Log", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
                            Text("已完成 ${workouts.size} 次训练", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                item(key = "month") {
                    Column(Modifier.padding(bottom = 14.dp)) {
                        CalendarMonth(month, selected, today, pendingDates = pending.map { it.scheduledDate }.toSet(),
                            unfinishedStatuses = unfinished.groupBy { it.calendarDate }.mapValues { (_, sessions) -> sessions.map { it.calendarStatus }.distinct() },
                            completedDates = workouts.map { it.calendarDate }.toSet(), dayDots = dots,
                            onPrevious = { selectMonth(month.minusMonths(1)) }, onNext = { selectMonth(month.plusMonths(1)) },
                            onToday = { today = LocalDate.now(); monthValue = YearMonth.from(today).toString(); dateValue = today.toString() },
                            onMonthChange = ::selectMonth, onSelect = {
                                dateValue = it.toString(); monthValue = YearMonth.from(it).toString()
                            })
                    }
                }
                item(key = "day-heading") {
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(selected.format(DateTimeFormatter.ofPattern("M月d日 · EEE", Locale.CHINA)), Modifier.testTag("selected-date"),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
                val ongoingWorkout = unfinished.firstOrNull { it.hasStarted }
                val canCreateNew = ongoingWorkout == null
                items(dayUnfinished, key = { "active:${it.id}" }) { w -> DailyPanelContent {
                    ActiveWorkoutCard(
                        workout = w,
                        canEnter = ongoingWorkout == null || ongoingWorkout.id == w.id,
                        onOpen = { preview = "workout:${w.id}" },
                        onGo = { onContinueWorkout(w.id) },
                    )
                } }
                items(dayPlans, key = { "plan:${it.id}" }) { p -> DailyPanelContent {
                    PendingPlanCard(
                        plan = p,
                        exercises = exerciseById,
                        canEnter = ongoingWorkout == null,
                        onOpen = { preview = "plan:${p.id}" },
                        onGo = { onStartPlan(p.id) },
                    )
                } }
                items(dayWorkouts, key = { "workout:${it.id}" }) { w -> DailyPanelContent { CompletedWorkoutCard(w) { preview = "workout:${w.id}" } } }
                if (canCreateNew) item(key = "add-training") {
                    DailyPanelContent { CalendarAddTrainingRow({ onCreate(dateValue) }, "calendar-create-inline") }
                }
                item(key = "day-panel-bottom") { Spacer(Modifier.fillMaxWidth().height(14.dp).background(MaterialTheme.colorScheme.surface,
                    RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp))) }
            }
            if (activeWorkout?.hasStarted == true && activeWorkout.pausedAt == null) {
                Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
                    ActiveWorkoutBanner(activeWorkout) { onEditWorkout(activeWorkout.id) }
                }
            }
        }
    }
    val ongoingWorkout = unfinished.firstOrNull { it.hasStarted }
    preview?.let { key -> CalendarDayActions(selected, dayPlans, dayWorkouts, dayUnfinished, key, exerciseById,
        canAdd = ongoingWorkout == null,
        canEditItem = { itemKey -> ongoingWorkout == null || itemKey == "workout:${ongoingWorkout.id}" },
        onDismiss = { preview = null }, onAdd = { preview = null; onCreate(dateValue) },
        onEditPlan = { preview = null; onEditPlan(it) }, onEditWorkout = { preview = null; onEditWorkout(it) }) }
}

@Composable
private fun DailyPanelContent(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 4.dp)) { content() }
}
