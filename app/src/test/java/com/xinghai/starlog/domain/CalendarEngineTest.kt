package com.xinghai.starlog.domain

import com.xinghai.starlog.ai.CoachContextBuilder
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class CalendarEngineTest {
    private val day = LocalDate.of(2026, 11, 28)
    private val exercise = Exercise("squat", "深蹲", "腿", "杠铃", "")
    private val plan = TrainingPlan(id = "dated", name = "腿部", scheduledDate = day.toString(),
        exercises = listOf(PlanExercise(exerciseId = exercise.id, sets = 2, weightKg = 60.0, reps = 8)), notes = "控制节奏")
    private fun initial() = StoreSnapshot(exercises = listOf(exercise), plans = listOf(plan), memory = listOf(MemoryNote(content = "偏好杠铃")))
    private fun completed() : StoreSnapshot {
        val state = CalendarEngine.start(initial(), plan.id, day, 1000)
        val active = state.activeWorkout!!
        val changed = active.copy(exercises = active.exercises.map { ex ->
            ex.copy(sets = ex.sets.mapIndexed { index, set -> if (index == 0) set.copy(weightKg = 55.0, completed = true, completedAt = 2000) else set })
        })
        return CalendarEngine.finish(CalendarEngine.update(state, changed), 3000)
    }

    @Test fun completionRetainsDateAndOriginalTargetsAndMovesActiveIntoHistory() {
        val state = completed()
        assertNull(state.activeWorkout)
        val record = state.workouts.single()
        assertEquals(plan.id, record.planId)
        assertEquals(day.toString(), record.calendarDate)
        assertEquals("控制节奏", record.notes)
        assertEquals(60.0, state.plans.single().exercises.single().weightKg, 0.0)
        assertEquals(55.0, record.exercises.single().sets.first().weightKg, 0.0)
        assertEquals(1, WorkoutEngine.completedSets(record))
        assertEquals(initial().memory.map { it.content }, state.memory.map { it.content })
    }

    @Test fun completionIsIdempotentAndPlanCannotBeStartedTwice() {
        val state = completed()
        assertEquals(state, CalendarEngine.finish(state, 4000))
        assertThrows(IllegalArgumentException::class.java) { CalendarEngine.start(state, plan.id, day) }
        assertThrows(IllegalArgumentException::class.java) { CalendarEngine.savePlan(state, plan.copy(name = "改名")) }
    }

    @Test fun changingWorkoutStartTimeKeepsTheCalendarOwnershipDate() {
        val state = CalendarEngine.start(initial(), plan.id, day, 1000)
        val movedStart = state.activeWorkout!!.copy(startedAt = 2_000L, exercises = state.activeWorkout!!.exercises.map { ex ->
            ex.copy(sets = ex.sets.mapIndexed { index, set -> if (index == 0) set.copy(completed = true, completedAt = 3_000L) else set })
        })
        val updated = CalendarEngine.update(state, movedStart)
        assertEquals(day.toString(), updated.activeWorkout!!.calendarDate)
        val completed = CalendarEngine.finish(updated, 5_000L)
        val record = completed.workouts.single()
        assertEquals(day.toString(), record.calendarDate)
        val editedHistory = CalendarEngine.updateCompleted(completed, record.copy(startedAt = 9_000L, finishedAt = 12_000L))
        assertEquals(day.toString(), editedHistory.workouts.single().calendarDate)
    }

    @Test fun pendingPlanCanMoveDatesButActiveDateIsImmutable() {
        val moved = CalendarEngine.savePlan(initial(), plan.copy(scheduledDate = day.minusDays(1).toString()))
        val active = CalendarEngine.start(moved, plan.id, day, 1000)
        assertEquals(day.minusDays(1).toString(), active.activeWorkout!!.calendarDate)
        assertThrows(IllegalArgumentException::class.java) { CalendarEngine.savePlan(active, plan) }
        assertThrows(IllegalArgumentException::class.java) { CalendarEngine.deletePlan(active, plan.id) }
        val running = CalendarEngine.beginWorkout(active, active.activeWorkout!!.id, 1200)
        assertThrows(IllegalArgumentException::class.java) {
            CalendarEngine.update(running, running.activeWorkout!!.copy(calendarDate = day.toString()))
        }
    }

    @Test fun openingFuturePlanKeepsTimerAtZeroUntilExplicitStartOrFirstCompletedSet() {
        val tomorrow = plan.copy(scheduledDate = day.plusDays(1).toString())
        val original = initial().copy(plans = listOf(tomorrow))
        val opened = CalendarEngine.start(original, tomorrow.id, day, 4000)
        val futureSession = opened.activeWorkout!!
        assertEquals(tomorrow.scheduledDate, futureSession.calendarDate)
        assertEquals(4000L, futureSession.startedAt)
        assertNull(futureSession.pausedAt)
        assertFalse(futureSession.hasStarted)
        assertEquals(0L, WorkoutEngine.elapsedMs(futureSession, 20_000L))
        assertEquals(original, CalendarEngine.saveAndReturn(opened, futureSession, 20_000L))
        val started = CalendarEngine.beginWorkout(opened, futureSession.id, 25_000L)
        assertEquals(1000L, WorkoutEngine.elapsedMs(started.activeWorkout!!, 26_000L))
        val paused = CalendarEngine.saveAndReturn(started, futureSession, 28_000L)
        assertEquals(3000L, WorkoutEngine.elapsedMs(paused.activeWorkout!!, 31_000L))
        val firstSet = futureSession.copy(exercises = futureSession.exercises.map { ex -> ex.copy(sets = ex.sets.mapIndexed { i, set ->
            if (i == 0) set.copy(completed = true, completedAt = 25_000L) else set
        }) })
        assertEquals(1000L, WorkoutEngine.elapsedMs(CalendarEngine.update(opened, firstSet).activeWorkout!!, 26_000L))
        assertFalse(CalendarEngine.start(initial().copy(plans = listOf(plan.copy(exercises = emptyList()))), plan.id, day).activeWorkout!!.hasStarted)
    }

    @Test fun newFreeWorkoutCanBeCreatedForFutureDateWithoutStartingItsTimer() {
        val future = day.plusDays(5)
        val session = CalendarEngine.startNew(initial(), future.toString(), day, 5000).activeWorkout!!
        assertEquals(future.toString(), session.calendarDate)
        assertEquals(5000L, session.startedAt)
        assertNull(session.pausedAt)
        assertFalse(session.hasStarted)
    }

    @Test fun timerOnlyWorkoutKeepsTimeAcrossReturnAndResume() {
        val draft = CalendarEngine.startNew(initial(), day.toString(), day, 1_000L)
        val id = draft.activeWorkout!!.id
        assertNull(CalendarEngine.saveAndReturn(draft, draft.activeWorkout!!, 2_000L).activeWorkout)
        val started = CalendarEngine.beginWorkout(draft, id, 3_000L)
        assertTrue(started.activeWorkout!!.hasStarted)
        assertEquals(started, CalendarEngine.discardEmptyDraft(started, id))
        assertEquals(started, CalendarEngine.beginWorkout(started, id, 4_000L))
        val paused = CalendarEngine.saveAndReturn(started, started.activeWorkout!!, 8_000L)
        assertEquals(5_000L, WorkoutEngine.elapsedMs(paused.activeWorkout!!, 18_000L))
        val resumed = CalendarEngine.resumeWorkout(paused, 20_000L)
        assertEquals(7_000L, WorkoutEngine.elapsedMs(resumed.activeWorkout!!, 22_000L))
    }

    @Test fun saveAndReturnTurnsPreparationIntoPlanAndStartedWorkoutIntoPausedSession() {
        val prep = CalendarEngine.startNew(initial(), day.toString(), day, 1_000L).activeWorkout!!
        val prepared = prep.copy(exercises = listOf(WorkoutExercise(
            id = "slot", exerciseId = exercise.id, name = exercise.name, sets = listOf(WorkoutSet(id = "set")))))
        val savedPlan = CalendarEngine.saveAndReturn(initial().copy(activeWorkout = prepared), prepared, 2_000L)
        assertNull(savedPlan.activeWorkout)
        assertEquals(exercise.id, savedPlan.plans.last().exercises.single().exerciseId)

        val begun = CalendarEngine.beginWorkout(initial().copy(activeWorkout = prepared), prep.id, 3_000L)
        assertTrue(begun.activeWorkout!!.hasStarted)
        assertEquals(3_000L, begun.activeWorkout!!.startedAt)
        val paused = CalendarEngine.saveAndReturn(begun, begun.activeWorkout!!, 8_000L)
        assertEquals(8_000L, paused.activeWorkout!!.pausedAt)
        assertTrue(paused.workouts.isEmpty())
        val resumed = CalendarEngine.resumeWorkout(paused, 20_000L)
        assertNull(resumed.activeWorkout!!.pausedAt)
        assertEquals(12_000L, resumed.activeWorkout!!.pausedDurationMs)
    }

    @Test fun completedSetStartsPreparationAndStaleWriteCannotPauseStartedSession() {
        val prep = CalendarEngine.startNew(initial(), day.toString(), day, 1_000L).activeWorkout!!
        val prepared = prep.copy(exercises = listOf(WorkoutExercise(
            id = "slot", exerciseId = exercise.id, name = exercise.name, sets = listOf(WorkoutSet(id = "set")))))
        val completed = prepared.copy(exercises = prepared.exercises.map { item -> item.copy(sets = item.sets.map {
            it.copy(completed = true, completedAt = 5_000L)
        }) })
        val started = CalendarEngine.update(initial().copy(activeWorkout = prepared), completed)
        assertTrue(started.activeWorkout!!.hasStarted)
        assertEquals(5_000L, started.activeWorkout!!.startedAt)
        val explicit = CalendarEngine.beginWorkout(initial().copy(activeWorkout = prepared), prep.id, 4_000L)
        val stale = CalendarEngine.update(explicit, prepared.copy(name = "编辑中的名称"))
        assertTrue(stale.activeWorkout!!.hasStarted)
        assertEquals(4_000L, stale.activeWorkout!!.startedAt)
    }

    @Test fun multipleEntriesOnOneDateStayIndependent() {
        val first = completed()
        val other = plan.copy(id = "second", name = "晚间训练", exercises = plan.exercises.map { it.copy(id = newId()) })
        val state = CalendarEngine.start(CalendarEngine.savePlan(first, other), other.id, day, 4000)
        assertEquals("second", state.activeWorkout!!.planId)
        assertEquals("dated", state.workouts.single().planId)
        assertThrows(IllegalArgumentException::class.java) { CalendarEngine.start(state, plan.id, day) }
        assertEquals(state, CalendarEngine.start(state, other.id, day))
    }

    @Test fun removingRecordRestoresOnlyItsPendingPlan() {
        val state = completed()
        val restored = CalendarEngine.deleteRecord(state, state.workouts.single().id)
        assertTrue(restored.workouts.isEmpty())
        assertEquals(plan, restored.plans.single())
        assertNotNull(CalendarEngine.start(restored, plan.id, day).activeWorkout)
    }

    @Test fun editingAnotherDateDoesNotStealTimerUntilFirstCompletionAndBothCanResume() {
        val other = plan.copy(id = "B", scheduledDate = day.plusDays(1).toString(), exercises = listOf(plan.exercises.single().copy(id = "B-slot")))
        val opened = CalendarEngine.start(initial().copy(plans = listOf(plan, other)), plan.id, day, 1000)
        val a = opened.activeWorkout!!.id
        val started = CalendarEngine.beginWorkout(opened, a, 2000)
        val two = CalendarEngine.start(started, other.id, day, 3000)
        val b = two.inactiveWorkouts.single()
        val edited = b.copy(exercises = b.exercises.map { ex -> ex.copy(sets = ex.sets.mapIndexed { i, set -> set.copy(weightKg = 60.0 + i * 5, reps = 10 - i) }) })
        val changed = CalendarEngine.applyEditorUpdate(two, edited, b, 4000)
        val saved = CalendarEngine.editSession(changed, b.id, 5000) { CalendarEngine.saveAndReturn(it, edited, 5000) }
        assertEquals(started.activeWorkout, saved.activeWorkout)
        assertTrue(saved.inactiveWorkouts.isEmpty())
        val reopened = CalendarEngine.start(saved, other.id, day, 6000)
        val next = reopened.inactiveWorkouts.single()
        assertEquals(listOf(60.0, 65.0), next.exercises.single().sets.map { it.weightKg })
        val checked = next.copy(exercises = next.exercises.map { ex -> ex.copy(sets = ex.sets.mapIndexed { i, set ->
            if (i == 0) set.copy(completed = true, completedAt = 7000) else set }) })
        val transferred = CalendarEngine.applyEditorUpdate(reopened, checked, next, 7000)
        assertEquals(next.id, transferred.activeWorkout!!.id)
        assertEquals(5000L, WorkoutEngine.elapsedMs(transferred.session(a)!!, 12000))
        val resumed = CalendarEngine.editSession(transferred, a, 12000) { CalendarEngine.resumeWorkout(it, 12000) }
        assertEquals(6000L, WorkoutEngine.elapsedMs(resumed.activeWorkout!!, 13000))
        assertEquals(1, WorkoutEngine.completedSets(resumed.session(next.id)!!))
        assertEquals(12000L, resumed.session(next.id)!!.pausedAt)
    }

    @Test fun historicalCorrectionKeepsElapsedAndCheckingAnotherSetResumesFromIt() {
        val before = completed()
        val old = before.workouts.single()
        val corrected = old.copy(exercises = old.exercises.map { ex -> ex.copy(sets = ex.sets.map { it.copy(weightKg = 61.0) }) })
        val state = CalendarEngine.applyEditorUpdate(before, corrected, old, 10000)
        assertNull(state.activeWorkout)
        assertEquals(old.finishedAt, state.workouts.single().finishedAt)
        val checked = corrected.copy(exercises = corrected.exercises.map { ex -> ex.copy(sets = ex.sets.map { set ->
            if (set.completed) set else set.copy(completed = true, completedAt = 12000) }) })
        val started = CalendarEngine.applyEditorUpdate(state, checked, corrected, 12000)
        assertTrue(started.workouts.isEmpty())
        assertEquals(WorkoutEngine.elapsedMs(old) + 2000L, WorkoutEngine.elapsedMs(started.activeWorkout!!, 14000))
        assertEquals(2, WorkoutEngine.completedSets(started.activeWorkout!!))
    }

    @Test fun coachGetsOnlyPendingDatesAndPreservesCompletedOutcomes() {
        val finished = completed()
        val next = plan.copy(id = "next", scheduledDate = day.plusDays(2).toString())
        val context = CoachContextBuilder.build(finished.copy(plans = finished.plans + next))
        assertEquals(listOf("next"), context.plans.map { it.id })
        assertEquals(1, context.recentWorkouts.size)
        assertEquals(day.toString(), context.recentWorkouts.single().calendarDate)
    }
}
