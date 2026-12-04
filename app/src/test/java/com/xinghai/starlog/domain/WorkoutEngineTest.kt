package com.xinghai.starlog.domain

import com.xinghai.starlog.ai.CoachContextBuilder
import org.junit.Assert.*
import org.junit.Test

class WorkoutEngineTest {
    private val exercise = Exercise("squat", "深蹲", "腿部", "杠铃", "保持稳定")
    @Test fun planIsSnapshottedAndEachSetHasItsOwnIdentity() {
        val plan = TrainingPlan(name = "腿部", exercises = listOf(PlanExercise(exerciseId = "squat", sets = 3, reps = 8, weightKg = 40.0)))
        val active = WorkoutEngine.start(plan, listOf(exercise), 1000)
        assertEquals(3, active.exercises.single().sets.map { it.id }.distinct().size)
        val changed = active.copy(exercises = active.exercises.map { it.copy(sets = it.sets.dropLast(1)) })
        assertEquals(3, plan.exercises.single().sets)
        assertEquals(2, changed.exercises.single().sets.size)
    }
    @Test fun onlyCompletedRepetitionSetsCountTowardsVolume() {
        val session = WorkoutSession(name = "测试", exercises = listOf(
            WorkoutExercise(exerciseId = "squat", name = "深蹲", sets = listOf(WorkoutSet(weightKg = 40.0, reps = 8, completed = true), WorkoutSet(weightKg = 100.0, reps = 10))),
            WorkoutExercise(exerciseId = "plank", name = "平板支撑", trackingType = TrackingType.TIME, sets = listOf(WorkoutSet(weightKg = 10.0, completed = true))),
        ))
        assertEquals(320.0, WorkoutEngine.volumeKg(session), 0.001)
        assertEquals(2, WorkoutEngine.completedSets(session))
    }
    @Test fun finishingWhilePausedDoesNotCountThePause() {
        val session = WorkoutSession(name = "测试", startedAt = 1000, pausedAt = 11000, pausedDurationMs = 2000, restEndsAt = 22000, restPausedAt = 9000,
            exercises = listOf(WorkoutExercise(exerciseId = "squat", name = "深蹲", sets = listOf(WorkoutSet(completed = true)))))
        val finished = WorkoutEngine.finish(session, 31000)
        assertEquals(8000L, WorkoutEngine.elapsedMs(finished))
        assertNull(finished.restEndsAt)
        assertNull(finished.restPausedAt)
        assertNull(finished.pausedAt)
    }
    @Test(expected = IllegalArgumentException::class) fun cannotFinishUnstartedEmptyDraft() {
        WorkoutEngine.finish(WorkoutSession(name = "空训练", hasStarted = false))
    }
    @Test(expected = IllegalArgumentException::class) fun exerciseWorkoutStillRequiresACompletedSetToFinish() {
        WorkoutEngine.finish(WorkoutSession(name = "测试", exercises = listOf(
            WorkoutExercise(exerciseId = exercise.id, name = exercise.name, sets = listOf(WorkoutSet())))))
    }
    @Test fun finishedTimerOnlyWorkoutKeepsItsElapsedTime() {
        val finished = WorkoutEngine.finish(WorkoutSession(name = "纯计时", startedAt = 1_000L, hasStarted = true), 6_000L)
        assertEquals(5_000L, WorkoutEngine.elapsedMs(finished, 20_000L))
    }
    @Test fun contextKeepsLongTermMemoryAndBoundsConversationWithoutDeletingHistory() {
        val messages = (1..25).map { ChatMessage(id = "$it", role = ChatRole.USER, content = "消息$it", createdAt = it.toLong()) }
        val state = StoreSnapshot(memory = listOf(MemoryNote(content = "每周三次")), messages = messages)
        val context = CoachContextBuilder.build(state)
        assertEquals(25, context.recentMessages.size)
        assertEquals("1", context.recentMessages.first().id)
        assertEquals("每周三次", context.memory.single().content)
        assertEquals(25, state.messages.size)
    }
}
