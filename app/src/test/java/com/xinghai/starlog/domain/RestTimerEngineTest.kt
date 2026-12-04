package com.xinghai.starlog.domain

import org.junit.Assert.*
import org.junit.Test

class RestTimerEngineTest {
    private fun session() = WorkoutSession(id = "active", name = "Workout", startedAt = 1_000,
        restEndsAt = 61_000, exercises = listOf(WorkoutExercise(id = "ex", exerciseId = "squat", name = "Squat",
            sets = listOf(WorkoutSet(id = "first", completed = true, completedAt = 1_000),
                WorkoutSet(id = "second")))))

    @Test fun independentPauseFreezesOnlyRestAndResumeShiftsDeadlineOnce() {
        val paused = RestTimerEngine.togglePause(session(), 11_000)
        assertEquals(11_000L, paused.restPausedAt)
        assertNull(paused.pausedAt)
        assertEquals(50_000L, RestTimerEngine.remainingMs(paused, 31_000))
        assertEquals(30_000L, WorkoutEngine.elapsedMs(paused, 31_000))
        val resumed = RestTimerEngine.togglePause(paused, 31_000)
        assertNull(resumed.restPausedAt)
        assertEquals(81_000L, resumed.restEndsAt)
        assertEquals(40_000L, RestTimerEngine.remainingMs(resumed, 41_000))
        assertEquals(0L, resumed.pausedDurationMs)
    }

    @Test fun overallPauseFreezesAndResumesRunningRest() {
        val paused = RestTimerEngine.setWorkoutPaused(session(), true, 11_000)
        assertEquals(50_000L, RestTimerEngine.remainingMs(paused, 31_000))
        val resumed = RestTimerEngine.setWorkoutPaused(paused, false, 31_000)
        assertEquals(81_000L, resumed.restEndsAt)
        assertEquals(20_000L, resumed.pausedDurationMs)
        assertEquals(10_000L, WorkoutEngine.elapsedMs(resumed, 31_000))
        assertEquals(resumed, RestTimerEngine.setWorkoutPaused(resumed, false, 41_000))
    }

    @Test fun independentPauseSurvivesOverallResumeWithoutDoubleShift() {
        val independent = RestTimerEngine.togglePause(session(), 11_000)
        val both = RestTimerEngine.setWorkoutPaused(independent, true, 21_000)
        val workoutResumed = RestTimerEngine.setWorkoutPaused(both, false, 41_000)
        assertEquals(11_000L, workoutResumed.restPausedAt)
        assertEquals(61_000L, workoutResumed.restEndsAt)
        assertEquals(50_000L, RestTimerEngine.remainingMs(workoutResumed, 51_000))
        val restResumed = RestTimerEngine.togglePause(workoutResumed, 51_000)
        assertEquals(101_000L, restResumed.restEndsAt)
        assertEquals(50_000L, RestTimerEngine.remainingMs(restResumed, 51_000))
    }

    @Test fun independentPauseDuringOverallPauseUsesAlreadyFrozenClock() {
        val overall = RestTimerEngine.setWorkoutPaused(session(), true, 11_000)
        val both = RestTimerEngine.togglePause(overall, 21_000)
        assertEquals(11_000L, both.restPausedAt)
        val overallResumed = RestTimerEngine.setWorkoutPaused(both, false, 31_000)
        assertEquals(50_000L, RestTimerEngine.remainingMs(overallResumed, 41_000))
        val resumed = RestTimerEngine.togglePause(overallResumed, 41_000)
        assertEquals(91_000L, resumed.restEndsAt)
    }

    @Test fun independentResumeDuringOverallPauseAccountsForEachIntervalOnce() {
        val independent = RestTimerEngine.togglePause(session(), 11_000)
        val both = RestTimerEngine.setWorkoutPaused(independent, true, 21_000)
        val restResumed = RestTimerEngine.togglePause(both, 31_000)
        assertNull(restResumed.restPausedAt)
        assertEquals(71_000L, restResumed.restEndsAt)
        assertEquals(50_000L, RestTimerEngine.remainingMs(restResumed, 41_000))
        val resumed = RestTimerEngine.setWorkoutPaused(restResumed, false, 51_000)
        assertEquals(101_000L, resumed.restEndsAt)
        assertEquals(50_000L, RestTimerEngine.remainingMs(resumed, 51_000))
    }

