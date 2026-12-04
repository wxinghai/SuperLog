package com.xinghai.starlog.domain

/** Rest uses wall-clock deadlines and the earliest active pause as its frozen clock. */
object RestTimerEngine {
    private fun clock(session: WorkoutSession, now: Long): Long =
        listOfNotNull(session.pausedAt, session.restPausedAt).minOrNull() ?: now

    fun remainingMs(session: WorkoutSession, now: Long = System.currentTimeMillis()): Long {
        if (session.finishedAt != null) return 0
        val end = session.restEndsAt ?: return 0
        return (end - clock(session, now)).coerceAtLeast(0)
    }

    fun togglePause(session: WorkoutSession, now: Long = System.currentTimeMillis()): WorkoutSession {
        if (session.finishedAt != null || session.restEndsAt == null) return session
        val paused = session.restPausedAt
        if (paused == null) {
            if (remainingMs(session, now) == 0L) return session
            return session.copy(restPausedAt = session.pausedAt ?: now)
        }
        // While the workout is paused, its clock is also the rest-resume instant.
        val delta = ((session.pausedAt ?: now) - paused).coerceAtLeast(0)
        return session.copy(restEndsAt = session.restEndsAt + delta, restPausedAt = null)
    }

    fun extend(session: WorkoutSession, seconds: Int = 15, now: Long = System.currentTimeMillis()): WorkoutSession {
        if (session.finishedAt != null || session.restEndsAt == null || seconds <= 0) return session
        val end = maxOf(session.restEndsAt, clock(session, now)) + seconds * 1000L
        return session.copy(restEndsAt = end)
    }

    /** The latest completed set owns the single running rest timer. */
    fun activeRestExercise(session: WorkoutSession): WorkoutExercise? {
        if (session.restEndsAt == null || session.finishedAt != null) return null
        return session.exercises.mapNotNull { exercise ->
            exercise.sets.filter { it.completed }.mapNotNull { it.completedAt }.maxOrNull()
                ?.let { exercise to it }
        }.maxByOrNull { it.second }?.first
    }

    /** Change the full duration for this exercise, and only its currently running rest.
     * A 60s preference with 42s remaining becomes 70s / 52s after +10.
     * Paused clocks keep their anchors; elapsed timers are never restarted by this command.
     */
    fun adjustExerciseRest(
        session: WorkoutSession,
        exerciseId: String,
        deltaSeconds: Int,
        now: Long = System.currentTimeMillis(),
    ): WorkoutSession {
        if (session.finishedAt != null || deltaSeconds == 0) return session
        val exercise = session.exercises.find { it.id == exerciseId } ?: return session
        // Preserve imported/planned values up to the existing model limit; new controls use 10s minimum.
        val next = (exercise.restSeconds.toLong() + deltaSeconds).coerceIn(10L, 3600L).toInt()
        val delta = next - exercise.restSeconds
        if (delta == 0) return session
        var result = session.copy(exercises = session.exercises.map {
            if (it.id == exerciseId) it.copy(restSeconds = next) else it
        })
        if (activeRestExercise(session)?.id == exerciseId && remainingMs(session, now) > 0) {
            val remaining = remainingMs(session, now) + delta * 1000L
            result = if (remaining <= 0) skip(result)
                else result.copy(restEndsAt = clock(session, now) + remaining)
        }
        return result
    }

    fun adjustActiveRest(
        session: WorkoutSession,
        deltaSeconds: Int,
        now: Long = System.currentTimeMillis(),
    ): WorkoutSession {
        if (remainingMs(session, now) <= 0) return session
        val exercise = activeRestExercise(session) ?: return session
        return adjustExerciseRest(session, exercise.id, deltaSeconds, now)
    }

    fun skip(session: WorkoutSession): WorkoutSession = session.copy(restEndsAt = null, restPausedAt = null)

    /** Dismiss only the exact expired, unpaused rest captured by the in-app expiry action. */
    fun dismissExpiredRest(
        session: WorkoutSession,
        expectedSessionId: String,
        expectedDeadline: Long,
        now: Long = System.currentTimeMillis(),
    ): WorkoutSession {
        if (expectedDeadline <= 0L || session.id != expectedSessionId ||
            session.restEndsAt != expectedDeadline || session.finishedAt != null ||
            session.pausedAt != null || session.restPausedAt != null || now < expectedDeadline) return session
        return skip(session)
    }

    /** Idempotent so an editor can replay this operation over a newer repository snapshot. */
    fun setWorkoutPaused(session: WorkoutSession, paused: Boolean, now: Long = System.currentTimeMillis()): WorkoutSession {
        if (session.finishedAt != null || paused == (session.pausedAt != null)) return session
        if (paused) return session.copy(pausedAt = now, hasStarted = true)
        val started = session.pausedAt ?: return session
        val delta = (now - started).coerceAtLeast(0)
        // An independent pause already covers the entire overlap. Keep its original anchor.
        val end = if (session.restPausedAt != null) session.restEndsAt
            else session.restEndsAt?.takeIf { it > started }?.plus(delta)
        return session.copy(pausedAt = null, pausedDurationMs = session.pausedDurationMs + delta, hasStarted = true,
            restEndsAt = end, restPausedAt = session.restPausedAt.takeIf { end != null })
    }

