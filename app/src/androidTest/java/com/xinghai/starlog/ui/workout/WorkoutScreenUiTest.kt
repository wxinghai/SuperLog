package com.xinghai.starlog.ui.workout

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.domain.CalendarEngine
import com.xinghai.starlog.domain.StoreSnapshot
import com.xinghai.starlog.domain.TrackingType
import com.xinghai.starlog.domain.WorkoutExercise
import com.xinghai.starlog.domain.WorkoutSession
import com.xinghai.starlog.domain.WorkoutSet
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.domain.RestTimerEngine
import com.xinghai.starlog.ui.floating.FloatingRestTimer
import com.xinghai.starlog.ui.theme.StarLogTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkoutScreenUiTest {
    @get:Rule val compose = createComposeRule()
    private val press = Exercise("press", "哑铃卧推", "胸部", "哑铃", "缓慢下放。")
    private val plank = Exercise("plank", "平板支撑", "核心", "自重", "保持稳定。", TrackingType.TIME)
    private val hold = Exercise("hold", "靠墙静蹲", "腿部", "自重", "保持稳定。", TrackingType.TIME)
    private val row = Exercise("row", "哑铃划船", "背部", "哑铃", "收紧背部。")
    private val catalog get() = listOf(press, plank, hold, row)

    private class Host(initial: WorkoutSession) {
        var session by mutableStateOf(initial)
        val updates = mutableListOf<WorkoutSession>()
        val adjustments = mutableListOf<Pair<String, Int>>()
    }

    private fun initialSession(): WorkoutSession = WorkoutSession(
        id = "workout", name = "今日训练", startedAt = 1_000L,
        exercises = listOf(
            WorkoutExercise(id = "first", exerciseId = press.id, name = press.name,
                sets = listOf(WorkoutSet(id = "first-set"))),
            WorkoutExercise(id = "second", exerciseId = plank.id, name = plank.name,
                trackingType = TrackingType.TIME, sets = listOf(WorkoutSet(id = "second-set"))),
        ),
    )

    private fun show(initial: WorkoutSession = initialSession(), restoration: StateRestorationTester? = null): Host {
        val host = Host(initial)
        val content: @Composable () -> Unit = {
            StarLogTheme {
                Box {
                WorkoutScreen(host.session, catalog, emptyList(),
                    onUpdate = { edited, _ -> host.updates += edited; host.session = edited }, onDiscard = {},
                    onStartWorkout = { host.session = CalendarEngine.beginWorkout(StoreSnapshot(activeWorkout = host.session), host.session.id).activeWorkout!! },
                    onAdjustRest = { id, delta ->
                        host.adjustments += id to delta
                        host.session = RestTimerEngine.adjustExerciseRest(host.session, id, delta)
                    })
                FloatingRestTimer(host.session,
                    onPause = { host.session = RestTimerEngine.togglePause(host.session) },
                    onAdjustRest = { delta -> host.session = RestTimerEngine.adjustActiveRest(host.session, delta) },
                    onSkip = { host.session = RestTimerEngine.skip(host.session) },
                    onReturnToWorkout = {}, desktopEnabled = true)
                }
            }
        }
        if (restoration == null) compose.setContent(content) else restoration.setContent(content)
        return host
    }

    private fun editNumber(key: String, vararg keys: String) {
        compose.onNodeWithTag("workout-field:$key").performClick()
        compose.onNodeWithTag("workout-number-pad").assertIsDisplayed()
        keys.forEach { compose.onNodeWithTag("workout-pad-$it").performClick() }
        compose.onNodeWithTag("workout-pad-done").performClick()
        compose.onNodeWithTag("workout-number-pad").assertDoesNotExist()
    }

    private fun assertNumber(key: String, value: String) {
        compose.onNodeWithTag("workout-field:$key").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(value)),
        )
    }

    private fun card(id: String) {
        compose.onNodeWithTag("workout-list").performScrollToNode(hasTestTag("workout-card:$id"))
    }

    private fun toggle(id: String) {
        card(id)
        compose.onNodeWithTag("workout-expand:$id").performClick()
    }

    private fun menu(id: String, label: String) {
        card(id)
        compose.onNodeWithTag("workout-menu:$id").performClick()
        compose.onNodeWithText(label).performClick()
    }

    private fun select(exercise: Exercise) {
        compose.onNodeWithTag("exercise-selection-list")
            .performScrollToNode(hasTestTag("exercise-choice-${exercise.id}"))
        compose.onNodeWithTag("exercise-choice-${exercise.id}").performClick()
    }

    @Test
    fun completingASetWhilePausedResumesWorkoutAndStartsRest() {
        val host = show(initialSession().copy(hasStarted = false))
        compose.onNodeWithTag("workout-elapsed").assert(hasAnyDescendant(hasText("00:00")) or hasText("00:00"))
        compose.runOnIdle { assertFalse(host.session.hasStarted) }
        compose.onNodeWithTag("workout-start").performClick()
        compose.onNodeWithTag("workout-pause").performClick()
        compose.runOnIdle { assertTrue(host.session.hasStarted && host.session.pausedAt != null) }
        card("first")
        compose.onNodeWithContentDescription("哑铃卧推第 1 组标记完成").assertIsEnabled().performClick()
        compose.onNodeWithTag("workout-pause").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(null, host.session.pausedAt)
            val exercise = host.session.exercises.first()
            val set = exercise.sets.first()
            assertTrue(set.completed)
            assertTrue(set.completedAt != null)
            assertEquals(set.completedAt!! + exercise.restSeconds * 1_000L, host.session.restEndsAt)
        }
    }

    @Test
    fun completionFeedbackFollowsAcceptedSetStateAndUndo() {
        val host = show()
        card("first")
        compose.onNodeWithContentDescription("哑铃卧推第 1 组标记完成").assertIsOff().performClick()
        compose.onNodeWithContentDescription("哑铃卧推第 1 组取消完成").assertIsOn()
        compose.onNodeWithTag("rest-orb").assertIsDisplayed()
        compose.runOnIdle { assertTrue(host.session.exercises.first().sets.first().completed) }

        compose.onNodeWithContentDescription("哑铃卧推第 1 组取消完成").performClick()
        compose.onNodeWithContentDescription("哑铃卧推第 1 组标记完成").assertIsOff()
        compose.onNodeWithTag("rest-orb").assertDoesNotExist()
        compose.runOnIdle { assertFalse(host.session.exercises.first().sets.first().completed) }
    }

    @Test
    fun movingAnExercisePreservesItsExpandedContentAndUpdatesOrder() {
        val host = show()
        menu("first", "下移")
        compose.runOnIdle { assertEquals(listOf("second", "first"), host.session.exercises.map { it.id }) }
        card("first")
        compose.onNodeWithTag("workout-set:first-set").assertExists()
        menu("first", "上移")
        compose.runOnIdle { assertEquals(listOf("first", "second"), host.session.exercises.map { it.id }) }
    }

    @Test
    fun firstUnfinishedExerciseExpandsAndUserExpansionSurvivesRestoration() {
        val restoration = StateRestorationTester(compose)
        val completed = initialSession().editSet("first", "first-set") { it.copy(completed = true, completedAt = 2_000L) }
        show(completed, restoration)
        compose.onNodeWithTag("workout-set:first-set").assertDoesNotExist()
        compose.onNodeWithTag("workout-set:second-set").assertExists()
        toggle("first")
        toggle("second")
        restoration.emulateSavedInstanceStateRestore()
        card("first")
        compose.onNodeWithTag("workout-set:first-set").assertExists()
        compose.onNodeWithTag("workout-set:second-set").assertDoesNotExist()
    }

    @Test
    fun blankNumericInputRevertsToStoredRepsWithoutValidationErrorAndAllowsCompletion() {
        val host = show()
        editNumber("first:first-set:reps", "clear")
        compose.onNodeWithText("请输入 1–10000 的整数次数").assertDoesNotExist()
        assertNumber("first:first-set:reps", "10")
        compose.runOnIdle {
            assertEquals(10, host.session.exercises.first().sets.single().reps)
            assertFalse(host.session.exercises.first().sets.single().completed)
        }
        card("first")
        compose.onNodeWithContentDescription("哑铃卧推第 1 组标记完成").performClick()
        compose.runOnIdle {
            val set = host.session.exercises.first().sets.single()
            assertEquals(10, set.reps)
            assertTrue(set.completed)
        }
    }

    @Test
    fun setRemovalLivesInOverflowAndRequiresConfirmation() {
        val host = show()
        compose.onNodeWithText("移除本组").assertDoesNotExist()
        compose.onNodeWithTag("workout-set-menu:first-set").performClick()
        compose.onNodeWithText("移除本组").performClick()
        compose.onNodeWithText("保留").performClick()
        compose.runOnIdle { assertEquals("first-set", host.session.exercises.first().sets.single().id) }
        compose.onNodeWithTag("workout-set-menu:first-set").performClick()
        compose.onNodeWithText("移除本组").performClick()
        compose.onNodeWithText("移除").performClick()
        compose.runOnIdle {
            assertTrue(host.session.exercises.first().sets.isEmpty())
            assertEquals("second-set", host.session.exercises.last().sets.single().id)
        }
    }

    @Test
    fun completedExerciseExplainsWhyReplacementIsBlocked() {
        val completed = initialSession().editSet("first", "first-set") { it.copy(completed = true, completedAt = 2_000L) }
        val host = show(completed)
        menu("first", "替换动作")
        compose.onNodeWithText("这个动作已有完成记录，不能替换。可添加新动作继续训练，保留已有记录。")
            .assertIsDisplayed()
        compose.onNodeWithTag("exercise-selection-list").assertDoesNotExist()
        compose.onNodeWithText("知道了").performClick()
        compose.runOnIdle { assertEquals(completed, host.session); assertTrue(host.updates.isEmpty()) }
    }

    @Test
    fun replacingAfterEditingCanCancelOrConfirmAndUsesNewTrackingType() {
        val host = show()
        editNumber("first:first-set:reps", "clear")
        menu("first", "替换动作")
        select(hold)
        compose.onNodeWithText("替换动作？").assertDoesNotExist()
        compose.onNodeWithTag("exercise-selection-confirm").assertIsEnabled().performClick()
        compose.onNodeWithText("替换动作？").assertIsDisplayed()
        compose.onNodeWithText("保留原动作").performClick()
        assertNumber("first:first-set:reps", "10")
        compose.runOnIdle { assertEquals("press", host.session.exercises.first().exerciseId) }
        menu("first", "替换动作")
        select(hold)
        compose.onNodeWithTag("exercise-selection-confirm").performClick()
        compose.onNodeWithText("确认替换").performClick()
        compose.runOnIdle {
            val replaced = host.session.exercises.first()
            assertEquals(listOf("first", "second"), host.session.exercises.map { it.id })
            assertEquals(hold.id, replaced.exerciseId)
            assertEquals(TrackingType.TIME, replaced.trackingType)
            assertEquals(30, replaced.sets.single().seconds)
            assertTrue(replaced.sets.single().id != "first-set")
            assertEquals(90, replaced.restSeconds)
        }
        compose.onNodeWithTag("workout-field:first:first-set:reps").assertDoesNotExist()
        compose.onNodeWithText("秒").assertExists()
    }

    @Test
    fun batchPickerExcludesExistingAndAddsInSelectionOrderWithOneUpdate() {
        val host = show()
        compose.onNodeWithTag("workout-add-exercise").performClick()
        compose.onNodeWithTag("exercise-choice-press").assertDoesNotExist()
        compose.onNodeWithTag("exercise-choice-plank").assertDoesNotExist()
        select(row)
        select(hold)
        compose.runOnIdle { assertTrue(host.updates.isEmpty()) }
        compose.onNodeWithTag("exercise-selection-confirm").performClick()
        compose.runOnIdle {
            assertEquals(listOf("press", "plank", "row", "hold"), host.session.exercises.map { it.exerciseId })
            assertEquals(1, host.updates.size)
            assertEquals(4, host.session.exercises.map { it.id }.distinct().size)
            assertTrue(host.session.exercises.takeLast(2).all { it.restSeconds == 90 })
        }
    }

    @Test
    fun inlineRestAdjustmentUpdatesOwnerAndPausedTimerWithoutAffectingOtherExercises() {
        val paused = initialSession().editSet("first", "first-set") {
            it.copy(completed = true, completedAt = 10_000L)
        }.copy(pausedAt = 20_000L, restPausedAt = 20_000L, pausedDurationMs = 3_000L, restEndsAt = 100_000L)
        val host = show(paused)
        compose.onNodeWithTag("workout-rest-minus:first").assertDoesNotExist()
        compose.onNodeWithTag("workout-rest-plus:first").assertDoesNotExist()
        compose.onNodeWithTag("rest-orb").performClick()
        compose.onNodeWithTag("rest-plus").performClick()
        compose.runOnIdle {
            assertEquals(110_000L, host.session.restEndsAt)
            assertEquals(100, host.session.exercises.first().restSeconds)
            assertEquals(90, host.session.exercises[1].restSeconds)
            assertEquals(paused.pausedAt, host.session.pausedAt)
            assertEquals(paused.restPausedAt, host.session.restPausedAt)
        }
        compose.onNodeWithTag("rest-minus").performClick()
        compose.runOnIdle {
            assertEquals(90, host.session.exercises.first().restSeconds)
            assertEquals(paused.restEndsAt, host.session.restEndsAt)
            assertEquals(paused.pausedDurationMs, host.session.pausedDurationMs)
            assertTrue(host.updates.isEmpty())
        }
        compose.onNodeWithTag("rest-panel-timer", useUnmergedTree = true).assertTextEquals("01:20")
    }

    @Test
    fun collapsedCardKeepsAcceptedValueAndRestAdjustmentsThroughRecreation() {
        val restoration = StateRestorationTester(compose)
        val host = show(restoration = restoration)
        editNumber("first:first-set:reps", "clear", "1", "2")
        assertNumber("first:first-set:reps", "12")
        compose.runOnIdle {
            assertEquals(12, host.session.exercises.first().sets.single().reps)
            assertTrue(host.updates.isNotEmpty())
        }
        toggle("first")
        compose.onNodeWithTag("workout-set:first-set").assertDoesNotExist()
        restoration.emulateSavedInstanceStateRestore()
        card("first")
        compose.onNodeWithTag("workout-set:first-set").assertDoesNotExist()
        toggle("first")
        assertNumber("first:first-set:reps", "12")
        compose.onNodeWithText("请输入 1–10000 的整数次数").assertDoesNotExist()
    }

    @Test
    fun darkCardsAtDoubleFontKeepRestControlsAndSetFieldsAccessible() {
        var session by mutableStateOf(initialSession())
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                StarLogTheme(darkTheme = true) {
                    Box(Modifier.requiredSize(360.dp, 640.dp).testTag("workout-viewport")) {
                        WorkoutScreen(session, catalog, emptyList(), onUpdate = { edited, _ -> session = edited },
                            onDiscard = {}, onAdjustRest = { id, delta ->
                                session = RestTimerEngine.adjustExerciseRest(session, id, delta)
                            })
                    }
                }
            }
        }
        val bounds = compose.onNodeWithTag("workout-viewport").fetchSemanticsNode().boundsInRoot
        listOf("workout-field:first:first-set:weight", "workout-field:first:first-set:reps").forEach { tag ->
            compose.onNodeWithTag("workout-list").performScrollToNode(hasTestTag(tag))
            val node = compose.onNodeWithTag(tag)
            node.assertIsDisplayed()
            val control = node.fetchSemanticsNode().boundsInRoot
            assertTrue(control.left >= bounds.left && control.right <= bounds.right)
        }
    }

}
