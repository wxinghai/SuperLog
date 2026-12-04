package com.xinghai.starlog.data

import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.domain.TrackingType
import com.xinghai.starlog.domain.newId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class ExerciseImportResult(val added: Int, val skipped: Int)

internal object ExerciseImportCodec {
    const val MAX_DOCUMENT_CHARS = 512 * 1024
    private const val MAX_EXERCISES = 2_000
    private val fields = setOf("id", "name", "muscle", "equipment", "instructions", "trackingType", "imageUri", "custom")

    fun decode(document: String): List<Exercise> {
        require(document.length <= MAX_DOCUMENT_CHARS) { "JSON 文本最多 $MAX_DOCUMENT_CHARS 字符" }
        val root = try {
            BackupCodec.parseDocument(document.trim().removePrefix("\uFEFF"), "JSON")
        } catch (error: BackupValidationException) {
            throw error
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("JSON 格式有误，请检查括号、引号和逗号", error)
        }
        val entries = when (root) {
            is JsonArray -> root
            is JsonObject -> root["exercises"] as? JsonArray
            else -> null
        }
        require(entries != null) { "请粘贴动作数组，或包含 exercises 数组的对象" }
        require(entries.isNotEmpty()) { "没有可导入的动作" }
        require(entries.size <= MAX_EXERCISES) { "每次最多导入 $MAX_EXERCISES 个动作" }

        return entries.mapIndexed { index, element ->
            val row = "第 ${index + 1} 个动作"
            require(element is JsonObject) { "${row}必须是 JSON 对象" }
            val unknownField = element.keys.firstOrNull { it !in fields }
            require(unknownField == null) { "$row 包含未知字段 ${unknownField?.take(60)}" }

            fun field(key: String, maxLength: Int): String? {
                val value = element[key] ?: return null
                if (value == JsonNull) return null
                require(value is JsonPrimitive && value.isString) { "$row 的 $key 必须是字符串" }
                val text = value.content.trim()
                require(text.length <= maxLength) { "$row 的 $key 最多 $maxLength 字" }
                return text
            }

            val name = field("name", 60)
            require(!name.isNullOrBlank()) { "${row}缺少名称（name）" }
            val id = field("id", 200)
            require(id == null || id.isNotBlank() && id.none { it.isISOControl() }) { "${row}的 id 无效" }
            val trackingType = when (field("trackingType", 16)?.uppercase()) {
                null, "", "REPS", "计次" -> TrackingType.REPS
                "TIME", "计时" -> TrackingType.TIME
                else -> throw IllegalArgumentException("$row 的 trackingType 应为 REPS（计次）或 TIME（计时）")
            }
            Exercise(
                id = id ?: newId(),
                name = name,
                muscle = field("muscle", 40).orEmpty().ifEmpty { "全身" },
                equipment = field("equipment", 40).orEmpty().ifEmpty { "未指定" },
                instructions = field("instructions", 4_000).orEmpty(),
                trackingType = trackingType,
                custom = true,
            )
        }
    }

    fun newExercises(existing: List<Exercise>, incoming: List<Exercise>): List<Exercise> {
        val ids = existing.mapTo(HashSet()) { it.id }
        val keys = existing.mapTo(HashSet()) { it.importKey() }
        return incoming.filter { exercise ->
            val key = exercise.importKey()
            if (exercise.id in ids || key in keys) {
                false
            } else {
                ids.add(exercise.id)
                keys.add(key)
                true
            }
        }
    }

    private data class ImportKey(val name: String, val muscle: String, val equipment: String, val trackingType: TrackingType)

    private fun Exercise.importKey() = ImportKey(name.trim().lowercase(), muscle.trim().lowercase(),
        equipment.trim().lowercase(), trackingType)
}
