package com.xinghai.starlog.ui.workout

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import com.xinghai.starlog.domain.RestTimerEngine
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.domain.WorkoutExercise
import com.xinghai.starlog.domain.WorkoutSession
import com.xinghai.starlog.domain.WorkoutSet
import com.xinghai.starlog.domain.TrackingType
import com.xinghai.starlog.domain.WeightUnit
import com.xinghai.starlog.domain.storedWeightKgRange
import com.xinghai.starlog.domain.storedRepRange
import com.xinghai.starlog.domain.storedSecondsRange
import java.util.Locale
import kotlin.math.round

/** Serializes UI edits before the parent has had a chance to acknowledge an update. */
internal class WorkoutEditor(
    initial: WorkoutSession,
    val drafts: SnapshotStateMap<String, String>,
    private val onUpdate: (WorkoutSession, WorkoutSession) -> Unit,
) {
    var session by mutableStateOf(initial)
        private set
    val errors = mutableStateMapOf<String, String>()
    private var received = initial
    private data class Pending(
        val baseline: WorkoutSession,
        val value: WorkoutSession,
        val apply: (WorkoutSession) -> WorkoutSession,
    )
    private val pending = mutableListOf<Pending>()

    fun receive(incoming: WorkoutSession) {
        if (incoming == received) return
        received = incoming
        val acknowledged = pending.indexOfLast {
            it.value.copy(restEndsAt = incoming.restEndsAt, restPausedAt = incoming.restPausedAt) == incoming
        }
        if (acknowledged >= 0) pending.subList(0, acknowledged + 1).clear()
        // Rebase unacknowledged, idempotent patches onto external changes (e.g. rest expiry).
        session = pending.fold(incoming) { value, edit ->
            // Keep operation-specific guards (e.g. replacement cannot erase a completed set),
            // then merge its delta so replay cannot restart an already acknowledged rest timer.
            RestTimerEngine.rebaseEditorUpdate(value, edit.apply(value), edit.baseline)
        }
    }

    fun update(transform: (WorkoutSession) -> WorkoutSession) {
        val baseline = session
        val next = transform(baseline)
        if (next == baseline) return
        session = next
        pending += Pending(baseline, next, transform)
        onUpdate(next, baseline)
    }

    fun edit(key: String, text: String) {
        drafts[key] = text
        errors.remove(key)
    }

    fun commit(key: String): Boolean = commitKeys(listOf(key))

    fun commitAll(): Boolean = commitKeys(drafts.keys.toList())

    private fun commitKeys(keys: List<String>): Boolean {
        val patches = mutableListOf<(WorkoutSession) -> WorkoutSession>()
        for (key in keys) {
            val text = drafts[key] ?: continue
            if (key == "name") {
                val trimmed = text.trim()
                if (trimmed.isNotEmpty() && trimmed.length <= 60) {
                    patches += { it.copy(name = trimmed) }
                }
                discardDraft(key)
                continue
            }
            if (key == "notes") {
                patches += { it.copy(notes = text) }
                discardDraft(key)
                continue
            }
            val parts = key.split(':')
            val exerciseId = parts.getOrNull(0) ?: continue
            val exercise = session.exercises.find { it.id == exerciseId }
            if (exercise == null) {
                discardDraft(key)
                continue
            }
            val field = parts.last()
            // A restored draft from the removed rest dialog must not overwrite a newer
            // parent-owned adjustment. Only +/- intents can change rest from this UI.
            if (field == "rest") {
                discardDraft(key)
                continue
            }
            val setId = parts.getOrNull(1)
            if (setId == null) {
                discardDraft(key)
                continue
            }
            if (exercise.sets.none { it.id == setId }) {
                discardDraft(key)
                continue
            }
            if (field != "weight" && field != "reps" && field != "seconds" && field != "rpe") {
                discardDraft(key)
                continue
            }
            val normalized = text.trim().replace('，', '.').replace(',', '.')
            val decimal = normalized.toDoubleOrNull()?.takeIf { it.isFinite() }
            val integer = normalized.takeIf { it.matches(Regex("[0-9]+")) }?.toIntOrNull()
            when (field) {
                "weight" -> patches += { value ->
                    value.editSet(exerciseId, setId) { set ->
                        set.copy(weightKg = decimal?.let {
                            toWeightKg(it.coerceIn(0.0, 10000.0), exercise.weightUnit)
                        } ?: set.weightKg.coerceIn(0.0, 10000.0))
                    }
                }
                "reps", "seconds" -> {
                    val isSeconds = field == "seconds"
                    val maximum = if (isSeconds) 86400 else 10000
                    patches += { value ->
                        value.editSet(exerciseId, setId) { set ->
                            val committed = integer?.coerceIn(1, maximum)
                                ?: (if (isSeconds) set.seconds else set.reps).coerceIn(1, maximum)
                            if (isSeconds) set.copy(seconds = committed) else set.copy(reps = committed)
                        }
                    }
                }
                else -> patches += { value ->
                    value.editSet(exerciseId, setId) { set ->
                        set.copy(rpe = when {
                            normalized.isEmpty() -> null
                            decimal != null -> decimal.coerceIn(1.0, 10.0)
                            else -> set.rpe?.coerceIn(1.0, 10.0)
                        })
                    }
                }
            }
            discardDraft(key)
        }
        if (patches.isNotEmpty()) update { value -> patches.fold(value) { result, patch -> patch(result) } }
        return true
    }

    fun toggleWeightUnit(exerciseId: String): Boolean {
        if (!commitKeys(drafts.keys.filter { it.startsWith("$exerciseId:") && it.endsWith(":weight") })) {
            return false
        }
        val exercise = session.exercises.find { it.id == exerciseId } ?: return false
        val nextUnit = if (exercise.weightUnit == WeightUnit.KG) WeightUnit.LBS else WeightUnit.KG
        update { value ->
            value.editExercise(exerciseId) { it.copy(weightUnit = nextUnit) }
        }
        return true
    }

    fun toggleSet(exerciseId: String, setId: String, now: Long): Boolean {
        if (!commitKeys(drafts.keys.filter { it.startsWith("$exerciseId:$setId:") }))
            return false
        val exercise = session.exercises.find { it.id == exerciseId } ?: return false
        val set = exercise.sets.find { it.id == setId } ?: return false
        if (!set.completed && !set.isValid(exercise.trackingType)) return false
        val complete = !set.completed
        val ownsRest = set.completedAt != null && set.completedAt == session.latestCompletion()
        val deadline = if (complete && exercise.restSeconds > 0) now + exercise.restSeconds * 1000L else null
        update { value ->
            val base = when {
                complete && !value.hasStarted -> value.copy(
                    startedAt = now, hasStarted = true, pausedAt = null, pausedDurationMs = 0L,
                )
                complete && value.pausedAt != null -> RestTimerEngine.setWorkoutPaused(value, false, now)
                else -> value
            }
            base.editSet(exerciseId, setId) {
                it.copy(completed = complete, completedAt = if (complete) now else null)
            }.let {
                if (complete || ownsRest) it.copy(restEndsAt = deadline, restPausedAt = null) else it
            }
        }
        return true
    }

    fun togglePause(now: Long) {
        val pause = session.pausedAt == null
        update { RestTimerEngine.setWorkoutPaused(it, pause, now) }
    }

    fun resetWorkoutTimer(now: Long = System.currentTimeMillis()) {
        update {
            it.copy(
                startedAt = now,
                pausedAt = now,
                pausedDurationMs = 0L,
            )
        }
    }

    fun setWorkoutStartTime(startedAt: Long, durationMs: Long, now: Long = System.currentTimeMillis()) {
        val safeStart = startedAt.coerceAtMost(now)
        val safeDuration = durationMs.coerceAtLeast(0L)
        val calculatedPauseDuration = (now - safeStart - safeDuration).coerceAtLeast(0L)
        update {
            it.copy(
                startedAt = safeStart,
                pausedDurationMs = if (it.pausedAt != null) calculatedPauseDuration else 0L,
                finishedAt = it.finishedAt?.let { safeStart + safeDuration },
            )
        }
    }

    /** New library additions use an internal 90 seconds, independent of the legacy global setting.
     * Allocate IDs once, outside the patch: replay must never duplicate or reorder additions. */
    fun addExercises(
        exercises: List<Exercise>,
        restSeconds: Int = 90,
        rememberedRest: Map<String, Int> = emptyMap(),
    ): List<String> {
        val existing = session.exercises.map { it.exerciseId }.toSet()
        val added = exercises.distinctBy { it.id }.filterNot { it.id in existing }.map {
            WorkoutExercise(exerciseId = it.id, name = it.name, trackingType = it.trackingType,
                restSeconds = (rememberedRest[it.id] ?: restSeconds).coerceIn(0, 3600), sets = listOf(WorkoutSet()))
        }
        update { value ->
            val present = value.exercises.map { it.exerciseId }.toSet()
            value.copy(exercises = value.exercises + added.filterNot { it.exerciseId in present })
        }
        return added.map { it.id }
    }

    fun addSet(exerciseId: String): Boolean {
        if (!commitKeys(drafts.keys.filter { it.startsWith("$exerciseId:") })) return false
        val exercise = session.exercises.find { it.id == exerciseId } ?: return false
        val last = exercise.sets.lastOrNull()
        val added = WorkoutSet(weightKg = last?.weightKg ?: 0.0,
            reps = last?.reps ?: 10, seconds = last?.seconds ?: 30, rpe = last?.rpe)
        update { value -> value.editExercise(exerciseId) {
            if (it.sets.any { set -> set.id == added.id }) it else it.copy(sets = it.sets + added)
        } }
        return true
    }

    /** Copy one numeric column from the active set to every set in the chosen direction. */
    fun applySetValueToDirection(exerciseId: String, sourceSetId: String, field: String, rawValue: String, direction: Int) {
        if (direction != -1 && direction != 1) return
        val exercise = session.exercises.find { it.id == exerciseId } ?: return
        val sourceIndex = exercise.sets.indexOfFirst { it.id == sourceSetId }
        if (sourceIndex < 0) return
        val normalized = rawValue.trim().replace('，', '.').replace(',', '.')
        val value: Number = when (field) {
            "weight" -> normalized.toDoubleOrNull()?.let { toWeightKg(it, exercise.weightUnit) }
                ?.takeIf { it in storedWeightKgRange }
            "reps" -> normalized.toIntOrNull()?.takeIf { it in storedRepRange }
            "seconds" -> normalized.toIntOrNull()?.takeIf { it in storedSecondsRange }
            else -> null
        } ?: return
        val targets = (if (direction < 0) exercise.sets.take(sourceIndex + 1)
            else exercise.sets.drop(sourceIndex)).mapTo(mutableSetOf()) { it.id }
        update { current -> current.editExercise(exerciseId) { currentExercise ->
            currentExercise.copy(sets = currentExercise.sets.map { set ->
                if (set.id !in targets) set else when (field) {
                    "weight" -> set.copy(weightKg = value.toDouble())
                    "reps" -> set.copy(reps = value.toInt())
                    else -> set.copy(seconds = value.toInt())
                }
            })
        } }
        targets.forEach { id -> discardDraft("$exerciseId:$id:$field") }
    }

    /** Anchor to the current neighbor, not an index captured by an old card callback. */
    fun moveExercise(exerciseId: String, direction: Int) {
        if (direction != -1 && direction != 1) return
        val index = session.exercises.indexOfFirst { it.id == exerciseId }
        if (index < 0) return
        val anchorId = session.exercises.getOrNull(index + direction)?.id ?: return
        update { value ->
            val source = value.exercises.indexOfFirst { it.id == exerciseId }
            val anchor = value.exercises.indexOfFirst { it.id == anchorId }
            if (source < 0 || anchor < 0 || (direction < 0 && source < anchor) ||
                (direction > 0 && source > anchor)) value
            else {
                val reordered = value.exercises.toMutableList()
                val moved = reordered.removeAt(source)
                val target = reordered.indexOfFirst { it.id == anchorId } + if (direction > 0) 1 else 0
                reordered.add(target, moved)
                value.copy(exercises = reordered)
            }
        }
    }

    fun hasExerciseDrafts(exerciseId: String): Boolean = drafts.keys.any { it.startsWith("$exerciseId:") }

    /** Keep the slot identity and rest setting, but never carry measurements into a new movement. */
    fun replaceExercise(exerciseId: String, replacement: Exercise, discardDrafts: Boolean = false): Boolean {
        val original = session.exercises.find { it.id == exerciseId } ?: return false
        if (original.sets.any { it.completed } ||
            session.exercises.any { it.exerciseId == replacement.id } ||
            (hasExerciseDrafts(exerciseId) && !discardDrafts)) return false
        val freshSets = List(original.sets.size.coerceAtLeast(1)) { WorkoutSet() }
        forgetDrafts("$exerciseId:")
        update { value ->
            // An external completion arriving before acknowledgement always wins over replacement.
            if (value.exercises.any { it.id != exerciseId && it.exerciseId == replacement.id }) value
            else value.editExercise(exerciseId) {
                if (it.exerciseId != original.exerciseId || it.sets.any { set -> set.completed }) it
                else it.copy(exerciseId = replacement.id, name = replacement.name,
                    trackingType = replacement.trackingType, sets = freshSets)
            }
        }
        return true
    }

    fun removeSet(exerciseId: String, setId: String) {
        val set = session.exercises.find { it.id == exerciseId }?.sets?.find { it.id == setId }
        val ownsRest = set?.completedAt != null && set.completedAt == session.latestCompletion()
        forgetDrafts("$exerciseId:$setId:")
        update { value ->
            value.editExercise(exerciseId) { it.copy(sets = it.sets.filterNot { set -> set.id == setId }) }
                .let { if (ownsRest) RestTimerEngine.skip(it) else it }
        }
    }

    fun removeExercise(exerciseId: String) {
        val latest = session.latestCompletion()
        val ownsRest = latest != null && session.exercises.find { it.id == exerciseId }
            ?.sets?.any { it.completedAt == latest } == true
        forgetDrafts("$exerciseId:")
        update { value ->
            value.copy(exercises = value.exercises.filterNot { it.id == exerciseId })
                .let { if (ownsRest) RestTimerEngine.skip(it) else it }
        }
    }

    private fun forgetDrafts(prefix: String) {
        drafts.keys.filter { it.startsWith(prefix) }.forEach(::discardDraft)
    }

    private fun discardDraft(key: String) {
        drafts.remove(key)
        errors.remove(key)
    }
}