    @Test fun togglingIndependentPauseEntirelyInsideOverallPauseAddsNoExtraTime() {
        val overall = RestTimerEngine.setWorkoutPaused(session(), true, 11_000)
        val both = RestTimerEngine.togglePause(overall, 21_000)
        val restResumed = RestTimerEngine.togglePause(both, 31_000)
        assertEquals(overall, restResumed)
        val resumed = RestTimerEngine.setWorkoutPaused(restResumed, false, 41_000)
        assertEquals(91_000L, resumed.restEndsAt)
    }

    @Test fun extendUsesFrozenClockAndPreservesBothPauseStates() {
        val both = RestTimerEngine.setWorkoutPaused(RestTimerEngine.togglePause(session(), 11_000), true, 21_000)
        val extended = RestTimerEngine.extend(both, now = 81_000)
        assertEquals(76_000L, extended.restEndsAt)
        assertEquals(both.restPausedAt, extended.restPausedAt)
        assertEquals(both.pausedAt, extended.pausedAt)
        assertEquals(65_000L, RestTimerEngine.remainingMs(extended, 81_000))
        val resumed = RestTimerEngine.setWorkoutPaused(extended, false, 91_000)
        assertEquals(65_000L, RestTimerEngine.remainingMs(RestTimerEngine.togglePause(resumed, 101_000), 101_000))
    }

    @Test fun extendRunningAndExpiredTimersGivesFullAdditionalTime() {
        assertEquals(76_000L, RestTimerEngine.extend(session(), now = 11_000).restEndsAt)
        assertEquals(15_000L, RestTimerEngine.remainingMs(RestTimerEngine.extend(session(), now = 91_000), 91_000))
        assertEquals(session(), RestTimerEngine.extend(session(), seconds = 0))
        assertEquals(session(), RestTimerEngine.extend(session(), seconds = -15))
    }

    @Test fun expiredOrAbsentRestCannotBePausedAndSkipClearsBothFields() {
        assertEquals(session(), RestTimerEngine.togglePause(session(), 61_000))
        val paused = RestTimerEngine.setWorkoutPaused(RestTimerEngine.togglePause(session(), 11_000), true, 21_000)
        val skipped = RestTimerEngine.skip(paused)
        assertNull(skipped.restEndsAt)
        assertNull(skipped.restPausedAt)
        assertEquals(paused.pausedAt, skipped.pausedAt)
        assertEquals(0L, RestTimerEngine.remainingMs(skipped))
        assertEquals(skipped, RestTimerEngine.togglePause(skipped))
        assertEquals(skipped, RestTimerEngine.extend(skipped))
        assertEquals(skipped, RestTimerEngine.skip(skipped))
    }

    @Test fun overallResumeDoesNotReviveAlreadyExpiredRest() {
        val paused = RestTimerEngine.setWorkoutPaused(session(), true, 71_000)
        val resumed = RestTimerEngine.setWorkoutPaused(paused, false, 91_000)
        assertNull(resumed.restEndsAt)
        assertNull(resumed.restPausedAt)
    }

    @Test fun staleEditorDraftPreservesIndependentPauseExtensionAndSkip() {
        val draft = session().copy(notes = "Typed while timer changed")
        val paused = RestTimerEngine.togglePause(session(), 11_000)
        val extended = RestTimerEngine.extend(paused, now = 21_000)
        for (current in listOf(paused, extended, RestTimerEngine.skip(extended))) {
            assertEquals(current.copy(notes = draft.notes), RestTimerEngine.rebaseEditorUpdate(current, draft))
        }
    }

    @Test fun editorOverallResumeKeepsConcurrentIndependentPause() {
        val initial = RestTimerEngine.setWorkoutPaused(session(), true, 11_000)
        val draft = RestTimerEngine.setWorkoutPaused(initial, false, 31_000).copy(notes = "draft")
        val current = RestTimerEngine.togglePause(initial, 21_000)
        val merged = RestTimerEngine.rebaseEditorUpdate(current, draft)
        assertNull(merged.pausedAt)
        assertEquals(11_000L, merged.restPausedAt)
        assertEquals(61_000L, merged.restEndsAt)
        assertEquals(50_000L, RestTimerEngine.remainingMs(merged, 41_000))
    }

