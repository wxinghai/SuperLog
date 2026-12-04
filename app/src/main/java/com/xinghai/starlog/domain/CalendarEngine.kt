package com.xinghai.starlog.domain

import java.time.LocalDate

/** One dated plan becomes one record; retaining the target never creates a second calendar card. */
object CalendarEngine {
    fun savePlan(state: StoreSnapshot, plan: TrainingPlan): StoreSnapshot {
        require(LocalDate.parse(plan.scheduledDate).toString() == plan.scheduledDate) { "请选择有效日期" }
        require(plan.name.isNotBlank()) { "请输入训练名称" }
        require(state.activeWorkout?.planId != plan.id && (state.workouts + state.inactiveWorkouts).none { it.planId == plan.id }) {
            "训练已开始，原计划不再修改"
        }
        require(plan.exercises.map { it.id }.distinct().size == plan.exercises.size) { "动作条目重复" }
        require(plan.exercises.all { e ->
            e.sets in 1..30 && e.reps in 1..999 && e.seconds in 1..86400 &&
                e.restSeconds in 0..3600 && e.weightKg.isFinite() && e.weightKg in 0.0..2000.0 &&
                state.exercises.any { it.id == e.exerciseId }
        }) { "请检查动作和训练目标" }
        return state.copy(plans = state.plans.filterNot { it.id == plan.id } + plan.copy(updatedAt = System.currentTimeMillis()))
    }

    fun deletePlan(state: StoreSnapshot, id: String): StoreSnapshot {
        require(state.activeWorkout?.planId != id && (state.workouts + state.inactiveWorkouts).none { it.planId == id }) {
            "请在对应训练中处理进行中的训练或记录"
        }
        return state.copy(plans = state.plans.filterNot { it.id == id })
    }

    fun start(state: StoreSnapshot, planId: String, today: LocalDate = LocalDate.now(), now: Long = System.currentTimeMillis()): StoreSnapshot {
        if (state.activeWorkout?.planId == planId || state.inactiveWorkouts.any { it.planId == planId }) return state
        val plan = requireNotNull(state.plans.find { it.id == planId }) { "找不到这条训练计划" }
        require(state.workouts.none { it.planId == planId }) { "这次训练已经完成" }
        return prepare(state, WorkoutEngine.start(plan, state.exercises, now).copy(hasStarted = false))
    }

    fun startNew(
        state: StoreSnapshot,
        calendarDate: String,
        today: LocalDate = LocalDate.now(),
        now: Long = System.currentTimeMillis(),
        id: String = newId(),
    ): StoreSnapshot {
        val date = LocalDate.parse(calendarDate)
        return prepare(state, WorkoutSession(
                id = id,
                planId = null,
                name = "${date.monthValue}月${date.dayOfMonth}日训练",
                startedAt = now,
                pausedAt = null,
                calendarDate = calendarDate,
                exercises = emptyList(),
                hasStarted = false,
            ))
    }

    private fun prepare(state: StoreSnapshot, draft: WorkoutSession): StoreSnapshot =
        if (state.activeWorkout == null) state.copy(activeWorkout = draft)
        else state.copy(inactiveWorkouts = state.inactiveWorkouts + draft)

    /** Apply one editor operation to its own session. Only starting its clock transfers the running timer. */
    fun editSession(state: StoreSnapshot, id: String, now: Long = System.currentTimeMillis(),
                    edit: (StoreSnapshot) -> StoreSnapshot): StoreSnapshot {
        if (state.activeWorkout?.id == id) return edit(state)
        val selected = state.inactiveWorkouts.find { it.id == id } ?: return state
        val original = state.activeWorkout
        val result = edit(state.copy(activeWorkout = selected, inactiveWorkouts = state.inactiveWorkouts - selected))
        val edited = result.activeWorkout
        if (edited != null && edited.hasStarted && edited.pausedAt == null) {
            val previous = original?.let { if (it.hasStarted) RestTimerEngine.setWorkoutPaused(it, true, now) else it }
            return result.copy(inactiveWorkouts = result.inactiveWorkouts + listOfNotNull(previous))
        }
        return result.copy(activeWorkout = original, inactiveWorkouts = result.inactiveWorkouts + listOfNotNull(edited))
    }

