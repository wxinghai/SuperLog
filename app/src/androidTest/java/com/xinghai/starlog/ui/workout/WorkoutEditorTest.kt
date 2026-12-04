package com.xinghai.starlog.ui.workout

import androidx.compose.runtime.mutableStateMapOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xinghai.starlog.domain.RestTimerEngine
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.domain.TrackingType
import com.xinghai.starlog.domain.WorkoutExercise
import com.xinghai.starlog.domain.WorkoutSession
import com.xinghai.starlog.domain.WorkoutSet
import com.xinghai.starlog.domain.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the real Compose snapshot state on Android, with deterministic timestamps. */
@RunWith(AndroidJUnit4::class)
class WorkoutEditorTest {
    @Test
    fun completingDuringPauseResumesWorkoutAndStartsRestAtCompletionTime() {
        val updates = mutableListOf<WorkoutSession>()
        val editor = newEditor(updates = updates)
        assertTrue(editor.toggleSet(EXERCISE, FIRST_SET, 10_000L))
        assertEquals(10_000L, editor.firstSet().completedAt)
        assertEquals(100_000L, editor.session.restEndsAt)

        editor.togglePause(20_000L)
        val paused = editor.session
        assertEquals(20_000L, paused.pausedAt)
        assertEquals(80_000L, paused.restEndsAt!! - paused.pausedAt!!)
        assertTrue(editor.toggleSet(EXERCISE, SECOND_SET, 25_000L))
        assertEquals(25_000L, editor.session.exercises.single().sets[1].completedAt)
        assertNull(editor.session.pausedAt)
        assertEquals(115_000L, editor.session.restEndsAt)
        assertEquals(75_000L, RestTimerEngine.remainingMs(editor.session, 40_000L))
        assertEquals(editor.session, RestTimerEngine.rebaseEditorUpdate(paused, editor.session, paused))

        editor.togglePause(30_000L)
        editor.togglePause(200_000L)
        assertNull(editor.session.pausedAt)
        assertEquals(175_000L, editor.session.pausedDurationMs)
        assertEquals(285_000L, editor.session.restEndsAt)

        editor.togglePause(210_000L)
        editor.togglePause(220_000L)
        assertEquals(185_000L, editor.session.pausedDurationMs)
        assertEquals(295_000L, editor.session.restEndsAt)
        assertEquals(editor.session, updates.last())

        assertTrue(editor.toggleSet(EXERCISE, SECOND_SET, 230_000L))
        assertNull(editor.session.exercises.single().sets[1].completedAt)
        assertNull(editor.session.restEndsAt)
        assertTrue(editor.toggleSet(EXERCISE, SECOND_SET, 231_000L))
        assertEquals(321_000L, editor.session.restEndsAt)

        // Rest already expired before pausing must not be resurrected on resume.
        editor.togglePause(330_000L)
        editor.togglePause(340_000L)
        assertNull(editor.session.restEndsAt)
        assertEquals(195_000L, editor.session.pausedDurationMs)
    }