    @Test fun completingAnotherSetResetsPauseAndRemovingRestOwnerClearsIt() {
        val current = RestTimerEngine.togglePause(session(), 11_000)
        val exercise = current.exercises.single()
        val completed = exercise.copy(sets = exercise.sets.map {
            if (it.id == "second") it.copy(completed = true, completedAt = 21_000) else it
        })
        val merged = RestTimerEngine.rebaseEditorUpdate(current,
            current.copy(exercises = listOf(completed), restEndsAt = 111_000))
        assertNull(merged.restPausedAt)
        assertEquals(111_000L, merged.restEndsAt)
        val removed = RestTimerEngine.rebaseEditorUpdate(current,
            current.copy(exercises = listOf(exercise.copy(sets = exercise.sets.drop(1)))))
        assertNull(removed.restEndsAt)
        assertNull(removed.restPausedAt)
        val unrelatedRemoval = current.copy(exercises = listOf(exercise.copy(sets = exercise.sets.take(1))))
        assertEquals(unrelatedRemoval, RestTimerEngine.rebaseEditorUpdate(current, unrelatedRemoval))
    }

    private fun complete(session: WorkoutSession, setId: String, now: Long): WorkoutSession = session.copy(
        exercises = session.exercises.map { exercise -> exercise.copy(sets = exercise.sets.map {
            if (it.id == setId) it.copy(completed = true, completedAt = now) else it
        }) }, restEndsAt = now + 90_000, restPausedAt = null,
    )

    @Test fun twoRapidCompletionsKeepBothSetsAcrossInterleavedRestCommands() {
        val initial = session().copy(restEndsAt = null, exercises = session().exercises.map { exercise ->
            exercise.copy(sets = exercise.sets.map { it.copy(completed = false, completedAt = null) })
        })
        // Both cumulative submissions are captured before the first repository acknowledgement.
        val firstSubmission = complete(initial, "first", 11_000)
        val secondSubmission = complete(firstSubmission, "second", 21_000)
        val firstSaved = RestTimerEngine.rebaseEditorUpdate(initial, firstSubmission, initial)
        val externallyPaused = RestTimerEngine.togglePause(firstSaved, 15_000)
        val externallyExtended = RestTimerEngine.extend(externallyPaused, now = 17_000)
        val secondSaved = RestTimerEngine.rebaseEditorUpdate(externallyExtended, secondSubmission, firstSubmission)
        assertEquals(listOf(11_000L, 21_000L), secondSaved.exercises.single().sets.map { it.completedAt })
        assertTrue(secondSaved.exercises.single().sets.all { it.completed })
        assertEquals(111_000L, secondSaved.restEndsAt)
        assertNull(secondSaved.restPausedAt)
        // Replaying the first completion after the second ack must not undo the newer set or timer.
        val replayed = RestTimerEngine.rebaseEditorUpdate(secondSaved, firstSubmission, initial)
        assertEquals(secondSaved, replayed)
        val pausedAfterSecond = RestTimerEngine.togglePause(secondSaved, 31_000)
        assertEquals(pausedAfterSecond,
            RestTimerEngine.rebaseEditorUpdate(pausedAfterSecond, secondSubmission, firstSubmission))
    }

    @Test fun staleCompletionTimestampCannotReplaceConcurrentRecompletion() {
        val baseline = session()
        val current = RestTimerEngine.togglePause(complete(baseline, "first", 31_000), 41_000)
        val edited = complete(baseline, "first", 21_000).copy(notes = "keep this draft")
        val merged = RestTimerEngine.rebaseEditorUpdate(current, edited, baseline)
        assertEquals(current.copy(notes = edited.notes), merged)
        val untouchedOldCompletion = baseline.copy(notes = "another draft")
        assertEquals(current.copy(notes = untouchedOldCompletion.notes),
            RestTimerEngine.rebaseEditorUpdate(current, untouchedOldCompletion, baseline))
    }

    @Test fun newerCompletionOnAnotherSetSurvivesAnOlderQueuedCompletion() {
        val baseline = session()
        val current = complete(baseline, "second", 41_000)
        val older = complete(baseline, "first", 21_000)
        val merged = RestTimerEngine.rebaseEditorUpdate(current, older, baseline)
        assertEquals(listOf(21_000L, 41_000L), merged.exercises.single().sets.map { it.completedAt })
        assertEquals(current.restEndsAt, merged.restEndsAt)
    }

