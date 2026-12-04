package com.xinghai.starlog.domain

/** Catalog deletion removes the reusable definition while preserving completed workout snapshots. */
object ExerciseLibraryEngine {
    fun add(state: StoreSnapshot, exercise: Exercise): StoreSnapshot {
        require(state.exercises.none { it.id == exercise.id }) { "此动作已存在" }
        validateName(state, exercise)
        return state.copy(exercises = state.exercises + exercise.copy(custom = true))
    }

    fun update(state: StoreSnapshot, exercise: Exercise): StoreSnapshot {
        val original = state.exercises.find { it.id == exercise.id } ?: error("找不到要修改的动作")
        if (original.name != exercise.name) validateName(state, exercise)
        val updated = exercise.copy(custom = original.custom, imageUri = original.imageUri)
        return state.copy(exercises = state.exercises.map { if (it.id == updated.id) updated else it })
    }

    private fun validateName(state: StoreSnapshot, exercise: Exercise) {
        require(exercise.name.isNotBlank()) { "请输入动作名称" }
        require(state.exercises.none { it.id != exercise.id && it.name.trim().equals(exercise.name.trim(), ignoreCase = true) }) {
            "已有同名动作「${exercise.name}」"
        }
    }

    fun delete(state: StoreSnapshot, exerciseId: String): StoreSnapshot {
        val exercise = state.exercises.firstOrNull { it.id == exerciseId } ?: return state
        val plansUsing = state.plans.filter { plan -> plan.exercises.any { it.exerciseId == exerciseId } }
        require(plansUsing.isEmpty()) {
            "「${exercise.name}」仍被训练计划使用，请先从${plansUsing.joinToString("、") { it.name }}中移除后再删除。"
        }
        require((state.inactiveWorkouts + listOfNotNull(state.activeWorkout)).none { w -> w.exercises.any { it.exerciseId == exerciseId } }) {
            "「${exercise.name}」正在本次训练中使用，请结束训练后再删除。"
        }
        require(state.pendingPlanChanges.none { change ->
            change.plan.exercises.any { it.exerciseId == exerciseId } ||
                change.previousPlan?.exercises?.any { it.exerciseId == exerciseId } == true
        }) { "「${exercise.name}」仍被待确认的计划变更引用，请先处理该计划变更。" }
        return state.copy(exercises = state.exercises.filterNot { it.id == exerciseId })
    }

    fun enqueueChange(state: StoreSnapshot, change: PendingExerciseChange): StoreSnapshot {
        require(state.pendingExerciseChanges.none {
            it.exercise.id == change.exercise.id ||
                (it.kind != ExerciseChangeKind.DELETE && change.kind != ExerciseChangeKind.DELETE &&
                    it.exercise.name.trim().equals(change.exercise.name.trim(), ignoreCase = true))
        }) { "「${change.exercise.name}」已有相关变更待确认" }
        // Check the preview against the same rules used when it is committed.
        applyChange(state, change)
        return state.copy(pendingExerciseChanges = state.pendingExerciseChanges + change)
    }

    fun applyChange(state: StoreSnapshot, change: PendingExerciseChange): StoreSnapshot {
        val latest = state.exercises.find { it.id == change.exercise.id }
        require(latest == change.previousExercise) { "动作在预览后已变更，请取消并重新发起操作" }
        return when (change.kind) {
            ExerciseChangeKind.CREATE -> add(state, change.exercise)
            ExerciseChangeKind.UPDATE -> update(state, change.exercise)
            ExerciseChangeKind.DELETE -> delete(state, change.exercise.id)
        }
    }
}
