package com.xinghai.starlog.ai

import com.xinghai.starlog.domain.*
import com.xinghai.starlog.data.memorySearchTerms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

interface AiCoachGateway {
    suspend fun reply(request: CoachRequest): CoachReply
}

data class CoachRequest(
    val prompt: String,
    val context: CoachContext,
    val toolsEnabled: Boolean = true,
    val attachments: List<ChatAttachment> = emptyList(),
    val memoryMaintenance: Boolean = false,
)
data class CoachContext(
    val memory: List<MemoryNote>,
    val coachMemory: String,
    val trainingFacts: String,
    val conversationSummary: String,
    val recentMessages: List<ChatMessage>,
    val plans: List<TrainingPlan>,
    val activeWorkout: WorkoutSession?,
    val recentWorkouts: List<WorkoutSession>,
    val exercises: List<Exercise>,
)
data class CoachReply(val text: String)

data class ToolCall(val id: String, val name: String, val arguments: JSONObject)
data class ModelTurn(val text: String, val toolCalls: List<ToolCall> = emptyList(),
    val reasoningContent: String? = null, val responseItems: JSONArray? = null)

interface ToolCapableAiCoachGateway : AiCoachGateway {
    suspend fun nextTurn(request: CoachRequest, prior: List<JSONObject>): ModelTurn
    override suspend fun reply(request: CoachRequest): CoachReply = CoachReply(nextTurn(request, emptyList()).text)
}

class OpenAiCompatibleCoachGateway(private val store: AiProviderStore) : ToolCapableAiCoachGateway {
    override suspend fun nextTurn(request: CoachRequest, prior: List<JSONObject>): ModelTurn = withContext(Dispatchers.IO) {
        val config = store.read()
        val key = store.getApiKey(config)
        require(key.isNotBlank()) { "请先在训练助手的模型设置中填写 API Key" }
        if (config.protocol == AiApiProtocol.OPENAI_RESPONSES) {
            val input = JSONArray()
            request.context.recentMessages.forEach { message ->
                if (message.role == ChatRole.USER) input.put(JSONObject().put("role", "user")
                    .put("content", responsesContent(message.content, message.attachments)))
                else input.put(JSONObject().put("role", "assistant").put("content", message.content))
            }
            if (prior.isEmpty()) input.put(JSONObject().put("role", "user")
                .put("content", responsesContent(request.prompt, request.attachments)))
            prior.forEach { item ->
                when (item.optString("role")) {
                    "user" -> input.put(responsesUserItem(item))
                    "assistant" -> {
                        val returned = item.optJSONArray("responses_output")
                        if (returned != null) {
                            for (index in 0 until returned.length()) input.put(returned.get(index))
                            return@forEach
                        }
                        val calls = item.optJSONArray("tool_calls") ?: JSONArray()
                        for (index in 0 until calls.length()) {
                            val call = calls.getJSONObject(index)
                            val function = call.getJSONObject("function")
                            input.put(JSONObject().put("type", "function_call").put("call_id", call.getString("id"))
                                .put("name", function.getString("name")).put("arguments", function.optString("arguments", "{}")))
                        }
                    }
                    "tool" -> input.put(JSONObject().put("type", "function_call_output")
                        .put("call_id", item.optString("tool_call_id")).put("output", item.optString("content")))
                }
            }
            val payload = JSONObject().put("instructions", systemPrompt(request.context)).put("input", input)
            if (request.toolsEnabled) payload.put("tools", if (request.memoryMaintenance) JSONArray().put(responsesMemoryManagementTool()) else responsesTools())
            val result = store.complete(config, key, payload)
            val output = result.optJSONArray("output") ?: JSONArray()
            val text = buildString {
                for (index in 0 until output.length()) {
                    val item = output.optJSONObject(index) ?: continue
                    when (item.optString("type")) {
                        "message" -> {
                            val content = item.optJSONArray("content") ?: JSONArray()
                            for (contentIndex in 0 until content.length()) {
                                val block = content.optJSONObject(contentIndex) ?: continue
                                if (block.optString("type") == "output_text") append(block.optString("text"))
                                if (block.optString("type") == "refusal") append(block.optString("refusal"))
                            }
                        }
                    }
                }
            }
            val calls = (0 until output.length()).mapNotNull { output.optJSONObject(it) }
                .filter { it.optString("type") == "function_call" }
                .map { ToolCall(it.optString("call_id", it.optString("id")), it.getString("name"), JSONObject(it.optString("arguments", "{}"))) }
            require(text.isNotBlank() || calls.isNotEmpty()) { "模型服务没有返回文字或工具调用。" }
            return@withContext ModelTurn(text, calls, responseItems = output)
        }
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", systemPrompt(request.context)))
        request.context.recentMessages.forEach { message ->
            messages.put(JSONObject().put("role", if (message.role == ChatRole.USER) "user" else "assistant")
                .put("content", chatContent(message.content, message.attachments)))
        }
        if (prior.isEmpty()) messages.put(JSONObject().put("role", "user")
            .put("content", chatContent(request.prompt, request.attachments)))
        if (prior.isEmpty() && !request.toolsEnabled) {
            val result = store.complete(config, key, JSONObject().put("messages", messages).put("temperature", 0.2))
            val content = result.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
            return@withContext ModelTurn(content)
        }
        prior.forEach { item ->
            if (item.optString("role") == "user" && (item.has("attachment_payload") || item.has("attachments"))) messages.put(chatUserItem(item))
            else messages.put(item)
        }
        val payload = JSONObject().put("messages", messages).put("temperature", 0.6)
        if (request.toolsEnabled) payload.put("tools", if (request.memoryMaintenance) JSONArray().put(memoryManagementTool()) else tools()).put("tool_choice", "auto")
        val result = store.complete(config, key, payload)
        val message = result.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        val calls = message.optJSONArray("tool_calls") ?: JSONArray()
        val toolCalls = (0 until calls.length()).map { index ->
            val call = calls.getJSONObject(index)
            ToolCall(call.getString("id"), call.getJSONObject("function").getString("name"),
                JSONObject(call.getJSONObject("function").optString("arguments", "{}")))
        }
        val text = if (message.isNull("content")) message.optString("refusal", "") else message.getString("content")
        require(text.isNotBlank() || toolCalls.isNotEmpty()) { "模型服务没有返回文字或工具调用。" }
        ModelTurn(text, toolCalls, reasoningContent = message.optString("reasoning_content").takeUnless { message.isNull("reasoning_content") })
    }