    @Test fun rapidUndoAndRecompletionApplyAgainstEachPreviousSubmission() {
        val initial = session()
        val undo = initial.copy(restEndsAt = null, exercises = initial.exercises.map { exercise ->
            exercise.copy(sets = exercise.sets.map { it.copy(completed = false, completedAt = null) })
        })
        val completedAgain = complete(undo, "first", 21_000)
        val undone = RestTimerEngine.rebaseEditorUpdate(initial, undo, initial)
        assertNull(undone.restEndsAt)
        assertFalse(undone.exercises.single().sets.first().completed)
        val saved = RestTimerEngine.rebaseEditorUpdate(undone, completedAgain, undo)
        assertEquals(completedAgain, saved)
    }

    @Test fun readRebaseDoesNotRestartRestAfterACompletionWasAlreadySaved() {
        val baseline = session()
        val submission = complete(baseline, "second", 21_000)
        val saved = RestTimerEngine.rebaseEditorUpdate(baseline, submission, baseline)
        val extended = RestTimerEngine.extend(RestTimerEngine.togglePause(saved, 31_000), now = 41_000)
        // WorkoutEditor's guarded patch may contain the original deadline when replayed.
        val replayedPatch = complete(extended, "second", 21_000)
        assertEquals(extended, RestTimerEngine.rebaseEditorUpdate(extended, replayedPatch, baseline))
    }

    @Test fun replayingAnOldRemovalDoesNotClearRestOwnedByANewerSet() {
        val baseline = session()
        val current = RestTimerEngine.togglePause(complete(baseline, "second", 21_000), 31_000)
        // The editor originally captured first as the rest owner and its replay calls skip.
        val replayedRemoval = RestTimerEngine.skip(current.copy(exercises = current.exercises.map {
            it.copy(sets = it.sets.filterNot { set -> set.id == "first" })
        }))
        val merged = RestTimerEngine.rebaseEditorUpdate(current, replayedRemoval, baseline)
        assertEquals(listOf("second"), merged.exercises.single().sets.map { it.id })
        assertEquals(21_000L, merged.exercises.single().sets.single().completedAt)
        assertEquals(current.restEndsAt, merged.restEndsAt)
        assertEquals(current.restPausedAt, merged.restPausedAt)
    }

    @Test fun replayingAnOldUndoCannotUndoANewerRecompletion() {
        val baseline = session()
        val current = complete(baseline, "first", 31_000)
        val oldUndo = baseline.copy(restEndsAt = null, exercises = baseline.exercises.map { exercise ->
            exercise.copy(sets = exercise.sets.map {
                if (it.id == "first") it.copy(completed = false, completedAt = null) else it
            })
        })
        assertEquals(current, RestTimerEngine.rebaseEditorUpdate(current, oldUndo, baseline))
    }

    @Test fun mergingMeasurementsAndOrderingPreservesConcurrentSetValues() {
        val baseline = session()
        val exercise = baseline.exercises.single()
        val current = baseline.copy(exercises = listOf(exercise.copy(sets = exercise.sets.map {
            if (it.id == "first") it.copy(weightKg = 25.0) else it
        })))
        val edited = baseline.copy(exercises = listOf(exercise.copy(sets = exercise.sets.reversed().map {
            if (it.id == "second") it.copy(reps = 12) else it
        })))
        val merged = RestTimerEngine.rebaseEditorUpdate(current, edited, baseline)
        assertEquals(listOf("second", "first"), merged.exercises.single().sets.map { it.id })
        assertEquals(12, merged.exercises.single().sets.first().reps)
        assertEquals(25.0, merged.exercises.single().sets.last().weightKg, 0.0)
    }

