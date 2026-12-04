package com.xinghai.starlog.domain

import java.time.Instant
import java.time.ZoneId

/** Domain calculations are Android-free and work on actual completed sets only. */
object WorkoutEngine {
    fun rememberedRestSeconds(workouts: List<WorkoutSession>): Map<String, Int> = buildMap {
        workouts.filter { it.finishedAt != null }
            .sortedByDescending { it.finishedAt ?: it.startedAt }
            .forEach { workout ->
                workout.exercises.forEach { exercise ->
                    if (!containsKey(exercise.exerciseId)) {
                        put(exercise.exerciseId, exercise.restSeconds.coerceIn(10, 3600))
                    }
                }
            }
    }

    fun start(
        plan: TrainingPlan?,
        exercises: List<Exercise>,
        now: Long = System.currentTimeMillis(),
    ): WorkoutSession {
        val index = exercises.associateBy { it.id }
        return WorkoutSession(
            planId = plan?.id,
            name = plan?.name ?: "自由训练",
            startedAt = now,
            calendarDate = plan?.scheduledDate ?: Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate().toString(),
            notes = plan?.notes.orEmpty(),
            exercises = plan?.exercises.orEmpty().map { slot ->
                val exercise = requireNotNull(index[slot.exerciseId]) { "计划中的动作不存在，请重新选择" }
                WorkoutExercise(
                    id = slot.id,
                    exerciseId = exercise.id, name = exercise.name, trackingType = exercise.trackingType,
                    restSeconds = slot.restSeconds, weightUnit = slot.weightUnit,
                    sets = slot.setTargets().map { WorkoutSet(weightKg = it.weightKg, reps = it.reps, seconds = it.seconds, rpe = it.rpe) },
                )
            },
        )
    }

    fun finish(session: WorkoutSession, now: Long = System.currentTimeMillis()): WorkoutSession {
        if (session.exercises.isEmpty()) require(session.hasStarted) { "请先开始训练再保存" }
        else require(session.exercises.any { ex -> ex.sets.any { it.completed } }) { "请至少完成一组再保存" }
        return session.copy(
            finishedAt = session.pausedAt ?: now,
            pausedAt = null,
            restEndsAt = null,
            restPausedAt = null,
        )
    }

    fun elapsedMs(session: WorkoutSession, now: Long = System.currentTimeMillis()): Long =
        if (!session.hasStarted) 0L else
            ((session.finishedAt ?: session.pausedAt ?: now) - session.startedAt - session.pausedDurationMs).coerceAtLeast(0)

    fun volumeKg(session: WorkoutSession): Double = session.exercises
        .filter { it.trackingType == TrackingType.REPS }
        .sumOf { it.sets.filter { set -> set.completed }.sumOf { set -> set.weightKg * set.reps } }

    fun completedSets(session: WorkoutSession): Int = session.exercises.sumOf { e -> e.sets.count { it.completed } }
}