    @Test
    fun malformedNumericDraftsFallBackToBoundedValuesAndDoNotBlockCompletion() {
        data class Case(
            val type: TrackingType,
            val field: String,
            val text: String,
            val expectedWeightKg: Double,
            val expectedReps: Int,
            val expectedSeconds: Int,
            val expectedRpe: Double?,
        )
        val cases = listOf(
            Case(TrackingType.REPS, "weight", "", 50.0, 8, 30, 7.0),
            Case(TrackingType.REPS, "weight", "NaN", 50.0, 8, 30, 7.0),
            Case(TrackingType.REPS, "weight", "Infinity", 50.0, 8, 30, 7.0),
            Case(TrackingType.REPS, "weight", "10001", 10000.0, 8, 30, 7.0),
            Case(TrackingType.REPS, "reps", "", 50.0, 8, 30, 7.0),
            Case(TrackingType.REPS, "reps", "1.5", 50.0, 8, 30, 7.0),
            Case(TrackingType.REPS, "reps", "10001", 50.0, 10000, 30, 7.0),
            Case(TrackingType.REPS, "rpe", "", 50.0, 8, 30, null),
            Case(TrackingType.REPS, "rpe", "0", 50.0, 8, 30, 1.0),
            Case(TrackingType.REPS, "rpe", "11", 50.0, 8, 30, 10.0),
            Case(TrackingType.REPS, "rpe", "not-a-number", 50.0, 8, 30, 7.0),
            Case(TrackingType.TIME, "seconds", "", 50.0, 8, 30, 7.0),
            Case(TrackingType.TIME, "seconds", "1.5", 50.0, 8, 30, 7.0),
            Case(TrackingType.TIME, "seconds", "86401", 50.0, 8, 86400, 7.0),
        )
        cases.forEach { case ->
            val initial = session(case.type).editSet(EXERCISE, FIRST_SET) {
                it.copy(weightKg = 50.0, reps = 8, seconds = 30, rpe = 7.0)
            }
            val editor = newEditor(initial)
            val key = "$EXERCISE:$FIRST_SET:${case.field}"
            editor.edit(key, case.text)

            assertTrue("Must commit $case", editor.commitAll())
            assertEquals(case.expectedWeightKg, editor.firstSet().weightKg, 0.0)
            assertEquals(case.expectedReps, editor.firstSet().reps)
            assertEquals(case.expectedSeconds, editor.firstSet().seconds)
            assertEquals(case.expectedRpe, editor.firstSet().rpe)
            assertTrue(editor.drafts.isEmpty())
            assertTrue(editor.errors.isEmpty())
            assertTrue("Must complete $case", editor.toggleSet(EXERCISE, FIRST_SET, 10_000L))
        }

        val legacy = newEditor(session().editSet(EXERCISE, FIRST_SET) {
            it.copy(weightKg = 12_000.0, reps = 20_000, seconds = 90_000, rpe = 12.0)
        })
        legacy.edit("$EXERCISE:$FIRST_SET:weight", "")
        legacy.edit("$EXERCISE:$FIRST_SET:reps", "")
        legacy.edit("$EXERCISE:$FIRST_SET:seconds", "")
        legacy.edit("$EXERCISE:$FIRST_SET:rpe", "invalid")
        assertTrue(legacy.commitAll())
        assertEquals(10_000.0, legacy.firstSet().weightKg, 0.0)
        assertEquals(10_000, legacy.firstSet().reps)
        assertEquals(86_400, legacy.firstSet().seconds)
        assertEquals(10.0, legacy.firstSet().rpe!!, 0.0)
        assertTrue(legacy.firstSet().isValid(TrackingType.REPS))

        val valid = newEditor()
        valid.edit("$EXERCISE:$FIRST_SET:weight", "10000")
        valid.edit("$EXERCISE:$FIRST_SET:reps", "10000")
        assertTrue(valid.commitAll())
        assertEquals(10000.0, valid.firstSet().weightKg, 0.0)
        assertEquals(10000, valid.firstSet().reps)
        assertTrue(valid.toggleSet(EXERCISE, FIRST_SET, 10_000L))

        // Validate model values too, even if no text field has been edited.
        listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach { weight ->
            val initial = session().editSet(EXERCISE, FIRST_SET) { it.copy(weightKg = weight) }
            val updates = mutableListOf<WorkoutSession>()
            val editor = newEditor(initial, updates)
            assertFalse(editor.toggleSet(EXERCISE, FIRST_SET, 10_000L))
            assertFalse(editor.firstSet().completed)
            assertNull(editor.firstSet().completedAt)
            assertNull(editor.session.restEndsAt)
            assertTrue(updates.isEmpty())
        }
        val emptyUpdates = mutableListOf<WorkoutSession>()
        val empty = newEditor(session().copy(exercises = emptyList()), emptyUpdates)
        assertFalse(empty.toggleSet(EXERCISE, FIRST_SET, 10_000L))
        assertTrue(emptyUpdates.isEmpty())

        // Zero weight is valid for a bodyweight exercise; zero RPE is clamped to the minimum.
        val bodyweight = newEditor()
        bodyweight.edit("$EXERCISE:$FIRST_SET:weight", "0")
        assertTrue(bodyweight.toggleSet(EXERCISE, FIRST_SET, 10_000L))
        assertEquals(0.0, bodyweight.firstSet().weightKg, 0.0)
        val rpeKey = "$EXERCISE:$FIRST_SET:rpe"
        bodyweight.edit(rpeKey, "10")
        assertTrue(bodyweight.commit(rpeKey))
        assertEquals(10.0, bodyweight.firstSet().rpe!!, 0.0)
        assertTrue(bodyweight.firstSet().isValid(TrackingType.REPS))
        bodyweight.edit(rpeKey, "")
        assertTrue(bodyweight.commit(rpeKey))
        assertNull(bodyweight.firstSet().rpe)
    }