    @Test fun t10T20T30T40OverlapAddsThirtySecondsExactly() {
        val initial = session().copy(restEndsAt = 60_000)
        val restPaused = RestTimerEngine.togglePause(initial, 10_000)
        val bothPaused = RestTimerEngine.setWorkoutPaused(restPaused, true, 20_000)
        val restResumed = RestTimerEngine.togglePause(bothPaused, 30_000)
        assertEquals(70_000L, restResumed.restEndsAt)
        assertEquals(50_000L, RestTimerEngine.remainingMs(restResumed, 30_000))
        val allResumed = RestTimerEngine.setWorkoutPaused(restResumed, false, 40_000)
        assertEquals(90_000L, allResumed.restEndsAt)
        assertEquals(50_000L, RestTimerEngine.remainingMs(allResumed, 40_000))
        assertEquals(20_000L, allResumed.pausedDurationMs)
        assertNull(allResumed.restPausedAt)
        assertNull(allResumed.pausedAt)
    }

    @Test fun wrongSessionAndFinishedSessionCannotBeChangedByRestControls() {
        assertEquals(session(), RestTimerEngine.rebaseEditorUpdate(session(), session().copy(id = "different")))
        val finished = session().copy(finishedAt = 51_000)
        assertEquals(0L, RestTimerEngine.remainingMs(finished, 21_000))
        assertEquals(finished, RestTimerEngine.togglePause(finished, 21_000))
        assertEquals(finished, RestTimerEngine.extend(finished, now = 21_000))
    }

    private fun twoExerciseSession(): WorkoutSession {
        val first = session().exercises.single().copy(restSeconds = 60)
        return session().copy(exercises = listOf(first,
            WorkoutExercise(id = "other", exerciseId = "raise", name = "Raise", restSeconds = 90,
                sets = listOf(WorkoutSet(id = "other-first"), WorkoutSet(id = "other-second")))))
    }

    @Test fun adjustmentUpdatesFullPreferenceAndRemainingIndependently() {
        val result = RestTimerEngine.adjustActiveRest(twoExerciseSession(), 10, 19_000)
        assertEquals(70, result.exercises.first().restSeconds)
        assertEquals(52_000L, RestTimerEngine.remainingMs(result, 19_000))
        assertEquals(90, result.exercises.last().restSeconds)
        val reduced = RestTimerEngine.adjustActiveRest(result, -10, 19_000)
        assertEquals(twoExerciseSession(), reduced)
    }

    @Test fun changingAnotherExerciseDoesNotTouchActiveDeadlineOrPause() {
        val initial = RestTimerEngine.togglePause(twoExerciseSession(), 19_000)
        val result = RestTimerEngine.adjustExerciseRest(initial, "other", 10, 41_000)
        assertEquals(100, result.exercises.last().restSeconds)
        assertEquals(60, result.exercises.first().restSeconds)
        assertEquals(initial.restEndsAt, result.restEndsAt)
        assertEquals(initial.restPausedAt, result.restPausedAt)
        assertEquals(42_000L, RestTimerEngine.remainingMs(result, 41_000))
    }

    @Test fun pausedAdjustmentKeepsClockAndFullDurationAfterResume() {
        val initial = RestTimerEngine.togglePause(twoExerciseSession(), 19_000)
        val result = RestTimerEngine.adjustActiveRest(initial, 10, 51_000)
        assertEquals(initial.restPausedAt, result.restPausedAt)
        assertEquals(70, result.exercises.first().restSeconds)
        assertEquals(52_000L, RestTimerEngine.remainingMs(result, 51_000))
        val resumed = RestTimerEngine.togglePause(result, 51_000)
        assertEquals(52_000L, RestTimerEngine.remainingMs(resumed, 51_000))
    }

    @Test fun reducingPastRemainingEndsRestButKeepsNextSetPreference() {
        val result = RestTimerEngine.adjustActiveRest(twoExerciseSession(), -10, 56_000)
        assertNull(result.restEndsAt)
        assertNull(result.restPausedAt)
        assertEquals(50, result.exercises.first().restSeconds)
        assertEquals(90, result.exercises.last().restSeconds)
    }

    @Test fun adjustmentCannotReviveExpiredRestAndHonorsBounds() {
        val initial = twoExerciseSession()
        assertEquals(initial, RestTimerEngine.adjustActiveRest(initial, 10, 61_001))
        val expired = RestTimerEngine.adjustExerciseRest(initial, "ex", 10, 61_001)
        assertEquals(70, expired.exercises.first().restSeconds)
        assertEquals(0L, RestTimerEngine.remainingMs(expired, 61_001))
        val lower = RestTimerEngine.adjustExerciseRest(initial, "ex", -500, 19_000)
        assertEquals(10, lower.exercises.first().restSeconds)
        val upper = RestTimerEngine.adjustExerciseRest(initial, "ex", Int.MAX_VALUE, 19_000)
        assertEquals(3600, upper.exercises.first().restSeconds)
        assertEquals(initial, RestTimerEngine.adjustExerciseRest(initial, "missing", 10, 19_000))
        val finished = initial.copy(finishedAt = 20_000)
        assertEquals(finished, RestTimerEngine.adjustActiveRest(finished, 10, 19_000))
    }

