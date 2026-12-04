package com.xinghai.starlog.ui.floating

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xinghai.starlog.domain.RestTimerEngine
import com.xinghai.starlog.domain.WorkoutExercise
import com.xinghai.starlog.domain.WorkoutSet
import com.xinghai.starlog.domain.WorkoutSession
import com.xinghai.starlog.ui.theme.StarLogTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FloatingRestTimerTest {
    @get:Rule val compose = createComposeRule()

    private fun pausedRest(): WorkoutSession {
        val now = System.currentTimeMillis()
        return WorkoutSession(name = "训练", startedAt = now - 1000,
            exercises = listOf(
                WorkoutExercise(id = "press", exerciseId = "press", name = "哑铃卧推", restSeconds = 90,
                    sets = listOf(WorkoutSet(completed = true, completedAt = now - 1000))),
                WorkoutExercise(id = "row", exerciseId = "row", name = "划船", restSeconds = 120,
                    sets = listOf(WorkoutSet())),
            ), restEndsAt = now + 90_000, restPausedAt = now)
    }

    @Test fun pauseAdjustSkipOperateIndependentlyOfTrainingAndDoNotBlockPage() {
        var session by mutableStateOf(pausedRest())
        var backgroundClicks = 0
        var returns = 0
        compose.setContent {
            StarLogTheme {
                Box(Modifier.requiredSize(360.dp, 560.dp)) {
                    Button(onClick = { backgroundClicks++ }, modifier = Modifier.testTag("underlying")) { Text("页面操作") }
                    FloatingRestTimer(session,
                        onPause = { session = RestTimerEngine.togglePause(session) },
                        onAdjustRest = { delta -> session = RestTimerEngine.adjustActiveRest(session, delta) },
                        onSkip = { session = RestTimerEngine.skip(session) },
                        onReturnToWorkout = { returns++ }, showReturn = true, desktopEnabled = true)
                }
            }
        }
        compose.onNodeWithTag("underlying").performClick()
        compose.runOnIdle { assertEquals(1, backgroundClicks) }
        compose.onNodeWithTag("workout-rest", useUnmergedTree = true).assertTextEquals("01:30")
        compose.onNodeWithTag("rest-orb").performClick()
        compose.onNodeWithTag("rest-exercise", useUnmergedTree = true).assertTextEquals("哑铃卧推")
        compose.onNodeWithTag("rest-plus").performClick()
        compose.onNodeWithTag("rest-panel-timer", useUnmergedTree = true).assertTextEquals("01:40")
        compose.onNodeWithTag("rest-next-duration").assertDoesNotExist()
        compose.onNodeWithTag("rest-pause").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(100, session.exercises.first().restSeconds)
            assertEquals(120, session.exercises[1].restSeconds)
            assertNotNull(session.restPausedAt)
        }
        compose.onNodeWithTag("rest-minus").performClick()
        compose.onNodeWithTag("rest-panel-timer", useUnmergedTree = true).assertTextEquals("01:30")
        compose.runOnIdle { assertEquals(90, session.exercises.first().restSeconds) }
        compose.onNodeWithTag("rest-collapse").performClick()
        compose.onNodeWithTag("rest-orb").performClick()
        compose.onNodeWithTag("rest-return").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, returns) }
        compose.onNodeWithTag("rest-controls").assertDoesNotExist()
        compose.onNodeWithTag("rest-orb").performClick()
        compose.onNodeWithTag("rest-skip").performClick()
        compose.onNodeWithTag("rest-orb").assertDoesNotExist()
        compose.runOnIdle { assertNull(session.restEndsAt); assertNull(session.pausedAt) }
    }

    @Test fun draggingSnapsToBothEdgesAndSurvivesRecreation() {
        val restoration = StateRestorationTester(compose)
        val session = pausedRest()
        restoration.setContent {
            StarLogTheme { Box(Modifier.requiredSize(360.dp, 560.dp).testTag("bounds")) {
                FloatingRestTimer(session, {}, {}, {}, {}, desktopEnabled = true)
            } }
        }
        val orb = compose.onNodeWithTag("rest-orb")
        val bounds = compose.onNodeWithTag("bounds").fetchSemanticsNode().boundsInRoot
        orb.performTouchInput { swipe(center, Offset(center.x - bounds.width * .7f, center.y - 60), 500) }
        compose.waitForIdle()
        val left = orb.fetchSemanticsNode().boundsInRoot
        assertTrue(left.center.x < bounds.center.x)
        compose.onNodeWithTag("rest-controls").assertDoesNotExist()
        restoration.emulateSavedInstanceStateRestore()
        val restored = orb.fetchSemanticsNode().boundsInRoot
        assertEquals(left.left, restored.left, 2f)
        orb.performTouchInput { swipe(center, Offset(center.x + bounds.width * .7f, center.y + 60), 500) }
        compose.waitForIdle()
        assertTrue(orb.fetchSemanticsNode().boundsInRoot.center.x > bounds.center.x)
        orb.performClick()
        val panel = compose.onNodeWithTag("rest-controls").fetchSemanticsNode().boundsInRoot
        assertTrue(panel.left >= bounds.left && panel.right <= bounds.right)
    }

    @Test fun largeFontPanelStaysInsideSmallViewport() {
        val session = pausedRest().copy(pausedAt = System.currentTimeMillis())
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                StarLogTheme(darkTheme = true) { Box(Modifier.requiredSize(360.dp, 460.dp).testTag("bounds")) {
                    FloatingRestTimer(session, {}, {}, {}, {}, showReturn = true)
                } }
            }
        }
        compose.onNodeWithTag("rest-orb").performClick()
        compose.waitForIdle()
        val bounds = compose.onNodeWithTag("bounds").fetchSemanticsNode().boundsInRoot
        val panel = compose.onNodeWithTag("rest-controls").fetchSemanticsNode().boundsInRoot
        assertTrue(panel.top >= bounds.top && panel.bottom <= bounds.bottom)
        assertTrue(panel.left >= bounds.left && panel.right <= bounds.right)
        compose.onNodeWithTag("rest-minus").performScrollTo().assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithTag("rest-plus").performScrollTo().assertIsDisplayed().assertIsEnabled()
        val minus = compose.onNodeWithTag("rest-minus").fetchSemanticsNode().boundsInRoot
        val plus = compose.onNodeWithTag("rest-plus").fetchSemanticsNode().boundsInRoot
        assertTrue(minus.right <= plus.left)
    }

    @Test fun expiredRestClearsOrbWithoutStaleTimerClearingNewerRest() {
        val oldDeadline = System.currentTimeMillis() - 1_000L
        val initial = pausedRest().copy(restPausedAt = null, restEndsAt = oldDeadline)
        var session by mutableStateOf(initial)
        val expiredDeadlines = mutableListOf<Long>()
        compose.mainClock.autoAdvance = false
        compose.setContent { StarLogTheme { FloatingRestTimer(session, {}, {}, {}, {},
            desktopEnabled = true, onExpired = { id, deadline ->
                expiredDeadlines += deadline
                session = RestTimerEngine.dismissExpiredRest(session, id, deadline)
            }) } }
        compose.onNodeWithTag("rest-orb").assertExists()
        val newerDeadline = System.currentTimeMillis() + 60_000L
        compose.runOnIdle {
            session = session.copy(restPausedAt = null, restEndsAt = newerDeadline)
        }
        compose.mainClock.advanceTimeBy(2_000L)
        compose.onNodeWithTag("rest-orb").assertExists()
        compose.runOnIdle {
            assertTrue(expiredDeadlines.isEmpty())
            assertEquals(newerDeadline, session.restEndsAt)
        }

        val expiringDeadline = System.currentTimeMillis() - 1L
        compose.runOnIdle { session = session.copy(restEndsAt = expiringDeadline) }
        compose.mainClock.advanceTimeBy(2_000L)
        compose.waitUntil(10_000L) {
            compose.mainClock.advanceTimeByFrame()
            session.restEndsAt == null
        }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("rest-orb").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(expiringDeadline), expiredDeadlines) }
    }

    @Test fun pauseDuringExpiryGracePeriodCancelsAutoDismiss() {
        val deadline = System.currentTimeMillis() - 1_000L
        var session by mutableStateOf(pausedRest().copy(restPausedAt = null, restEndsAt = deadline))
        var expiredCalls = 0
        compose.mainClock.autoAdvance = false
        compose.setContent { StarLogTheme { FloatingRestTimer(session, {}, {}, {}, {},
            desktopEnabled = true, onExpired = { id, at ->
                expiredCalls++
                session = RestTimerEngine.dismissExpiredRest(session, id, at)
            }) } }
        compose.mainClock.advanceTimeBy(250L)
        compose.runOnIdle { session = session.copy(restPausedAt = System.currentTimeMillis()) }
        compose.mainClock.advanceTimeBy(2_000L)
        compose.onNodeWithTag("rest-orb").assertExists()
        compose.runOnIdle {
            assertEquals(0, expiredCalls)
            assertNotNull(session.restEndsAt)
        }
    }

    @Test fun wholeWorkoutPauseDisablesIndependentResume() {
        val session = pausedRest().copy(pausedAt = System.currentTimeMillis())
        compose.setContent { StarLogTheme { FloatingRestTimer(session, {}, {}, {}, {}, desktopEnabled = true) } }
        compose.onNodeWithTag("rest-orb").performClick()
        compose.onNodeWithTag("rest-pause").assertIsNotEnabled()
    }

    @Test fun reducingRemainingRestToZeroKeepsTheOwnersNextSetDuration() {
        val initial = pausedRest()
        var session by mutableStateOf(initial.copy(restEndsAt = initial.restPausedAt!! + 5_000L))
        compose.setContent { StarLogTheme { FloatingRestTimer(session, {},
            { delta -> session = RestTimerEngine.adjustActiveRest(session, delta) }, {}, {}, desktopEnabled = true) } }
        compose.onNodeWithTag("rest-orb").performClick()
        compose.onNodeWithTag("rest-minus").performClick()
        compose.runOnIdle {
            assertEquals(0L, RestTimerEngine.remainingMs(session))
            assertEquals(80, session.exercises.first().restSeconds)
            assertEquals(120, session.exercises[1].restSeconds)
        }
    }


    @Test fun partiallyElapsedRestAdjustsRemainingAndNextSetByTheSameDelta() {
        val initial = pausedRest()
        var session by mutableStateOf(initial.copy(
            exercises = initial.exercises.map { if (it.id == "press") it.copy(restSeconds = 60) else it },
            restEndsAt = initial.restPausedAt!! + 42_000L,
        ))
        compose.setContent { StarLogTheme { FloatingRestTimer(session, {},
            { delta -> session = RestTimerEngine.adjustActiveRest(session, delta) }, {}, {}, desktopEnabled = true) } }
        compose.onNodeWithTag("rest-orb").performClick()
        compose.onNodeWithTag("rest-plus").performClick()
        compose.onNodeWithTag("rest-panel-timer", useUnmergedTree = true).assertTextEquals("00:52")
        compose.onNodeWithTag("rest-next-duration", useUnmergedTree = true).assertTextEquals("下一组 70 秒 · 仅用于此动作")
        compose.runOnIdle {
            assertEquals(initial.restPausedAt, session.restPausedAt)
            assertEquals(120, session.exercises[1].restSeconds)
        }
        compose.onNodeWithTag("rest-minus").performClick()
        compose.onNodeWithTag("rest-panel-timer", useUnmergedTree = true).assertTextEquals("00:42")
        compose.onNodeWithTag("rest-next-duration", useUnmergedTree = true).assertTextEquals("下一组 60 秒 · 仅用于此动作")
    }

}