    @Test
    fun poundDraftsConvertFiniteInputAndKeepStoredKilogramsOtherwise() {
        val initial = session().editExercise(EXERCISE) { it.copy(weightUnit = WeightUnit.LBS) }
            .editSet(EXERCISE, FIRST_SET) { it.copy(weightKg = 100.0) }
        val editor = newEditor(initial)
        val key = "$EXERCISE:$FIRST_SET:weight"

        editor.edit(key, "220.462262185")
        assertTrue(editor.commit(key))
        assertEquals(100.0, editor.firstSet().weightKg, 1e-9)

        listOf("", "NaN", "Infinity", "corrupt").forEach { text ->
            editor.edit(key, text)
            assertTrue(editor.commit(key))
            assertEquals(100.0, editor.firstSet().weightKg, 1e-9)
        }

        editor.edit(key, "10001")
        assertTrue(editor.commit(key))
        assertEquals(toWeightKg(10_000.0, WeightUnit.LBS), editor.firstSet().weightKg, 1e-9)
        assertTrue(editor.errors.isEmpty())
    }

    @Test
    fun malformedFallbackDoesNotReplaceSameFieldArrivingFromParent() {
        val initial = session().editSet(EXERCISE, FIRST_SET) {
            it.copy(weightKg = 50.0, reps = 8)
        }
        val updates = mutableListOf<WorkoutSession>()
        val editor = newEditor(initial, updates)
        editor.edit("$EXERCISE:$FIRST_SET:reps", "not-a-number")
        editor.edit("$EXERCISE:$FIRST_SET:weight", "42.5")
        assertTrue(editor.commitAll())
        assertEquals(1, updates.size)

        val external = initial.editSet(EXERCISE, FIRST_SET) { it.copy(reps = 12) }
        editor.receive(external)
        assertEquals(12, editor.firstSet().reps)
        assertEquals(42.5, editor.firstSet().weightKg, 0.0)
    }

    @Test
    fun sequentialCommitsSurviveEarlierAcknowledgementsWithoutEmittingMoreUpdates() {
        val updates = mutableListOf<WorkoutSession>()
        val editor = newEditor(updates = updates)
        editor.edit("$EXERCISE:$FIRST_SET:weight", "42.5")
        assertTrue(editor.commit("$EXERCISE:$FIRST_SET:weight"))
        editor.edit("$EXERCISE:$FIRST_SET:reps", "8")
        assertTrue(editor.commit("$EXERCISE:$FIRST_SET:reps"))
        editor.edit("notes", "今天状态很好")
        assertTrue(editor.commit("notes"))
        assertTrue(editor.toggleSet(EXERCISE, FIRST_SET, 10_000L))
        val expected = editor.session
        val acknowledgements = updates.toList()
        assertEquals(4, acknowledgements.size)
        assertEquals(42.5, editor.firstSet().weightKg, 0.0)
        assertEquals(8, editor.firstSet().reps)
        assertEquals("今天状态很好", expected.notes)

        acknowledgements.forEach { acknowledgement ->
            editor.receive(acknowledgement)
            assertEquals(expected, editor.session)
            editor.receive(acknowledgement) // A repeated delivery must also be harmless.
            assertEquals(expected, editor.session)
            assertEquals(4, updates.size)
        }
        // Once all patches are acknowledged, a subsequent external edit must be accepted.
        val external = expected.copy(notes = "外部更新")
        editor.receive(external)
        assertEquals(external, editor.session)
        assertEquals(4, updates.size)
    }