    fun discardEmptyDraft(state: StoreSnapshot, workoutId: String): StoreSnapshot {
        val active = state.activeWorkout ?: return state
        if (active.id != workoutId || active.hasStarted || active.exercises.isNotEmpty() || active.notes.isNotBlank()) return state
        return state.copy(activeWorkout = null)
    }

    fun saveAndReturn(state: StoreSnapshot, session: WorkoutSession, now: Long = System.currentTimeMillis()): StoreSnapshot {
        val current = state.activeWorkout ?: return state
        if (current.id != session.id) return state
        val rebased = RestTimerEngine.rebaseEditorUpdate(current, session, current)
        val updated = checkNotNull(update(state, rebased).activeWorkout)
        if (!updated.hasStarted) {
            if (updated.exercises.isEmpty()) return state.copy(activeWorkout = null)
            val originalPlan = updated.planId?.let { id -> state.plans.find { it.id == id } }
            val plan = TrainingPlan(
                id = originalPlan?.id ?: newId(),
                name = updated.name.trim().ifBlank { "${updated.calendarDate} 训练" },
                notes = updated.notes,
                scheduledDate = updated.calendarDate,
                exercises = updated.exercises.map { exercise ->
                    val targets = exercise.sets.map { PlanSet(it.weightKg, it.reps, it.seconds, it.rpe) }
                    val first = targets.firstOrNull() ?: PlanSet(0.0, 10, 30)
                    PlanExercise(
                        id = exercise.id,
                        exerciseId = exercise.exerciseId,
                        sets = targets.size, reps = first.reps, weightKg = first.weightKg, seconds = first.seconds,
                        targets = targets.takeUnless { first.rpe == null && it.all { target -> target == first } }.orEmpty(),
                        weightUnit = exercise.weightUnit,
                        restSeconds = exercise.restSeconds.coerceIn(0, 3600),
                    )
                },
            )
            require(plan.exercises.all { slot -> state.exercises.any { it.id == slot.exerciseId } }) { "动作库中已找不到计划所需动作" }
            if (originalPlan != null && plan.copy(updatedAt = originalPlan.updatedAt) == originalPlan) return state.copy(activeWorkout = null)
            return state.copy(activeWorkout = null,
                plans = state.plans.filterNot { it.id == plan.id } + plan.copy(updatedAt = now))
        }
        val paused = RestTimerEngine.setWorkoutPaused(updated, true, now)
        return state.copy(activeWorkout = paused)
    }

    fun beginWorkout(state: StoreSnapshot, workoutId: String, now: Long = System.currentTimeMillis()): StoreSnapshot {
        val current = state.activeWorkout ?: return state
        if (current.id != workoutId || current.hasStarted) return state
        return storeEditedSession(state, current.copy(startedAt = now, pausedAt = null, pausedDurationMs = 0L,
            restEndsAt = null, restPausedAt = null, hasStarted = true))
    }

    fun resumeWorkout(state: StoreSnapshot, now: Long = System.currentTimeMillis()): StoreSnapshot {
        val active = state.activeWorkout ?: return state
        if (!active.hasStarted || active.pausedAt == null) return state
        return state.copy(activeWorkout = RestTimerEngine.setWorkoutPaused(active, false, now))
    }

