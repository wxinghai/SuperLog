package com.xinghai.starlog.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xinghai.starlog.domain.*
import com.xinghai.starlog.ui.calendar.CalendarScreen
import com.xinghai.starlog.ui.theme.StarLogTheme
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CalendarUiTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now()
    private val ex = Exercise("bench", "卧推", "胸", "杠铃", "")
    private val rows = listOf(PlanSet(55.0, 10, 30), PlanSet(70.0, 8, 30), PlanSet(70.0, 8, 30))
    private val plan = TrainingPlan(id = "p", name = "胸部训练", exercises = listOf(PlanExercise(exerciseId = ex.id, targets = rows)))
    private val record = WorkoutSession(id = "history", name = "历史记录", startedAt = 1000, finishedAt = 5000,
        exercises = listOf(WorkoutExercise(exerciseId = ex.id, name = ex.name, sets = listOf(WorkoutSet(weightKg = 67.5, reps = 5, completed = true)))))
    private val edits = mutableListOf<String>()
    private fun show(plans: List<TrainingPlan>, running: WorkoutSession? = null, history: List<WorkoutSession> = emptyList()): StateRestorationTester {
        val tester = StateRestorationTester(compose)
        tester.setContent { StarLogTheme { CalendarScreen(plans, history, running, listOf(ex), emptyList(),
            { edits += it }, { edits += it }, { edits += it }) } }
        return tester
    }
    private fun clickList(tag: String) {
        compose.onNodeWithTag("calendar-list").performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).performClick()
    }
    @Test fun individualSetsIncludingDuplicatesAndLastSetOfLongPlanAreVisible() {
        show(listOf(plan.copy(exercises = plan.exercises.map { it.copy(sets = 30, targets = rows + List(27) { PlanSet(80.0, 5, 30) }) })))
        clickList("calendar-day-$today")
        compose.onNodeWithTag("calendar-day-actions").assertDoesNotExist()
        clickList("plan-p")
        compose.onNodeWithText("1.  55 kg × 10 次").assertIsDisplayed()
        compose.onNodeWithText("2.  70 kg × 8 次").assertIsDisplayed()
        compose.onNodeWithText("3.  70 kg × 8 次").assertIsDisplayed()
        compose.onNodeWithTag("preview-sets-plan:p").performScrollToNode(hasText("30.  80 kg × 5 次"))
        compose.onNodeWithText("30.  80 kg × 5 次").assertIsDisplayed()
        compose.onNodeWithTag("calendar-actions-close").performClick()
        compose.runOnIdle { assertTrue(edits.isEmpty()) }
    }
    @Test fun selectedCardPreviewsItsOwnRecordAndLocksOthersWhileAnotherWorkoutRuns() {
        val running = WorkoutSession(id = "active", name = "训练中", hasStarted = true)
        val tester = show(listOf(plan), running, listOf(record))
        compose.onNodeWithTag("calendar-create-inline").assertDoesNotExist()
        clickList("completed-history")
        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("1.  67.5 kg × 5 次  ✓").assertIsDisplayed()
        compose.onNodeWithTag("edit-workout-history").assertDoesNotExist()
        compose.onNodeWithTag("calendar-actions-close").performClick()
        clickList("plan-p")
        compose.onNodeWithTag("edit-plan-p").assertDoesNotExist()
        compose.runOnIdle { assertTrue(edits.isEmpty()) }
    }
    @Test fun emptyPlansOnOtherDatesCanOpenForEditingAndEmptyDaysCanCreate() {
        val past = today.withDayOfMonth(1)
        val future = today.withDayOfMonth(today.lengthOfMonth())
        show(listOf(plan.copy(scheduledDate = past.toString(), exercises = emptyList()), plan.copy(id = "f", scheduledDate = future.toString())))
        clickList("calendar-day-$past")
        clickList("plan-p")
        compose.onNodeWithTag("edit-plan-p").assertIsEnabled().performClick()
        clickList("calendar-day-$future")
        clickList("plan-f")
        compose.onNodeWithTag("edit-plan-f").performClick()
        val empty = today.withDayOfMonth(12)
        clickList("calendar-day-$empty")
        compose.onNodeWithTag("calendar-day-actions").assertDoesNotExist()
        clickList("calendar-create-inline")
        compose.runOnIdle { assertEquals(listOf("p", "f", empty.toString()), edits) }
    }
    @Test fun viewingALinkedRecordShowsOnlyTheRecordAndLeavesChangesToTheEditor() {
        show(listOf(plan), history = listOf(record.copy(planId = plan.id)))
        clickList("calendar-day-$today")
        clickList("completed-history")
        compose.onNodeWithTag("edit-plan-p").assertDoesNotExist()
        compose.onNodeWithContentDescription("删除").assertDoesNotExist()
        compose.onNodeWithTag("edit-workout-history").assertIsEnabled()
        compose.runOnIdle { assertTrue(edits.isEmpty()) }
    }

    @Test fun continuingAnUnfinishedWorkoutUsesResumeAction() {
        val paused = WorkoutSession(id = "paused", name = "暂停训练", hasStarted = true,
            pausedAt = System.currentTimeMillis(), calendarDate = today.toString())
        var continued: String? = null
        compose.setContent {
            StarLogTheme {
                CalendarScreen(
                    plans = emptyList(), workouts = emptyList(), activeWorkout = paused,
                    exercises = listOf(ex), inactiveWorkouts = emptyList(),
                    onEditPlan = {}, onEditWorkout = { edits += it }, onCreate = {},
                    onContinueWorkout = { continued = it },
                )
            }
        }
        compose.onNodeWithTag("calendar-list")
            .performScrollToNode(hasTestTag("go-workout:paused"))
        compose.onNodeWithText("未完成").assertDoesNotExist()
        compose.onNodeWithTag("go-workout:paused").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals("paused", continued)
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun emptyCalendarWorkoutStartsTicksAndReturnsWithoutExercises() {
        val state = androidx.compose.runtime.mutableStateOf(StoreSnapshot())
        val editing = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            val snapshot = state.value
            StarLogTheme {
                if (!editing.value) {
                    CalendarScreen(snapshot.plans, snapshot.workouts, snapshot.activeWorkout, listOf(ex),
                        snapshot.inactiveWorkouts, {}, {}, { date ->
                            state.value = CalendarEngine.startNew(snapshot, date)
                            editing.value = true
                        })
                } else {
                    val session = checkNotNull(snapshot.activeWorkout)
                    com.xinghai.starlog.ui.workout.WorkoutScreen(session, listOf(ex), emptyList(),
                        onUpdate = { edited, baseline -> state.value = CalendarEngine.applyEditorUpdate(state.value, edited, baseline) },
                        onDiscard = {}, onAdjustRest = { _, _ -> },
                        onSaveAndReturn = { edited ->
                            state.value = CalendarEngine.saveAndReturn(state.value, edited)
                            editing.value = false
                        },
                        onStartWorkout = { state.value = CalendarEngine.beginWorkout(state.value, session.id) })
                }
            }
        }
        clickList("calendar-create-inline")
        compose.onNodeWithText("00:00", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("workout-start").assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithTag("workout-pause").assertIsDisplayed()
        val ticking = SemanticsMatcher("elapsed timer shows positive seconds") { node ->
            node.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }
                .any { it.text.matches(Regex("[0-9]+:[0-5][0-9]")) && it.text != "00:00" }
        } and hasAnyAncestor(hasTestTag("workout-elapsed"))
        compose.waitUntil(10_000) { compose.onAllNodes(ticking, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("workout-back").performClick()
        compose.onNodeWithTag("calendar-list").assertIsDisplayed()
        compose.runOnIdle {
            val saved = (listOfNotNull(state.value.activeWorkout) + state.value.inactiveWorkouts + state.value.workouts).single()
            assertTrue(saved.hasStarted && saved.exercises.isEmpty())
            assertTrue(WorkoutEngine.elapsedMs(saved) >= 1000L)
        }
    }
}