    @Test
    fun rebasingPendingCompletionPauseAndRemovalDoesNotRepeatTheirEffects() {
        val initial = session()
        val updates = mutableListOf<WorkoutSession>()
        val editor = newEditor(initial, updates)
        assertTrue(editor.toggleSet(EXERCISE, FIRST_SET, 10_000L))
        editor.togglePause(20_000L)
        editor.togglePause(50_000L)
        editor.removeSet(EXERCISE, SECOND_SET)
        val expected = editor.session
        val updateCount = updates.size

        // Unrelated external edits force the same outstanding patches to replay repeatedly.
        repeat(3) { index ->
            val incoming = initial.copy(notes = "外部笔记 $index")
            editor.receive(incoming)
            assertEquals(expected.copy(notes = incoming.notes), editor.session)
            assertEquals(1, editor.session.exercises.single().sets.size)
            assertTrue(editor.firstSet().completed)
            assertEquals(10_000L, editor.firstSet().completedAt)
            assertEquals(30_000L, editor.session.pausedDurationMs)
            assertEquals(130_000L, editor.session.restEndsAt)
            assertNull(editor.session.pausedAt)
            assertEquals(updateCount, updates.size)
        }
        // Replaying removal of the rest-owning set clears its deadline, without toggling it back.
        editor.removeSet(EXERCISE, FIRST_SET)
        val countAfterRemoval = updates.size
        repeat(2) { index ->
            editor.receive(initial.copy(notes = "移除后 $index"))
            assertTrue(editor.session.exercises.single().sets.isEmpty())
            assertNull(editor.session.restEndsAt)
            assertEquals(30_000L, editor.session.pausedDurationMs)
            assertEquals(countAfterRemoval, updates.size)
        }
    }

    @Test
    fun draftsStayLocalAndCommitNormalizedFieldsTogether() {
        val initial = session()
        val updates = mutableListOf<WorkoutSession>()
        val editor = newEditor(initial, updates)
        val weightKey = "$EXERCISE:$FIRST_SET:weight"
        val repsKey = "$EXERCISE:$FIRST_SET:reps"
        val restKey = "$EXERCISE:rest"
        editor.edit(weightKey, " 42,50 ")
        editor.edit(repsKey, "8.5")
        editor.edit(restKey, "75")
        editor.edit("notes", "保留笔记\n下次继续")
        assertEquals(initial, editor.session)
        assertTrue(updates.isEmpty())

        assertTrue(editor.commitAll())
        assertEquals(1, updates.size)
        assertEquals(42.5, editor.firstSet().weightKg, 0.0)
        assertEquals(10, editor.firstSet().reps)
        assertEquals(90, editor.session.exercises.single().restSeconds)
        assertEquals("保留笔记\n下次继续", editor.session.notes)
        assertTrue(editor.drafts.isEmpty())
        assertTrue(editor.errors.isEmpty())

        editor.edit(repsKey, "8")
        assertTrue(editor.commit(repsKey))
        assertEquals(8, editor.firstSet().reps)
        assertEquals(2, updates.size)

        editor.edit(repsKey, "09")
        assertFalse(editor.errors.containsKey(repsKey))
        assertEquals(8, editor.firstSet().reps) // Editing alone still does not persist.
        assertTrue(editor.commit(repsKey))
        assertEquals(9, editor.firstSet().reps)
        assertTrue(editor.drafts.isEmpty())
        assertTrue(editor.errors.isEmpty())
        assertEquals(3, updates.size)
        assertTrue(editor.commitAll())
        assertEquals(3, updates.size) // No-op commits must not trigger persistence.

        val timed = newEditor(session(TrackingType.TIME))
        timed.edit("$EXERCISE:$FIRST_SET:seconds", "60")
        assertTrue(timed.toggleSet(EXERCISE, FIRST_SET, 10_000L))
        assertEquals(60, timed.firstSet().seconds)
        assertTrue(timed.drafts.isEmpty())
    }

