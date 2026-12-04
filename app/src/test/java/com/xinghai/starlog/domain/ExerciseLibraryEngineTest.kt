package com.xinghai.starlog.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ExerciseLibraryEngineTest {
    private val custom = Exercise("custom", "弹力带划船", "背部", "弹力带", "", custom = true)

    @Test fun deleteRemovesUnreferencedActionAndKeepsWorkoutSnapshot() {
        val historical = WorkoutSession(name = "旧训练", finishedAt = 100L,
            exercises = listOf(WorkoutExercise(exerciseId = custom.id, name = custom.name)))
        val state = StoreSnapshot(exercises = listOf(custom), workouts = listOf(historical))

        val updated = ExerciseLibraryEngine.delete(state, custom.id)

        assertEquals(emptyList<Exercise>(), updated.exercises)
        assertEquals(custom.name, updated.workouts.single().exercises.single().name)
    }

    @Test fun cannotDeleteActionStillUsedInPlan() {
        val plan = TrainingPlan(id = "plan", name = "训练", exercises = listOf(PlanExercise(exerciseId = custom.id)))
        val state = StoreSnapshot(exercises = listOf(custom), plans = listOf(plan))

        assertThrows(IllegalArgumentException::class.java) { ExerciseLibraryEngine.delete(state, custom.id) }
        assertEquals(custom, state.exercises.single())
        assertEquals(custom.id, state.plans.single().exercises.single().exerciseId)
    }

    @Test fun cannotDeleteActionUsedInActiveWorkout() {
        val active = WorkoutSession(name = "训练", exercises = listOf(WorkoutExercise(exerciseId = custom.id, name = custom.name)))
        assertThrows(IllegalArgumentException::class.java) {
            ExerciseLibraryEngine.delete(StoreSnapshot(exercises = listOf(custom), activeWorkout = active), custom.id)
        }
    }

    @Test fun addUpdateAndDeleteRespectCatalogRules() {
        val created = ExerciseLibraryEngine.add(StoreSnapshot(), custom)
        assertEquals(custom, created.exercises.single())
        val changed = ExerciseLibraryEngine.update(created, custom.copy(name = "坐姿弹力带划船"))
        assertEquals("坐姿弹力带划船", changed.exercises.single().name)
        assertThrows(IllegalArgumentException::class.java) {
            ExerciseLibraryEngine.add(created, custom.copy(id = "other"))
        }
        assertEquals(emptyList<Exercise>(), ExerciseLibraryEngine.delete(changed, custom.id).exercises)
    }

    @Test fun exerciseProposalChecksConcurrencyAndKeepsPreviousSnapshot() {
        val state = StoreSnapshot(exercises = listOf(custom))
        val change = PendingExerciseChange(kind = ExerciseChangeKind.UPDATE,
            exercise = custom.copy(instructions = "新说明"), previousExercise = custom)
        val pending = ExerciseLibraryEngine.enqueueChange(state, change)
        assertEquals(change, pending.pendingExerciseChanges.single())
        assertThrows(IllegalArgumentException::class.java) {
            ExerciseLibraryEngine.applyChange(pending.copy(exercises = listOf(custom.copy(muscle = "胸部"))), change)
        }
        assertEquals("新说明", ExerciseLibraryEngine.applyChange(pending, change).exercises.single().instructions)
    }

    @Test fun cannotDeleteActionReferencedByPendingPlan() {
        val plan = TrainingPlan(name = "训练", exercises = listOf(PlanExercise(exerciseId = custom.id)))
        val change = PendingPlanChange(kind = PlanChangeKind.CREATE, plan = plan)
        assertThrows(IllegalArgumentException::class.java) {
            ExerciseLibraryEngine.delete(StoreSnapshot(exercises = listOf(custom), pendingPlanChanges = listOf(change)), custom.id)
        }
    }
}