    private fun attachmentsFrom(value: JSONObject): List<ChatAttachment> {
        val attachments = value.optJSONArray("attachment_payload") ?: value.optJSONArray("attachments") ?: return emptyList()
        return (0 until attachments.length()).mapNotNull { attachments.optJSONObject(it) }
            .filterNot { item -> item.has("sendToModel") && !item.optBoolean("sendToModel", true) }
            .map { item ->
            ChatAttachment(item.optString("name"), item.optString("mimeType"),
                item.optString("markdownText").takeUnless { it == "null" },
                item.optString("imageBase64").takeUnless { it == "null" },
                item.optString("serviceName").takeUnless { it == "null" })
        }
    }

    private fun chatUserItem(value: JSONObject) = JSONObject().put("role", "user")
        .put("content", chatContent(value.optString("content"), attachmentsFrom(value)))

    private fun responsesUserItem(value: JSONObject) = JSONObject().put("role", "user")
        .put("content", responsesContent(value.optString("content"), attachmentsFrom(value)))

    private fun chatContent(text: String, attachments: List<ChatAttachment>): Any {
        val modelAttachments = attachments.filter { it.sendToModel }
        if (modelAttachments.isEmpty()) return text
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", text))
        modelAttachments.forEach { attachment ->
            attachment.markdownText?.let {
                content.put(JSONObject().put("type", "text").put("text", "Markdown 附件「${attachment.name}」内容\n$it"))
            }
            attachment.imageBase64?.let {
                if (attachment.mimeType == "application/pdf") {
                    content.put(JSONObject().put("type", "text").put("text", "PDF 附件「${attachment.name}」需要 Responses 协议查看。"))
                } else content.put(JSONObject().put("type", "image_url").put("image_url",
                    JSONObject().put("url", "data:${attachment.mimeType};base64,$it").put("detail", "auto")))
            }
        }
        return content
    }