    @Test
    fun batchAddExcludesExistingExercisesAndReplaysWithTheSameIdsAndOrder() {
        val initial = session()
        val updates = mutableListOf<WorkoutSession>()
        val editor = newEditor(initial, updates)
        val timed = catalogExercise("timed", TrackingType.TIME)
        val reps = catalogExercise("reps")
        val ids = editor.addExercises(listOf(timed, catalogExercise("library-exercise"), reps, timed), 120)
        val expected = editor.session.exercises
        assertEquals(1, updates.size)
        assertEquals(listOf("library-exercise", "timed", "reps"), expected.map { it.exerciseId })
        assertEquals(expected.drop(1).map { it.id }, ids)
        assertEquals(TrackingType.TIME, expected[1].trackingType)
        assertEquals(120, expected[1].restSeconds)
        assertTrue(expected[1].sets.single().isValid(TrackingType.TIME))
        repeat(3) { index ->
            editor.receive(initial.copy(notes = "external $index", restEndsAt = 50_000L))
            assertEquals(expected, editor.session.exercises)
            assertEquals(50_000L, editor.session.restEndsAt)
            assertEquals(1, updates.size)
        }
        assertTrue(editor.addExercises(listOf(timed, reps), 90).isEmpty())
        assertEquals(1, updates.size)
    }

    @Test
    fun rapidMovesUseLatestNeighborsAndKeepDraftsAndTimersThroughRebase() {
        val first = session().exercises.single()
        val second = first.copy(id = "second", exerciseId = "second-library")
        val third = first.copy(id = "third", exerciseId = "third-library")
        val initial = session().copy(exercises = listOf(first, second, third),
            pausedAt = 20_000L, pausedDurationMs = 5_000L, restEndsAt = 80_000L)
        val updates = mutableListOf<WorkoutSession>()
        val editor = newEditor(initial, updates)
        val draftKey = "$EXERCISE:$FIRST_SET:weight"
        editor.edit(draftKey, "invalid")
        editor.moveExercise(EXERCISE, 1)
        editor.moveExercise(EXERCISE, 1)
        editor.moveExercise(EXERCISE, 1) // Already at the boundary.
        assertEquals(2, updates.size)
        assertEquals(listOf("second", "third", EXERCISE), editor.session.exercises.map { it.id })
        val expected = editor.session
        repeat(3) { index ->
            editor.receive(initial.copy(notes = "moved $index"))
            assertEquals(expected.copy(notes = "moved $index"), editor.session)
            assertEquals("invalid", editor.drafts[draftKey])
        }
        // Acknowledging the first move must replay only the second move.
        editor.receive(updates.first())
        assertEquals(expected, editor.session)
        editor.receive(updates.last())
        editor.receive(expected.copy(notes = "acknowledged"))
        assertEquals(expected.copy(notes = "acknowledged"), editor.session)
        assertEquals(2, updates.size)
    }