    /**
     * Apply only changes since the editor's previous submission. The repository may have newer
     * timer state (or completed sets), so an untouched value in a full editor snapshot is not a write.
     * Callers without a baseline retain the ordered, single-writer full-snapshot behavior.
     */
    fun rebaseEditorUpdate(
        current: WorkoutSession,
        edited: WorkoutSession,
        baseline: WorkoutSession = current,
    ): WorkoutSession {
        if (current.id != edited.id || baseline.id != current.id || current.finishedAt != null) return current
        val exercises = mergeItems(current.exercises, baseline.exercises, edited.exercises, { it.id }) { live, before, after ->
            live.copy(
                exerciseId = changed(live.exerciseId, before.exerciseId, after.exerciseId),
                name = changed(live.name, before.name, after.name),
                trackingType = changed(live.trackingType, before.trackingType, after.trackingType),
                // Rest preferences are mutated through ordered commands, never editor snapshots.
                // A snapshot can contain a previously observed adjustment absent from its submission baseline.
                restSeconds = live.restSeconds,
                weightUnit = changed(live.weightUnit, before.weightUnit, after.weightUnit),
                sets = mergeItems(live.sets, before.sets, after.sets, { it.id }) { set, old, edit ->
                    // A completion is one atomic value. A newer concurrent completion wins a
                    // conflict; unrelated measurement changes can still be applied to that set.
                    val oldCompletion = old.completed to old.completedAt
                    val editedCompletion = edit.completed to edit.completedAt
                    val currentCompletion = set.completed to set.completedAt
                    val completion = if (editedCompletion == oldCompletion || currentCompletion != oldCompletion)
                        currentCompletion else editedCompletion
                    set.copy(
                        weightKg = changed(set.weightKg, old.weightKg, edit.weightKg),
                        reps = changed(set.reps, old.reps, edit.reps),
                        seconds = changed(set.seconds, old.seconds, edit.seconds),
                        rpe = changed(set.rpe, old.rpe, edit.rpe),
                        completed = completion.first, completedAt = completion.second,
                    )
                },
            )
        }
        val oldSets = current.exercises.flatMap { it.sets }.associateBy { it.id }
        val newSets = exercises.flatMap { it.sets }.associateBy { it.id }
        val latest = oldSets.values.filter { it.completed }.mapNotNull { it.completedAt }.maxOrNull()
        val newCompletion = newSets.values.any {
            it.completed && (oldSets[it.id]?.completed != true || oldSets[it.id]?.completedAt != it.completedAt) &&
                (latest == null || (it.completedAt ?: Long.MIN_VALUE) >= latest)
        }
        val removedOwner = latest != null && oldSets.values.any {
            it.completed && it.completedAt == latest &&
                (newSets[it.id]?.completed != true || newSets[it.id]?.completedAt != it.completedAt)
        }
        var timer = current
        if ((edited.pausedAt != null) != (baseline.pausedAt != null)) {
            val time = edited.pausedAt ?: (baseline.pausedAt!! +
                (edited.pausedDurationMs - baseline.pausedDurationMs).coerceAtLeast(0))
            timer = setWorkoutPaused(current, edited.pausedAt != null, time)
        }
        timer = when {
            newCompletion -> {
                val owner = exercises.flatMap { exercise -> exercise.sets.filter { set ->
                    set.completed && set.completedAt != null &&
                        (oldSets[set.id]?.completed != true || oldSets[set.id]?.completedAt != set.completedAt)
                }.map { exercise to it } }.maxByOrNull { it.second.completedAt!! }
                val deadline = owner?.let { (exercise, set) ->
                    if (exercise.restSeconds > 0) (timer.pausedAt ?: set.completedAt!!) + exercise.restSeconds * 1000L else null
                }
                timer.copy(restEndsAt = deadline, restPausedAt = null)
            }
            removedOwner -> skip(timer)
            else -> timer
        }
        return edited.copy(
            startedAt = changed(current.startedAt, baseline.startedAt, edited.startedAt),
            hasStarted = changed(current.hasStarted, baseline.hasStarted, edited.hasStarted),
            finishedAt = changed(current.finishedAt, baseline.finishedAt, edited.finishedAt),
            notes = changed(current.notes, baseline.notes, edited.notes), exercises = exercises,
            pausedAt = timer.pausedAt, pausedDurationMs = if (baseline.pausedAt == edited.pausedAt)
                changed(timer.pausedDurationMs, baseline.pausedDurationMs, edited.pausedDurationMs) else timer.pausedDurationMs,
            restEndsAt = timer.restEndsAt, restPausedAt = timer.restPausedAt,
        )
    }

    private fun <T> changed(current: T, baseline: T, edited: T): T = if (edited == baseline) current else edited

    /** Preserve concurrent additions/removals; replay only the editor's additions, removals and ordering. */
    private fun <T> mergeItems(
        current: List<T>, baseline: List<T>, edited: List<T>, id: (T) -> String,
        merge: (T, T, T) -> T,
    ): List<T> {
        val before = baseline.associateBy(id)
        val after = edited.associateBy(id)
        val removed = before.keys - after.keys
        val result = current.filterNot { id(it) in removed }.associateBy(id).toMutableMap()
        after.forEach { (key, value) ->
            val original = before[key]
            val live = result[key]
            if (original == null) {
                if (live == null) result[key] = value
            } else if (live != null) {
                result[key] = merge(live, original, value)
            }
        }
        val order = if (baseline.map(id) == edited.map(id)) current.map(id)
            else edited.map(id) + current.map(id).filterNot { it in after }
        return order.distinct().mapNotNull { result[it] }
    }
}
