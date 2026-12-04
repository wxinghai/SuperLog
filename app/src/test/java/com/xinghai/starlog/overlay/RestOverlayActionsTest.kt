package com.xinghai.starlog.overlay

import com.xinghai.starlog.domain.RestTimerEngine
import com.xinghai.starlog.domain.StoreSnapshot
import com.xinghai.starlog.domain.WorkoutExercise
import com.xinghai.starlog.domain.WorkoutSession
import com.xinghai.starlog.domain.WorkoutSet
import org.junit.Assert.*
import org.junit.Test

class RestOverlayActionsTest {
    private val now = 100_000L
    private fun snapshot() = StoreSnapshot(activeWorkout = WorkoutSession(
        id = "session", name = "训练", startedAt = 1L, restEndsAt = now + 42_000L,
        exercises = listOf(
            WorkoutExercise(id = "row", exerciseId = "row", name = "划船", restSeconds = 120,
                sets = listOf(WorkoutSet(id = "row-1"))),
            WorkoutExercise(id = "press", exerciseId = "press", name = "卧推", restSeconds = 60,
                sets = listOf(WorkoutSet(id = "press-1", completed = true, completedAt = now - 18_000L),
                    WorkoutSet(id = "press-2"))),
        ),
    ))

    @Test fun increaseUpdatesOwnerAndCurrentCountdownTogether() {
        val result = applyRestOverlayAction(snapshot(), "session", RestOverlayWindow.Action.INCREASE, now)
        val session = result.activeWorkout!!
        assertEquals(52_000L, RestTimerEngine.remainingMs(session, now))
        assertEquals(120, session.exercises[0].restSeconds)
        assertEquals(70, session.exercises[1].restSeconds)
        assertEquals("卧推\n下一组完整休息 · 70 秒", restOverlayPreferenceText(session))
    }

    @Test fun decreaseUpdatesOwnerAndCurrentCountdownTogether() {
        val result = applyRestOverlayAction(snapshot(), "session", RestOverlayWindow.Action.DECREASE, now)
        assertEquals(32_000L, RestTimerEngine.remainingMs(result.activeWorkout!!, now))
        assertEquals(50, result.activeWorkout!!.exercises[1].restSeconds)
        assertEquals(120, result.activeWorkout!!.exercises[0].restSeconds)
    }

    @Test fun pausedAdjustmentKeepsFrozenClockAndPauseState() {
        val before = snapshot().let { it.copy(activeWorkout = it.activeWorkout!!.copy(restPausedAt = now)) }
        val result = applyRestOverlayAction(before, "session", RestOverlayWindow.Action.INCREASE, now + 20_000L)
        val session = result.activeWorkout!!
        assertEquals(now, session.restPausedAt)
        assertNull(session.pausedAt)
        assertEquals(52_000L, RestTimerEngine.remainingMs(session, now + 20_000L))
        assertEquals(70, session.exercises[1].restSeconds)
    }

    @Test fun workoutPauseAlsoRemainsPausedAfterAdjustment() {
        val before = snapshot().let { it.copy(activeWorkout = it.activeWorkout!!.copy(pausedAt = now)) }
        val result = applyRestOverlayAction(before, "session", RestOverlayWindow.Action.DECREASE, now + 20_000L)
        assertEquals(now, result.activeWorkout!!.pausedAt)
        assertEquals(32_000L, RestTimerEngine.remainingMs(result.activeWorkout!!, now + 20_000L))
    }

    @Test fun successiveCommandsAccumulateOnTheLatestSnapshot() {
        val first = applyRestOverlayAction(snapshot(), "session", RestOverlayWindow.Action.INCREASE, now)
        val second = applyRestOverlayAction(first, "session", RestOverlayWindow.Action.INCREASE, now)
        assertEquals(80, second.activeWorkout!!.exercises[1].restSeconds)
        assertEquals(62_000L, RestTimerEngine.remainingMs(second.activeWorkout!!, now))
    }

    @Test fun decreaseToZeroEndsRestButKeepsUpdatedPreference() {
        val before = snapshot().let { it.copy(activeWorkout = it.activeWorkout!!.copy(restEndsAt = now + 5_000L)) }
        val result = applyRestOverlayAction(before, "session", RestOverlayWindow.Action.DECREASE, now)
        assertEquals(0L, RestTimerEngine.remainingMs(result.activeWorkout!!, now))
        assertEquals(50, result.activeWorkout!!.exercises[1].restSeconds)
    }

    @Test fun controlsIgnoreAnotherSessionFinishedSessionAndMissingRest() {
        val active = snapshot()
        val finished = active.copy(activeWorkout = active.activeWorkout!!.copy(finishedAt = now))
        val noRest = active.copy(activeWorkout = active.activeWorkout!!.copy(restEndsAt = null))
        RestOverlayWindow.Action.entries.forEach { action ->
            assertSame(active, applyRestOverlayAction(active, "another-session", action, now))
            assertSame(finished, applyRestOverlayAction(finished, "session", action, now))
            assertSame(noRest, applyRestOverlayAction(noRest, "session", action, now))
        }
    }

    @Test fun pauseResumeAndEndKeepExercisePreferences() {
        val before = snapshot()
        val paused = applyRestOverlayAction(before, "session", RestOverlayWindow.Action.PAUSE, now)
        assertEquals(now, paused.activeWorkout!!.restPausedAt)
        val resumed = applyRestOverlayAction(paused, "session", RestOverlayWindow.Action.PAUSE, now + 10_000L)
        assertNull(resumed.activeWorkout!!.restPausedAt)
        assertEquals(42_000L, RestTimerEngine.remainingMs(resumed.activeWorkout!!, now + 10_000L))
        val ended = applyRestOverlayAction(resumed, "session", RestOverlayWindow.Action.SKIP, now + 10_000L)
        assertNull(ended.activeWorkout!!.restEndsAt)
        assertEquals(before.activeWorkout!!.exercises, ended.activeWorkout!!.exercises)
    }

    @Test fun missingOwnerDoesNotInventAnotherExercisesPreference() {
        val session = snapshot().activeWorkout!!.copy(exercises = emptyList())
        assertEquals("未找到休息所属动作，请返回训练", restOverlayPreferenceText(session))
    }
}
