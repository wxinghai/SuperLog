package com.xinghai.starlog.ui.workout

import androidx.compose.runtime.mutableStateMapOf
import com.xinghai.starlog.domain.WorkoutExercise
import com.xinghai.starlog.domain.WorkoutSession
import com.xinghai.starlog.domain.WorkoutSet
import com.xinghai.starlog.domain.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutEditorBulkApplyTest {
    @Test fun applyingDownCopiesCurrentSetValueToItAndFollowingSets() {
        val sets = listOf(WorkoutSet(weightKg = 10.0, reps = 8), WorkoutSet(weightKg = 20.0, reps = 10), WorkoutSet(weightKg = 30.0, reps = 12))
        val exercise = WorkoutExercise(exerciseId = "catalog", name = "深蹲", sets = sets)
        val editor = WorkoutEditor(WorkoutSession(name = "训练", exercises = listOf(exercise)), mutableStateMapOf()) { _, _ -> }

        editor.applySetValueToDirection(exercise.id, sets[1].id, "reps", "6", 1)

        assertEquals(listOf(8, 6, 6), editor.session.exercises.single().sets.map { it.reps })
        assertEquals(listOf(10.0, 20.0, 30.0), editor.session.exercises.single().sets.map { it.weightKg })
    }

    @Test fun applyingUpCopiesCurrentSetValueToItAndPreviousSets() {
        val sets = listOf(WorkoutSet(weightKg = 10.0), WorkoutSet(weightKg = 20.0), WorkoutSet(weightKg = 30.0))
        val exercise = WorkoutExercise(exerciseId = "catalog", name = "深蹲", sets = sets)
        val editor = WorkoutEditor(WorkoutSession(name = "训练", exercises = listOf(exercise)), mutableStateMapOf()) { _, _ -> }

        editor.applySetValueToDirection(exercise.id, sets[1].id, "weight", "42.5", -1)

        assertEquals(listOf(42.5, 42.5, 30.0), editor.session.exercises.single().sets.map { it.weightKg })
    }

    @Test fun malformedDraftsFallBackToLiveValuesAndStillCommit() {
        val set = WorkoutSet(weightKg = 45.359237, reps = 8)
        val exercise = WorkoutExercise(exerciseId = "catalog", name = "深蹲",
            weightUnit = WeightUnit.LBS, sets = listOf(set))
        val drafts = mutableStateMapOf("${exercise.id}:${set.id}:reps" to "")
        val editor = WorkoutEditor(WorkoutSession(name = "训练", exercises = listOf(exercise)), drafts) { _, _ -> }

        assertTrue(editor.commitAll())

        assertEquals(8, editor.session.exercises.single().sets.single().reps)
        assertTrue(drafts.isEmpty())
        assertTrue(editor.errors.isEmpty())

        editor.edit("${exercise.id}:${set.id}:reps", "12")
        assertTrue(editor.commitAll())
        assertEquals(12, editor.session.exercises.single().sets.single().reps)
        assertTrue(editor.errors.isEmpty())

        editor.edit("${exercise.id}:${set.id}:weight", "not-a-number")
        assertTrue(editor.commitAll())
        assertEquals(45.359237, editor.session.exercises.single().sets.single().weightKg, 0.0)
        assertTrue(editor.errors.isEmpty())
    }

    @Test fun directionalApplyUsesPersistenceBoundsInsteadOfOrdinaryBounds() {
        val sets = listOf(
            WorkoutSet(weightKg = 10.0, reps = 8, seconds = 30),
            WorkoutSet(weightKg = 20.0, reps = 9, seconds = 40),
            WorkoutSet(weightKg = 30.0, reps = 10, seconds = 50),
        )
        val exercise = WorkoutExercise(exerciseId = "catalog", name = "深蹲", sets = sets)
        val editor = WorkoutEditor(WorkoutSession(name = "训练", exercises = listOf(exercise)), mutableStateMapOf()) { _, _ -> }
        val sourceId = sets[0].id

        editor.applySetValueToDirection(exercise.id, sourceId, "weight", "0", 1)
        assertEquals(listOf(0.0, 0.0, 0.0), editor.session.exercises.single().sets.map { it.weightKg })

        editor.applySetValueToDirection(exercise.id, sourceId, "reps", "0", 1)
        assertEquals(listOf(0, 0, 0), editor.session.exercises.single().sets.map { it.reps })

        editor.applySetValueToDirection(exercise.id, sourceId, "seconds", "0", 1)
        assertEquals(listOf(0, 0, 0), editor.session.exercises.single().sets.map { it.seconds })

        editor.applySetValueToDirection(exercise.id, sourceId, "weight", "10001", 1)
        assertEquals(listOf(10_001.0, 10_001.0, 10_001.0), editor.session.exercises.single().sets.map { it.weightKg })

        editor.applySetValueToDirection(exercise.id, sourceId, "reps", "10001", 1)
        assertEquals(listOf(10_001, 10_001, 10_001), editor.session.exercises.single().sets.map { it.reps })

        editor.applySetValueToDirection(exercise.id, sourceId, "seconds", "10001", 1)
        assertEquals(listOf(10_001, 10_001, 10_001), editor.session.exercises.single().sets.map { it.seconds })

        editor.applySetValueToDirection(exercise.id, sourceId, "weight", "1000000", 1)
        assertEquals(listOf(1_000_000.0, 1_000_000.0, 1_000_000.0), editor.session.exercises.single().sets.map { it.weightKg })

        editor.applySetValueToDirection(exercise.id, sourceId, "reps", "1000000", 1)
        assertEquals(listOf(1_000_000, 1_000_000, 1_000_000), editor.session.exercises.single().sets.map { it.reps })

        editor.applySetValueToDirection(exercise.id, sourceId, "seconds", "31536000", 1)
        assertEquals(listOf(31_536_000, 31_536_000, 31_536_000), editor.session.exercises.single().sets.map { it.seconds })
    }

    @Test fun directionalApplyIgnoresMalformedAndUnpersistableValues() {
        val sets = listOf(
            WorkoutSet(weightKg = 10.0, reps = 8, seconds = 30),
            WorkoutSet(weightKg = 20.0, reps = 9, seconds = 40),
        )
        val exercise = WorkoutExercise(exerciseId = "catalog", name = "深蹲", sets = sets)
        val drafts = mutableStateMapOf<String, String>()
        val updates = mutableListOf<WorkoutSession>()
        val editor = WorkoutEditor(
            WorkoutSession(name = "训练", exercises = listOf(exercise)),
            drafts,
        ) { edited, _ -> updates += edited }
        val sourceKey = "${exercise.id}:${sets[0].id}:weight"
        drafts[sourceKey] = "not-a-number"

        listOf("", "NaN", "Infinity", "1e309", "not-a-number", "-1", "1000001").forEach { text ->
            editor.applySetValueToDirection(exercise.id, sets[0].id, "weight", text, 1)
        }
        listOf("1.5", "1000001", "999999999999999999999999").forEach { text ->
            editor.applySetValueToDirection(exercise.id, sets[0].id, "reps", text, 1)
        }
        listOf("-1", "31536001", "999999999999999999999999").forEach { text ->
            editor.applySetValueToDirection(exercise.id, sets[0].id, "seconds", text, 1)
        }

        assertTrue(updates.isEmpty())
        assertEquals(listOf(10.0, 20.0), editor.session.exercises.single().sets.map { it.weightKg })
        assertEquals(listOf(8, 9), editor.session.exercises.single().sets.map { it.reps })
        assertEquals(listOf(30, 40), editor.session.exercises.single().sets.map { it.seconds })
        assertEquals("not-a-number", drafts[sourceKey])
    }

    @Test fun directionalApplyClearsTargetDraftsButKeepsOtherFields() {
        val sets = listOf(
            WorkoutSet(weightKg = 10.0, reps = 8),
            WorkoutSet(weightKg = 20.0, reps = 9),
            WorkoutSet(weightKg = 30.0, reps = 10),
        )
        val exercise = WorkoutExercise(exerciseId = "catalog", name = "深蹲", sets = sets)
        val targetWeightKey = "${exercise.id}:${sets[1].id}:weight"
        val targetRepsKey = "${exercise.id}:${sets[1].id}:reps"
        val drafts = mutableStateMapOf(targetWeightKey to "77", targetRepsKey to "99")
        val editor = WorkoutEditor(
            WorkoutSession(name = "训练", exercises = listOf(exercise)),
            drafts,
        ) { _, _ -> }

        editor.applySetValueToDirection(exercise.id, sets[0].id, "weight", "42.5", 1)

        assertFalse(drafts.containsKey(targetWeightKey))
        assertEquals("99", drafts[targetRepsKey])
        assertEquals(listOf(42.5, 42.5, 42.5), editor.session.exercises.single().sets.map { it.weightKg })
    }

    @Test fun directionalPoundCopyReplacesLegacyInvalidMeasurementsWithPersistableValues() {
        val sets = listOf(
            WorkoutSet(weightKg = 0.0, reps = 8),
            WorkoutSet(weightKg = Double.NaN, reps = 9),
            WorkoutSet(weightKg = 30.0, reps = 10),
        )
        val exercise = WorkoutExercise(
            exerciseId = "catalog",
            name = "深蹲",
            weightUnit = WeightUnit.LBS,
            sets = sets,
        )
        val editor = WorkoutEditor(WorkoutSession(name = "训练", exercises = listOf(exercise)), mutableStateMapOf()) { _, _ -> }

        editor.applySetValueToDirection(exercise.id, sets[0].id, "weight", "220.462262185", 1)

        val copied = editor.session.exercises.single().sets
        assertTrue(copied.all { it.weightKg.isFinite() && it.weightKg in 0.0..1_000_000.0 })
        copied.forEach { assertEquals(100.0, it.weightKg, 1e-9) }
    }

    @Test fun resettingWorkoutTimerStartsAtZeroAndLeavesItPausedUntilResumed() {
        val active = WorkoutSession(name = "训练", startedAt = 1_000L, pausedDurationMs = 250L)
        val editor = WorkoutEditor(active, mutableStateMapOf()) { _, _ -> }

        editor.resetWorkoutTimer(now = 5_000L)

        assertEquals(5_000L, editor.session.startedAt)
        assertEquals(5_000L, editor.session.pausedAt)
        assertEquals(0L, editor.session.pausedDurationMs)

        editor.togglePause(now = 5_000L)
        assertEquals(null, editor.session.pausedAt)
        assertEquals(0L, editor.session.pausedDurationMs)
    }
}