    @Test
    fun replacementRequiresExplicitDraftDiscardAndResetsTrackingWithoutMovingTheSlot() {
        val original = session().exercises.single().copy(sets = listOf(
            WorkoutSet(id = FIRST_SET, weightKg = 80.0, reps = 6, seconds = 99),
            WorkoutSet(id = SECOND_SET, weightKg = 90.0, reps = 5, seconds = 88)))
        val other = original.copy(id = "other", exerciseId = "other-library")
        val initial = session().copy(exercises = listOf(other, original), restEndsAt = 123_000L,
            pausedAt = 8_000L, pausedDurationMs = 2_000L)
        val updates = mutableListOf<WorkoutSession>()
        val editor = newEditor(initial, updates)
        val repsKey = "$EXERCISE:$FIRST_SET:reps"
        editor.edit(repsKey, "")
        editor.edit("$EXERCISE:rest", "75")
        editor.edit("other:$FIRST_SET:weight", "42.5")
        val replacement = catalogExercise("timed", TrackingType.TIME)
        assertFalse(editor.replaceExercise(EXERCISE, replacement))
        assertEquals(initial, editor.session)
        assertEquals("", editor.drafts[repsKey])
        assertTrue(editor.errors.isEmpty())
        assertTrue(updates.isEmpty())

        assertTrue(editor.replaceExercise(EXERCISE, replacement, discardDrafts = true))
        val expected = editor.session
        val replaced = expected.exercises.last()
        assertEquals(listOf("other", EXERCISE), expected.exercises.map { it.id })
        assertEquals("timed", replaced.exerciseId)
        assertEquals(TrackingType.TIME, replaced.trackingType)
        assertEquals(90, replaced.restSeconds)
        assertEquals(2, replaced.sets.size)
        assertTrue(replaced.sets.none { it.id in setOf(FIRST_SET, SECOND_SET) })
        assertEquals(2, replaced.sets.map { it.id }.distinct().size)
        assertTrue(replaced.sets.all { !it.completed && it.completedAt == null && it.seconds == 30 && it.weightKg == 0.0 })
        assertFalse(editor.hasExerciseDrafts(EXERCISE))
        assertTrue(editor.errors.isEmpty())
        assertEquals("42.5", editor.drafts["other:$FIRST_SET:weight"])
        assertEquals(initial.restEndsAt, expected.restEndsAt)
        assertEquals(initial.pausedAt, expected.pausedAt)
        assertEquals(initial.pausedDurationMs, expected.pausedDurationMs)
        repeat(3) { index ->
            editor.receive(initial.copy(notes = "replacement $index"))
            assertEquals(expected.copy(notes = "replacement $index"), editor.session)
            assertEquals(1, updates.size)
        }
        // A later set edit must survive acknowledgement of the replacement patch.
        editor.edit("$EXERCISE:${replaced.sets.first().id}:seconds", "45")
        assertTrue(editor.commitAll())
        editor.receive(updates.first())
        assertEquals(45, editor.session.exercises.last().sets.first().seconds)
    }

    @Test
    fun completedRecordsBlockReplacementEvenWhenCompletionArrivesDuringRebase() {
        val initial = session()
        val editor = newEditor(initial)
        val replacement = catalogExercise("timed", TrackingType.TIME)
        assertTrue(editor.replaceExercise(EXERCISE, replacement))
        val completed = initial.editSet(EXERCISE, FIRST_SET) { it.copy(completed = true, completedAt = 10_000L) }
            .copy(restEndsAt = 100_000L)
        editor.receive(completed)
        assertEquals(completed, editor.session)
        editor.edit("$EXERCISE:$SECOND_SET:reps", "")
        assertFalse(editor.replaceExercise(EXERCISE, replacement, discardDrafts = true))
        assertEquals("", editor.drafts["$EXERCISE:$SECOND_SET:reps"])
        assertEquals(completed, editor.session)
    }