internal fun WorkoutSession.editExercise(id: String, transform: (WorkoutExercise) -> WorkoutExercise) =
    copy(exercises = exercises.map { if (it.id == id) transform(it) else it })

internal fun WorkoutSession.editSet(exerciseId: String, setId: String, transform: (WorkoutSet) -> WorkoutSet) =
    editExercise(exerciseId) { exercise ->
        exercise.copy(sets = exercise.sets.map { if (it.id == setId) transform(it) else it })
    }

internal fun WorkoutSession.latestCompletion(): Long? = exercises.flatMap { it.sets }
    .filter { it.completed }.mapNotNull { it.completedAt }.maxOrNull()

internal fun WorkoutSet.isValid(type: TrackingType): Boolean {
    val validRpe = rpe == null || (rpe.isFinite() && rpe in 1.0..10.0)
    return validRpe && when (type) {
        TrackingType.REPS -> weightKg.isFinite() && weightKg in 0.0..10000.0 && reps in 1..10000
        TrackingType.TIME -> seconds in 1..86400
    }
}

private const val LBS_PER_KG = 2.20462262185

internal fun toWeightKg(value: Double, unit: WeightUnit): Double = when (unit) {
    WeightUnit.KG -> value
    WeightUnit.LBS -> value / LBS_PER_KG
}