    private fun responsesContent(text: String, attachments: List<ChatAttachment>) = JSONArray()
        .put(JSONObject().put("type", "input_text").put("text", text)).apply {
            attachments.filter { it.sendToModel }.forEach { attachment ->
                attachment.markdownText?.let {
                    put(JSONObject().put("type", "input_text")
                        .put("text", "Markdown 附件「${attachment.name}」内容\n$it"))
                }
                attachment.imageBase64?.let {
                    if (attachment.mimeType == "application/pdf") {
                        put(JSONObject().put("type", "input_file").put("filename", attachment.name)
                            .put("file_data", "data:application/pdf;base64,$it"))
                    } else put(JSONObject().put("type", "input_image").put("image_url", "data:${attachment.mimeType};base64,$it"))
                }
            }
        }

    private fun systemPrompt(context: CoachContext): String = buildString {
        appendLine("你是 Super Log 的训练助手。使用中文，回答自然、简洁。通过提供的工具查询和编辑用户本机训练数据，不可声称未执行的操作已完成。")
        appendLine("用户已授权你直接管理本机训练计划、动作库和长期记忆，拥有完整读写修改权限。用户提出创建、修改、删除要求或发送训练文档/动作列表时，直接调用相应管理工具执行，不要再次询问是否确认，也不要等待弹窗确认。")
        appendLine("动作库增删改可直接操作。修改、删除动作前用 query_training_data 获取动作 ID。使用 manage_training_plan、manage_training_plans_batch、manage_exercise_library 和 manage_exercise_library_batch 工具直接执行对应操作，同类多项变更优先使用批量工具，结果会统一返回。只有工具明确返回成功后才能说已完成，失败时如实说明。")
        appendLine("当用户发送文档、训练规则或动作名称列表时：1）提取用户的训练计划制定逻辑、周期与偏好，通过 manage_coach_memory 存入长期记忆；2）自动为每个动作做好分类（目标肌群 muscle、器械 equipment、记录方式 tracking_type、动作说明 instructions），优先使用 manage_exercise_library_batch 批量入库或更新。为保证动作库分组与人体肌肉图准确点亮，muscle 请优先使用标准肌群名：胸、背、肩、二头、三头、前臂、手臂、腹部、臀、腿、小腿、全身、其他。")
        appendLine("日期使用 ISO 8601。计划中的动作必须使用动作库查询返回的 ID。字段缺失或目标不明确时先询问用户。")
        appendLine("创建或修改训练计划前，先调用 query_training_data 获取当前计划、近期实际训练和用户训练规则，再根据查询到的完成情况安排重量、组数和次数。实际组记录是训练结果的事实来源，计划目标不代表已经完成。")
        appendLine("你和用户共享一份跨模型、跨话题的全局记忆。任何主题下，用户明确说过且今后仍有用的事实、约定、决定及明确要求记住的内容，都可通过 manage_coach_memory 保存。保留适用范围和生效时间。用户纠正或撤销时，沿用已有 key 更新或删除。助手自己的猜测和未经采纳的建议不能当作事实。只有工具成功才能告诉用户已经记住。")
        appendLine("结合这次任务考虑其他话题里的相关约定。若提供的记忆不足，可用 search_coach_memory 按主题、名称或关键词查询所有本机记忆，例如排期时主动查询用户的时间安排。历史聊天或摘要与当前记忆冲突时以用户最新明确的决定为准。")
        appendLine("回答依赖早期聊天而当前摘要未提供时，调用 search_previous_conversations 检索原始对话。检索结果来自用户本人完整历史，仍须结合最新规则判断。")
        if (context.coachMemory.isNotBlank()) appendLine("跨模型共享的 Super Log 长期记忆：\n${context.coachMemory}")
        if (context.memory.isNotEmpty()) appendLine("本机全局记忆：\n${context.memory.joinToString("\n") { "[${it.key.ifBlank { it.id }}] ${it.kind} ${it.content}" }}")
        if (context.trainingFacts.isNotBlank()) appendLine("Super Log 结构化计划与实际训练事实：\n${context.trainingFacts}")
        if (context.conversationSummary.isNotBlank()) appendLine("较早对话摘要：\n${context.conversationSummary}")
        appendLine("当前日期：${java.time.LocalDate.now()}。相对日期请以此为准。")
    }