    fun update(state: StoreSnapshot, session: WorkoutSession): StoreSnapshot {
        val current = state.activeWorkout ?: return state
        if (current.id != session.id) return state
        require(session.planId == current.planId && (!current.hasStarted || session.calendarDate == current.calendarDate) &&
            session.finishedAt == null) { "训练日期和关联计划不可在训练中更改" }
        val startedByCompletion = !current.hasStarted && session.exercises.any { exercise ->
            exercise.sets.any { set -> set.completed }
        }
        val updated = when {
            current.hasStarted && !session.hasStarted -> session.copy(
                startedAt = current.startedAt,
                pausedAt = current.pausedAt,
                pausedDurationMs = current.pausedDurationMs,
                hasStarted = true,
            )
            startedByCompletion -> {
            val firstCompletion = session.exercises.flatMap { it.sets }.filter { it.completed }
                .mapNotNull { it.completedAt }.minOrNull() ?: System.currentTimeMillis()
            session.copy(startedAt = firstCompletion, pausedAt = null, pausedDurationMs = 0L, hasStarted = true)
            }
            else -> session
        }
        return storeEditedSession(state, updated)
    }

    private fun storeEditedSession(state: StoreSnapshot, updated: WorkoutSession): StoreSnapshot {
        val plans = if (updated.hasStarted && state.activeWorkout?.hasStarted == false) state.plans.map {
            if (it.id == updated.planId && it.scheduledDate != updated.calendarDate)
                it.copy(scheduledDate = updated.calendarDate, updatedAt = System.currentTimeMillis()) else it
        } else state.plans
        return state.copy(activeWorkout = updated, plans = plans)
    }

    fun applyEditorUpdate(state: StoreSnapshot, edited: WorkoutSession, baseline: WorkoutSession,
                          now: Long = System.currentTimeMillis()): StoreSnapshot {
        val current = state.session(edited.id) ?: return state
        if (current.finishedAt != null) {
            val completed = current.exercises.flatMap { it.sets }.filter { it.completed }.map { it.id }.toSet()
            val newCompletion = edited.exercises.flatMap { it.sets }.any { it.completed && it.id !in completed }
            if (!newCompletion) return updateCompleted(state, edited.copy(restEndsAt = null, restPausedAt = null))
            val resumed = resumeCompleted(state, current.id, now)
            val running = checkNotNull(resumed.activeWorkout)
            return update(resumed, RestTimerEngine.rebaseEditorUpdate(running, edited, baseline).copy(finishedAt = null))
        }
        return editSession(state, current.id, now) {
            update(it, RestTimerEngine.rebaseEditorUpdate(current, edited, baseline).copy(finishedAt = null))
        }
    }

    fun finish(state: StoreSnapshot, now: Long = System.currentTimeMillis()): StoreSnapshot {
        val current = state.activeWorkout ?: return state
        return state.copy(activeWorkout = null, workouts = state.workouts + WorkoutEngine.finish(current, now))
    }

    fun updateCompleted(state: StoreSnapshot, session: WorkoutSession): StoreSnapshot {
        val existing = state.workouts.find { it.id == session.id } ?: return state
        require(existing.finishedAt != null && session.finishedAt != null) { "只能更新已完成的训练记录" }
        require(session.planId == existing.planId && session.calendarDate == existing.calendarDate) { "训练归属日期和关联计划不可更改" }
        val cleaned = session.copy(pausedAt = null, restPausedAt = null)
        return state.copy(workouts = state.workouts.map { if (it.id == cleaned.id) cleaned else it })
    }

    fun resumeCompleted(state: StoreSnapshot, workoutId: String, now: Long = System.currentTimeMillis()): StoreSnapshot {
        val target = state.workouts.find { it.id == workoutId } ?: return state
        val finishedAt = target.finishedAt ?: return state
        val gap = (now - finishedAt).coerceAtLeast(0L)
        val resumed = target.copy(
            finishedAt = null,
            pausedAt = null,
            pausedDurationMs = target.pausedDurationMs + gap,
        )
        return state.copy(
            activeWorkout = resumed,
            inactiveWorkouts = state.inactiveWorkouts + listOfNotNull(state.activeWorkout?.let {
                if (it.hasStarted) RestTimerEngine.setWorkoutPaused(it, true, now) else it
            }),
            workouts = state.workouts.filterNot { it.id == workoutId },
        )
    }

    fun deleteRecord(state: StoreSnapshot, id: String): StoreSnapshot =
        state.copy(workouts = state.workouts.filterNot { it.id == id })
}