    @Test
    fun replacementRejectsDuplicatesAndMissingSlotsWithoutDiscardingDrafts() {
        val initial = session()
        val editor = newEditor(initial)
        val key = "$EXERCISE:$FIRST_SET:weight"
        editor.edit(key, "12.")
        assertFalse(editor.replaceExercise(EXERCISE, catalogExercise("library-exercise"), discardDrafts = true))
        assertFalse(editor.replaceExercise("removed", catalogExercise("new"), discardDrafts = true))
        assertEquals(initial, editor.session)
        assertEquals("12.", editor.drafts[key])
    }

    @Test
    fun parentRestAdjustmentSurvivesUnacknowledgedSetEditReplayAndFeedsTheNextSet() {
        val initial = session().editSet(EXERCISE, FIRST_SET) {
            it.copy(completed = true, completedAt = 10_000L)
        }.copy(restEndsAt = 100_000L)
        val updates = mutableListOf<WorkoutSession>()
        val editor = newEditor(initial, updates)
        editor.edit("$EXERCISE:$SECOND_SET:weight", "42.5")
        assertTrue(editor.commitAll())
        val adjusted = RestTimerEngine.adjustExerciseRest(initial, EXERCISE, 10, now = 20_000L)
        editor.receive(adjusted)
        assertEquals(100, editor.session.exercises.single().restSeconds)
        assertEquals(110_000L, editor.session.restEndsAt)
        assertEquals(42.5, editor.session.exercises.single().sets[1].weightKg, 0.0)
        editor.receive(adjusted.copy(notes = "外部更新"))
        assertEquals(110_000L, editor.session.restEndsAt)
        assertEquals(1, updates.size)
        assertTrue(editor.toggleSet(EXERCISE, SECOND_SET, 30_000L))
        assertEquals(130_000L, editor.session.restEndsAt)
    }

    @Test
    fun staleRestDialogDraftCannotOverwriteParentAdjustment() {
        val adjusted = RestTimerEngine.adjustExerciseRest(session(), EXERCISE, 10, now = 20_000L)
        val drafts = mutableStateMapOf("$EXERCISE:rest" to "45")
        val updates = mutableListOf<WorkoutSession>()
        val editor = WorkoutEditor(adjusted, drafts) { edited, _ -> updates += edited }
        assertTrue(editor.commitAll())
        assertEquals(adjusted, editor.session)
        assertTrue(drafts.isEmpty())
        assertTrue(updates.isEmpty())
    }

    @Test
    fun newLibraryExerciseUsesBuiltInNinetySecondsAndPreservesExistingRest() {
        val initial = session().editExercise(EXERCISE) { it.copy(restSeconds = 120) }
        val editor = newEditor(initial)
        editor.addExercises(listOf(catalogExercise("new")))
        assertEquals(listOf(120, 90), editor.session.exercises.map { it.restSeconds })
    }

    private fun catalogExercise(id: String, type: TrackingType = TrackingType.REPS) =
        Exercise(id, "动作 $id", "胸部", "自重", "测试说明", trackingType = type)

    private fun newEditor(
        initial: WorkoutSession = session(),
        updates: MutableList<WorkoutSession> = mutableListOf(),
    ): WorkoutEditor = WorkoutEditor(initial, mutableStateMapOf()) { edited, _ -> updates += edited }

    private fun session(type: TrackingType = TrackingType.REPS): WorkoutSession = WorkoutSession(
        id = "workout",
        name = "测试训练",
        startedAt = 1_000L,
        exercises = listOf(
            WorkoutExercise(
                id = EXERCISE,
                exerciseId = "library-exercise",
                name = "测试动作",
                trackingType = type,
                restSeconds = 90,
                sets = listOf(WorkoutSet(id = FIRST_SET), WorkoutSet(id = SECOND_SET)),
            ),
        ),
    )

    private fun WorkoutEditor.firstSet(): WorkoutSet = session.exercises.single().sets.first()

    private companion object {
        const val EXERCISE = "exercise"
        const val FIRST_SET = "set-1"
        const val SECOND_SET = "set-2"
    }
}