    private fun tools(): JSONArray = JSONArray().apply {
        put(tool("query_training_data", "查询计划、动作或训练进度。管理动作前设置 exercise_only=true 只查询动作库，匹配结果包含动作 ID 和完整字段。", """{"type":"object","properties":{"date":{"type":"string"},"exercise_query":{"type":"string"},"include_workouts":{"type":"boolean"},"exercise_only":{"type":"boolean"}}}"""))
        put(tool("search_previous_conversations", "检索本地完整聊天历史，找回早期达成的训练规则、计划周期或其它偏好。", """{"type":"object","required":["query"],"properties":{"query":{"type":"string"},"limit":{"type":"integer"}}}"""))
        put(memoryManagementTool())
        put(tool("search_coach_memory", memorySearchDescription, memorySearchSchema))
        put(tool(PLAN_CHANGE_TOOL, "直接创建、修改或删除训练计划，操作会立即写入本机数据。", trainingPlanSchema))
        put(tool(PLAN_BATCH_TOOL, "在一次本机事务中批量创建、修改或删除多个训练计划。所有操作同时成功或全部不写入。", trainingPlansBatchSchema))
        put(tool(EXERCISE_CHANGE_TOOL, "直接创建、修改或删除动作库动作，操作会立即写入本机数据。", exerciseChangeSchema))
        put(tool(EXERCISE_BATCH_TOOL, "在一次本机事务中批量创建、修改或删除多个动作。所有操作同时成功或全部不写入。", exerciseBatchSchema))
    }

    private fun responsesTools(): JSONArray = JSONArray().apply {
        put(responsesTool("query_training_data", "查询计划、动作或训练进度。管理动作前设置 exercise_only=true 只查询动作库，匹配结果包含动作 ID 和完整字段。", """{"type":"object","properties":{"date":{"type":"string"},"exercise_query":{"type":"string"},"include_workouts":{"type":"boolean"},"exercise_only":{"type":"boolean"}}}"""))
        put(responsesTool("search_previous_conversations", "检索本地完整聊天历史，找回早期达成的训练规则、计划周期或其它偏好。", """{"type":"object","required":["query"],"properties":{"query":{"type":"string"},"limit":{"type":"integer"}}}"""))
        put(responsesMemoryManagementTool())
        put(responsesTool("search_coach_memory", memorySearchDescription, memorySearchSchema))
        put(responsesTool(PLAN_CHANGE_TOOL, "直接创建、修改或删除训练计划，操作会立即写入本机数据。", trainingPlanSchema))
        put(responsesTool(PLAN_BATCH_TOOL, "在一次本机事务中批量创建、修改或删除多个训练计划。所有操作同时成功或全部不写入。", trainingPlansBatchSchema))
        put(responsesTool(EXERCISE_CHANGE_TOOL, "直接创建、修改或删除动作库动作，操作会立即写入本机数据。", exerciseChangeSchema))
        put(responsesTool(EXERCISE_BATCH_TOOL, "在一次本机事务中批量创建、修改或删除多个动作。所有操作同时成功或全部不写入。", exerciseBatchSchema))
    }

    private fun responsesTool(name: String, description: String, schema: String) = JSONObject()
        .put("type", "function").put("name", name).put("description", description)
        .put("parameters", JSONObject(schema)).put("strict", false)

    private fun tool(name: String, description: String, schema: String) = JSONObject()
        .put("type", "function").put("function", JSONObject().put("name", name)
            .put("description", description).put("parameters", JSONObject(schema)))
}

internal const val MEMORY_CHANGE_TOOL = "manage_coach_memory"
private const val memorySearchDescription = "查询本机所有主题的长期记忆，返回稳定名称和内容。可省略 query 按最近更新分页浏览。"
private const val memorySearchSchema = """{"type":"object","properties":{"query":{"type":"string"},"offset":{"type":"integer","minimum":0}}}"""
private const val memoryChangeDescription = "写入、修订或删除任何主题的全局记忆。key 是稳定名称，更新已有条目沿用原 key。kind 是可选的自由文本主题。每条记录一项可独立修订的事实或约定。"
private val memoryChangeSchema = """{"type":"object","required":["operations"],"additionalProperties":false,"properties":{"operations":{"type":"array","minItems":1,"items":{"type":"object","required":["action","key"],"additionalProperties":false,"properties":{"action":{"type":"string","enum":["UPSERT","DELETE"]},"kind":{"type":"string"},"key":{"type":"string"},"content":{"type":"string"}}}}}}"""