internal fun weightText(value: Double, unit: WeightUnit = WeightUnit.KG): String {
    if (!value.isFinite()) return ""
    val displayed = when (unit) {
        WeightUnit.KG -> round(value * 100.0) / 100.0
        WeightUnit.LBS -> round(value * LBS_PER_KG * 10.0) / 10.0
    }
    return java.math.BigDecimal.valueOf(displayed).stripTrailingZeros().toPlainString()
}

internal fun rpeText(rpe: Double?): String {
    if (rpe == null || !rpe.isFinite()) return ""
    val rounded = round(rpe * 10.0) / 10.0
    return java.math.BigDecimal.valueOf(rounded).stripTrailingZeros().toPlainString()
}

internal fun clockText(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
}

internal fun actualSetText(
    set: WorkoutSet,
    type: TrackingType,
    unit: WeightUnit = WeightUnit.KG,
): String {
    return actualSetText(set.weightKg, set.reps, set.seconds, set.rpe, type, unit)
}

internal fun actualSetText(weightKg: Double, reps: Int, seconds: Int, rpe: Double?, type: TrackingType, unit: WeightUnit): String {
    val unitLabel = if (unit == WeightUnit.LBS) "lbs" else "kg"
    val base = when (type) {
        TrackingType.TIME -> "$seconds 秒"
        TrackingType.REPS -> "${weightText(weightKg, unit)} $unitLabel × $reps 次"
    }
    return rpe?.let { "$base · RPE ${rpeText(it)}" } ?: base
}
