package com.xinghai.starlog.ui.plans

import androidx.compose.runtime.saveable.Saver
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.domain.PlanExercise
import com.xinghai.starlog.domain.TrainingPlan
import com.xinghai.starlog.domain.TrackingType
import com.xinghai.starlog.domain.newId
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

/** Text is retained verbatim while editing, including intermediate numeric input. */
internal data class PlanExerciseDraft(
    val id: String = newId(),
    val exerciseId: String,
    val sets: String = "3",
    val reps: String = "10",
    val weight: String = "0",
    val seconds: String = "30",
    val rest: String = "90",
) {
    fun valid(exercise: Exercise?): Boolean = exercise != null &&
        positiveInt(sets, 30) && validWeight(weight) && validRest(rest) &&
        if (exercise.trackingType == TrackingType.TIME) positiveInt(seconds, 86400) else positiveInt(reps, 999)

    // The visible tracking field is validated before saving; keep hidden legacy values valid for persistence.
    fun toModel() = PlanExercise(id, exerciseId, sets.toInt(), reps.toIntOrNull()?.takeIf { it in 1..999 } ?: 10,
        weight.toDouble(), seconds.toIntOrNull()?.takeIf { it in 1..86400 } ?: 30, rest.toInt())
}

internal fun positiveInt(value: String, max: Int): Boolean = value.toIntOrNull()?.let { it in 1..max } == true
internal fun validRest(value: String): Boolean = value.toIntOrNull()?.let { it in 0..3600 } == true
internal fun validWeight(value: String): Boolean = value.toDoubleOrNull()?.let { it.isFinite() && it in 0.0..2000.0 } == true

internal data class PlanDraft(
    val id: String = newId(),
    val name: String = "",
    val notes: String = "",
    val scheduledDate: String = LocalDate.now().toString(),
    val exercises: List<PlanExerciseDraft> = emptyList(),
) {
    fun toModel() = TrainingPlan(id = id, name = name.trim().ifBlank { "${java.time.LocalDate.parse(scheduledDate).monthValue}月${java.time.LocalDate.parse(scheduledDate).dayOfMonth}日训练" }, notes = notes.trim(), scheduledDate = scheduledDate,
        exercises = exercises.map { it.toModel() }, updatedAt = System.currentTimeMillis())

    fun encode(): String = JSONObject().apply {
        put("id", id); put("name", name); put("notes", notes)
        put("scheduledDate", scheduledDate)
        put("exercises", JSONArray().apply {
            exercises.forEach { draft -> put(JSONObject().apply {
                put("id", draft.id); put("exerciseId", draft.exerciseId); put("sets", draft.sets)
                put("reps", draft.reps); put("weight", draft.weight); put("seconds", draft.seconds); put("rest", draft.rest)
            }) }
        })
    }.toString()

    companion object {
        fun from(plan: TrainingPlan) = PlanDraft(plan.id, plan.name, plan.notes, plan.scheduledDate,
            plan.exercises.map { PlanExerciseDraft(it.id, it.exerciseId, it.sets.toString(), it.reps.toString(),
                it.weightKg.toString(), it.seconds.toString(), it.restSeconds.toString()) })

        fun decode(value: String): PlanDraft {
            val json = JSONObject(value)
            val entries = json.getJSONArray("exercises")
            return PlanDraft(json.getString("id"), json.getString("name"), json.getString("notes"),
                json.getString("scheduledDate"),
                (0 until entries.length()).map { index ->
                    val row = entries.getJSONObject(index)
                    PlanExerciseDraft(row.getString("id"), row.getString("exerciseId"), row.getString("sets"),
                        row.getString("reps"), row.getString("weight"), row.getString("seconds"), row.getString("rest"))
                })
        }
        val StateSaver: Saver<PlanDraft, String> = Saver(save = { it.encode() }, restore = { decode(it) })
    }
}