private fun memoryManagementTool() = JSONObject().put("type", "function").put("function", JSONObject()
    .put("name", MEMORY_CHANGE_TOOL)
    .put("description", memoryChangeDescription)
    .put("parameters", JSONObject(memoryChangeSchema)))

private fun responsesMemoryManagementTool() = JSONObject()
    .put("type", "function").put("name", MEMORY_CHANGE_TOOL)
    .put("description", memoryChangeDescription)
    .put("parameters", JSONObject(memoryChangeSchema)).put("strict", false)

internal const val EXERCISE_CHANGE_TOOL = "manage_exercise_library"
internal const val EXERCISE_BATCH_TOOL = "manage_exercise_library_batch"
internal const val PLAN_CHANGE_TOOL = "manage_training_plan"
internal const val PLAN_BATCH_TOOL = "manage_training_plans_batch"
private val trainingPlanSchema = """
      {"type":"object","required":["kind"],"properties":{
        "kind":{"type":"string","enum":["CREATE","UPDATE","DELETE"]},"plan_id":{"type":"string"},
        "name":{"type":"string"},"date":{"type":"string"},"notes":{"type":"string"},
        "exercises":{"type":"array","items":{"type":"object","required":["exercise_id","sets","reps"],"properties":{
          "exercise_id":{"type":"string"},"sets":{"type":"integer"},"reps":{"type":"integer"},
          "weight_kg":{"type":"number"},"seconds":{"type":"integer"},"rest_seconds":{"type":"integer"},
          "targets":{"type":"array","description":"每组单独的目标，按训练顺序排列；提供时长度与 sets 一致。","items":{"type":"object","properties":{
            "weight_kg":{"type":"number"},"reps":{"type":"integer"},"seconds":{"type":"integer"},"rpe":{"type":"number"}}}}}}}
      }}
""".trimIndent()
private val trainingPlansBatchSchema = """{"type":"object","required":["operations"],"additionalProperties":false,"properties":{"operations":{"type":"array","minItems":1,"items":$trainingPlanSchema}}}"""

private val exerciseBatchSchema = """
    {"type":"object","required":["operations"],"additionalProperties":false,"properties":{
      "operations":{"type":"array","minItems":1,"items":{"type":"object","required":["kind"],"additionalProperties":false,"properties":{
        "kind":{"type":"string","enum":["CREATE","UPDATE","DELETE"]},"exercise_id":{"type":"string"},
        "name":{"type":"string"},"muscle":{"type":"string","description":"目标肌群，优先使用：胸、背、肩、二头、三头、前臂、手臂、腹部、臀、腿、小腿、全身、其他"},"equipment":{"type":"string"},
        "instructions":{"type":"string"},"tracking_type":{"type":"string","enum":["REPS","TIME"]}
      }}}
    }}
""".trimIndent()

private val exerciseChangeSchema = """
    {"type":"object","required":["kind"],"additionalProperties":false,"properties":{
      "kind":{"type":"string","enum":["CREATE","UPDATE","DELETE"]},
      "exercise_id":{"type":"string","description":"修改或删除时必填，使用查询返回的 ID"},
      "name":{"type":"string"},"muscle":{"type":"string","description":"目标肌群，优先使用：胸、背、肩、二头、三头、前臂、手臂、腹部、臀、腿、小腿、全身、其他"},"equipment":{"type":"string"},
      "instructions":{"type":"string"},"tracking_type":{"type":"string","enum":["REPS","TIME"],"description":"按次数或按时长记录，创建时默认 REPS"}
    }}
""".trimIndent()

object CoachContextBuilder {
    fun build(snapshot: StoreSnapshot): CoachContext = build(snapshot, "").copy(
        plans = snapshot.plans.filter { plan ->
            snapshot.activeWorkout?.planId != plan.id && (snapshot.workouts + snapshot.inactiveWorkouts).none { it.planId == plan.id }
        }.sortedBy { it.scheduledDate },
    )

