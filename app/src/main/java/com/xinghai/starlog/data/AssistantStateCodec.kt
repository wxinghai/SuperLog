package com.xinghai.starlog.data

import com.xinghai.starlog.domain.*
import kotlinx.serialization.json.*

internal object AssistantStateCodec {
    private val json = Json

    fun encodeAttachments(attachments: List<ChatAttachment>): String = JsonArray(attachments.map { attachment ->
        buildJsonObject {
            put("name", attachment.name)
            put("mimeType", attachment.mimeType)
            put("markdownText", attachment.markdownText?.let(::JsonPrimitive) ?: JsonNull)
            put("imageBase64", attachment.imageBase64?.let(::JsonPrimitive) ?: JsonNull)
            put("serviceName", attachment.serviceName?.let(::JsonPrimitive) ?: JsonNull)
            put("sendToModel", attachment.sendToModel)
        }
    }).toString()

    fun decodeAttachments(value: String) = decodeAttachmentsStrict(value)
    fun decodeAttachmentsStrict(value: String): List<ChatAttachment> =
        json.parseToJsonElement(value).jsonArray.map { element ->
            val attachment = element.jsonObject
            ChatAttachment(
                name = attachment.getValue("name").jsonPrimitive.content,
                mimeType = attachment.getValue("mimeType").jsonPrimitive.content,
                markdownText = attachment["markdownText"]?.takeUnless { it == JsonNull }?.jsonPrimitive?.content,
                imageBase64 = attachment["imageBase64"]?.takeUnless { it == JsonNull }?.jsonPrimitive?.content,
                serviceName = attachment["serviceName"]?.takeUnless { it == JsonNull }?.jsonPrimitive?.content,
                sendToModel = attachment["sendToModel"]?.jsonPrimitive?.booleanOrNull ?: true,
            )
        }

    data class PendingChanges(
        val plans: List<PendingPlanChange> = emptyList(),
        val exercises: List<PendingExerciseChange> = emptyList(),
    )

    fun encode(changes: PendingChanges): String {
        val plans = encodePlans(changes.plans)
        if (changes.exercises.isEmpty()) return plans.toString()
        return buildJsonObject {
            put("plans", plans)
            put("exercises", JsonArray(changes.exercises.map(BackupCodec::encodeExerciseChange)))
        }.toString()
    }

    fun decode(value: String) = decodeStrict(value)
    fun decodeStrict(value: String): PendingChanges =
        when (val element = json.parseToJsonElement(value)) {
            is JsonArray -> PendingChanges(plans = decodePlans(element))
            is JsonObject -> PendingChanges(
                plans = decodePlans(element.getValue("plans").jsonArray),
                exercises = element.getValue("exercises").jsonArray.map(BackupCodec::readExerciseChange),
            )
            else -> throw BackupValidationException("待处理变更格式无效")
        }

    private fun encodePlans(changes: List<PendingPlanChange>): JsonArray = JsonArray(changes.map { change ->
        buildJsonObject {
            put("id", change.id)
            put("kind", change.kind.name)
            put("expectedUpdatedAt", change.expectedUpdatedAt?.let(::JsonPrimitive) ?: JsonNull)
            put("createdAt", change.createdAt)
            put("previousPlan", change.previousPlan?.let { encodePlan(it) } ?: JsonNull)
            put("plan", encodePlan(change.plan))
        }
    })

    private fun decodePlans(value: JsonArray): List<PendingPlanChange> = value.map { element ->
            val change = element.jsonObject
            val plan = decodePlan(change.getValue("plan"))
            PendingPlanChange(
                id = change.getValue("id").jsonPrimitive.content,
                kind = PlanChangeKind.valueOf(change.getValue("kind").jsonPrimitive.content),
                plan = plan,
                previousPlan = change["previousPlan"]?.takeUnless { it == JsonNull }?.let(::decodePlan),
                expectedUpdatedAt = change["expectedUpdatedAt"]?.takeUnless { it == JsonNull }?.jsonPrimitive?.long,
                createdAt = change.getValue("createdAt").jsonPrimitive.long,
            )
    }

    private fun encodePlan(plan: TrainingPlan) = buildJsonObject {
        put("id", plan.id)
        put("name", plan.name)
        put("notes", plan.notes)
        put("scheduledDate", plan.scheduledDate)
        put("updatedAt", plan.updatedAt)
        put("exercises", JsonArray(plan.exercises.map { exercise ->
            buildJsonObject {
                put("id", exercise.id)
                put("exerciseId", exercise.exerciseId)
                put("sets", exercise.sets)
                put("reps", exercise.reps)
                put("weightKg", exercise.weightKg)
                put("seconds", exercise.seconds)
                put("restSeconds", exercise.restSeconds)
                put("weightUnit", exercise.weightUnit.name)
                put("targets", json.parseToJsonElement(BackupCodec.encodeTargets(exercise.targets)))
            }
        }))
    }

    private fun decodePlan(element: JsonElement): TrainingPlan {
        val plan = element.jsonObject
        return TrainingPlan(
            id = plan.getValue("id").jsonPrimitive.content,
            name = plan.getValue("name").jsonPrimitive.content,
            notes = plan.getValue("notes").jsonPrimitive.content,
            exercises = plan.getValue("exercises").jsonArray.map { item ->
                val exercise = item.jsonObject
                PlanExercise(exercise.getValue("id").jsonPrimitive.content,
                    exercise.getValue("exerciseId").jsonPrimitive.content,
                    exercise.getValue("sets").jsonPrimitive.int, exercise.getValue("reps").jsonPrimitive.int,
                    exercise.getValue("weightKg").jsonPrimitive.double, exercise.getValue("seconds").jsonPrimitive.int,
                    exercise.getValue("restSeconds").jsonPrimitive.int,
                    exercise["targets"]?.let { BackupCodec.decodeTargets(it.toString()) }.orEmpty(),
                    exercise["weightUnit"]?.jsonPrimitive?.content?.let(WeightUnit::valueOf) ?: WeightUnit.KG)
            },
            scheduledDate = plan.getValue("scheduledDate").jsonPrimitive.content,
            updatedAt = plan.getValue("updatedAt").jsonPrimitive.long,
        )
    }
}