    @Test fun staleCompletionStartsUsingLatestExercisePreference() {
        val initial = twoExerciseSession()
        val updated = RestTimerEngine.adjustActiveRest(initial, 10, 19_000)
        val draft = complete(initial, "second", 25_000)
        val merged = RestTimerEngine.rebaseEditorUpdate(updated, draft, initial)
        assertEquals(70, merged.exercises.first().restSeconds)
        assertEquals(95_000L, merged.restEndsAt)
        assertEquals(90, merged.exercises.last().restSeconds)
    }

    @Test fun staleUnrelatedEditPreservesAdjustedPreferenceAndClock() {
        val initial = twoExerciseSession()
        val updated = RestTimerEngine.adjustActiveRest(initial, 10, 19_000)
        val merged = RestTimerEngine.rebaseEditorUpdate(updated, initial.copy(notes = "hello"), initial)
        assertEquals(updated.copy(notes = "hello"), merged)
    }

    @Test fun activeRestFollowsNewCompletionWithoutSharingPreferences() {
        val initial = RestTimerEngine.adjustActiveRest(twoExerciseSession(), 10, 19_000)
        val edited = complete(initial, "other-first", 25_000)
        val next = RestTimerEngine.rebaseEditorUpdate(initial, edited, initial)
        assertEquals("other", RestTimerEngine.activeRestExercise(next)?.id)
        val adjusted = RestTimerEngine.adjustActiveRest(next, -10, 26_000)
        assertEquals(70, adjusted.exercises.first().restSeconds)
        assertEquals(80, adjusted.exercises.last().restSeconds)
        assertEquals(105_000L, adjusted.restEndsAt)
    }

    @Test fun previouslyObservedPreferenceCannotOverwriteLaterCommandDuringEditorRebase() {
        val baseline = twoExerciseSession()
        val observed = RestTimerEngine.adjustActiveRest(baseline, 10, 19_000)
        val newer = RestTimerEngine.adjustActiveRest(observed, 10, 20_000)
        val draft = observed.copy(notes = "typed after observing first adjustment")
        val merged = RestTimerEngine.rebaseEditorUpdate(newer, draft, baseline)
        assertEquals(80, merged.exercises.first().restSeconds)
        assertEquals(newer.restEndsAt, merged.restEndsAt)
        assertEquals(draft.notes, merged.notes)
    }

    @Test fun expiredDismissalRequiresExactCurrentSessionDeadlineAndUnpausedState() {
        val expired = session().copy(restEndsAt = 21_000)
        val cleared = RestTimerEngine.dismissExpiredRest(expired, "active", 21_000, 21_000)
        assertNull(cleared.restEndsAt)
        assertNull(cleared.restPausedAt)
        assertEquals(expired, RestTimerEngine.dismissExpiredRest(expired, "new", 21_000, 21_000))
        assertEquals(expired, RestTimerEngine.dismissExpiredRest(expired, "active", 22_000, 21_000))
        assertEquals(expired, RestTimerEngine.dismissExpiredRest(expired, "active", 21_000, 20_999))
        val extended = expired.copy(restEndsAt = 31_000)
        assertEquals(extended, RestTimerEngine.dismissExpiredRest(extended, "active", 21_000, 31_000))
        val paused = expired.copy(pausedAt = 20_000)
        assertEquals(paused, RestTimerEngine.dismissExpiredRest(paused, "active", 21_000, 21_000))
        val restPaused = expired.copy(restPausedAt = 20_000)
        assertEquals(restPaused, RestTimerEngine.dismissExpiredRest(restPaused, "active", 21_000, 21_000))
        val finished = expired.copy(finishedAt = 21_000)
        assertEquals(finished, RestTimerEngine.dismissExpiredRest(finished, "active", 21_000, 21_000))
    }
}