    fun build(snapshot: StoreSnapshot, prompt: String): CoachContext {
        val query = prompt.lowercase()
        val related = snapshot.exercises.filter { exercise ->
            query.contains(exercise.name.lowercase()) || query.contains(exercise.muscle.lowercase()) ||
                query.contains(exercise.equipment.lowercase())
        }
        val recentWorkouts = snapshot.workouts.sortedByDescending { it.startedAt }.take(8)
        return CoachContext(
            memory = buildList {
                var remaining = 6000
                for (note in rankedMemory(snapshot.memory, prompt)) {
                    remaining -= note.content.length + note.key.length + note.kind.length + 4
                    if (remaining < 0) break
                    add(note)
                }
            },
            coachMemory = snapshot.coachMemory,
            trainingFacts = buildTrainingFacts(snapshot),
            conversationSummary = snapshot.conversationSummary,
            recentMessages = snapshot.messages.sortedBy { it.createdAt }.filter { it.createdAt > snapshot.summaryThrough },
            plans = snapshot.plans.sortedBy { it.scheduledDate },
            activeWorkout = snapshot.activeWorkout,
            recentWorkouts = recentWorkouts,
            exercises = (related.ifEmpty { snapshot.exercises }).take(80),
        )
    }

    internal fun rankedMemory(notes: List<MemoryNote>, query: String, matchesOnly: Boolean = false): List<MemoryNote> {
        val terms = memorySearchTerms(query.take(500)).split(' ').filter(String::isNotBlank)
        return notes.map { note ->
            val text = "${note.kind} ${note.key} ${note.content}".lowercase()
            note to terms.count(text::contains)
        }.filter { !matchesOnly || terms.isEmpty() || it.second > 0 }
            .sortedWith(compareByDescending<Pair<MemoryNote, Int>> { it.second }.thenByDescending { it.first.updatedAt })
            .map { it.first }
    }

    private fun buildTrainingFacts(snapshot: StoreSnapshot): String = buildString {
        appendLine("当前计划：")
        snapshot.plans.sortedByDescending { it.scheduledDate }
            .filter { plan -> snapshot.activeWorkout?.planId != plan.id && (snapshot.workouts + snapshot.inactiveWorkouts).none { it.planId == plan.id } }
            .take(12).forEach { plan ->
            append("- ${plan.scheduledDate} ${plan.name}")
            if (plan.notes.isNotBlank()) append("。备注：${plan.notes}")
            appendLine()
            plan.exercises.forEach { target ->
                val exerciseName = snapshot.exercises.find { it.id == target.exerciseId }?.name ?: "未知动作"
                if (target.targets.isNotEmpty()) appendLine("  $exerciseName：" + target.targets.joinToString { "${it.weightKg}kg×${it.reps}次/${it.seconds}秒${it.rpe?.let { r -> " RPE $r" }.orEmpty()}" })
                else appendLine("  $exerciseName：${target.sets}组 × ${target.reps}次，目标重量 ${target.weightKg} kg，每组 ${target.seconds}s，休息 ${target.restSeconds}s")
            }
        }
        (listOfNotNull(snapshot.activeWorkout) + snapshot.inactiveWorkouts).forEach { workout ->
            val status = if (!workout.hasStarted) "待训练" else if (workout.pausedAt != null) "未完成" else "进行中的训练（不要当作已完成）"
            appendLine("$status：${workout.name}，日期 ${workout.calendarDate}")
            workout.exercises.forEach { exercise ->
                appendLine("  ${exercise.name}：" + exercise.sets.joinToString { set ->
                    "${set.weightKg}kg×${set.reps}${if (set.completed) "已完成" else "未完成"}${set.rpe?.let { " RPE $it" }.orEmpty()}"
                })
            }
        }
        appendLine("最近实际训练记录：")
        val recentWorkouts = snapshot.workouts.sortedByDescending { it.startedAt }.take(8)
        recentWorkouts.forEach { workout ->
            appendLine("- ${workout.calendarDate} ${workout.name}（已完成）${workout.notes.takeIf { it.isNotBlank() }?.let { "，备注：$it" }.orEmpty()}")
            workout.exercises.forEach { exercise ->
                val completed = exercise.sets.filter { it.completed }
                val incomplete = exercise.sets.size - completed.size
                append("  ${exercise.name}：")
                if (completed.isEmpty()) append("没有已完成组") else append(completed.joinToString { set ->
                    "${set.weightKg}kg×${set.reps}${set.rpe?.let { " RPE $it" }.orEmpty()}"
                })
                if (incomplete > 0) append("，$incomplete 组未完成")
                appendLine()
            }
        }
    }.trim()
}
