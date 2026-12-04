package com.xinghai.starlog.ai

import com.xinghai.starlog.domain.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

class CoachService(private val repository: CoachRepository, private val gateway: ToolCapableAiCoachGateway) {
    private val conversationMutex = Mutex()
    val progress = MutableStateFlow<String?>(null)

    suspend fun send(prompt: String, attachments: List<ChatAttachment> = emptyList()) = conversationMutex.withLock {
        progress.value = "正在思考"
        try {
        require(prompt.isNotBlank() || attachments.isNotEmpty()) { "请输入消息或添加附件" }
        val normalizedPrompt = prompt.trim().ifBlank { if (attachments.size == 1) "请查看这个附件。" else "请查看这些附件。" }
        var userMessage = ChatMessage(role = ChatRole.USER, content = normalizedPrompt, attachments = attachments)
        repository.update { state ->
            val lastMessage = state.messages.lastOrNull()
            if (lastMessage?.role == ChatRole.USER && lastMessage.content == normalizedPrompt && lastMessage.attachments == attachments) {
                userMessage = lastMessage
                state
            } else state.copy(messages = state.messages + userMessage)
        }
        var snapshot = repository.snapshots.first()
        try {
            if (needsSummaryCompaction(snapshot)) {
                progress.value = "正在整理记忆与摘要"
                try {
                    refreshMemory(flushBeforeCompress = true)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Pre-compress memory flush is best-effort.
                }
                snapshot = repository.snapshots.first()
                refreshSummary(snapshot)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Summary maintenance is best-effort and must not block the current reply.
        }
        snapshot = repository.snapshots.first()
        val context = CoachContextBuilder.build(snapshot, userMessage.content).copy(
                recentMessages = snapshot.messages.sortedBy { it.createdAt }
                    .filter { it.createdAt > snapshot.summaryThrough && it.id != userMessage.id }
                    .takeLast(16),
        )
        val prior = mutableListOf(JSONObject().put("role", "user").put("content", userMessage.content)
            .put("attachments", attachments.toJsonArray()))
        val mutationErrors = linkedSetOf<String>()
        var successfulMutations = 0
        var completed = false
        repeat(16) {
            if (completed) return@repeat
            if (prior.size > 1) progress.value = "正在整理训练数据"
            val turn = gateway.nextTurn(CoachRequest(userMessage.content, context, attachments = userMessage.attachments), microCompactPrior(prior))
            if (turn.toolCalls.isEmpty()) {
                val reply = when {
                    mutationErrors.isEmpty() -> turn.text.ifBlank { "我已处理本轮请求。" }
                    successfulMutations == 0 -> mutationErrors.joinToString("\n", prefix = "本轮变更未写入。\n")
                    else -> buildString {
                        if (turn.text.isNotBlank()) appendLine(turn.text)
                        appendLine("以下工具调用未写入数据：")
                        append(mutationErrors.joinToString("\n"))
                    }
                }
                repository.update { current -> current.copy(messages = current.messages + ChatMessage(role = ChatRole.ASSISTANT, content = reply)) }
                try {
                    refreshMemory()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The completed reply remains valid if memory maintenance fails.
                }
                completed = true
                return@repeat
            }
            val assistantCall = JSONObject().put("role", "assistant").put("tool_calls", JSONArray().apply {
                turn.toolCalls.forEach { call -> put(JSONObject().put("id", call.id).put("type", "function")
                    .put("function", JSONObject().put("name", call.name).put("arguments", call.arguments.toString()))) }
            })
            if (turn.text.isNotBlank()) assistantCall.put("content", turn.text)
            turn.reasoningContent?.let { assistantCall.put("reasoning_content", it) }
            turn.responseItems?.let { assistantCall.put("responses_output", it) }
            prior += assistantCall
            for (call in turn.toolCalls) {
                val mutation = call.name in mutationToolNames
                progress.value = when (call.name) {
                    "query_training_data" -> "正在查询训练数据"
                    in mutationToolNames -> "正在更新本机数据"
                    else -> "正在处理请求"
                }
                val result = try {
                    executeTool(call).also { if (mutation) successfulMutations++ }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val reason = e.message ?: "工具执行失败"
                    if (mutation) mutationErrors += reason
                    JSONObject().put("status", "error").put("error", reason).toString()
                }
                prior += JSONObject().put("role", "tool").put("tool_call_id", call.id).put("content", result)
            }
        }
        check(completed) { "模型工具调用无法完成" }
        } finally {
            progress.value = null
        }
    }

    private fun List<ChatAttachment>.toJsonArray() = JSONArray(map { attachment -> JSONObject()
        .put("name", attachment.name).put("mimeType", attachment.mimeType)
        .put("markdownText", attachment.markdownText ?: JSONObject.NULL)
        .put("imageBase64", attachment.imageBase64 ?: JSONObject.NULL)
        .put("serviceName", attachment.serviceName ?: JSONObject.NULL)
        .put("sendToModel", attachment.sendToModel) })

    private suspend fun executeTool(call: ToolCall): String = when (call.name) {
            "query_training_data" -> {
                val snapshot = repository.snapshots.first()
                val date = call.arguments.optString("date")
                val exerciseQuery = call.arguments.optString("exercise_query").trim()
                val includeWorkouts = call.arguments.optBoolean("include_workouts", true)
                val exerciseOnly = call.arguments.optBoolean("exercise_only", false)
                val plans = snapshot.plans.filter { date.isBlank() || it.scheduledDate == date }
                val exercises = snapshot.exercises.filter { exerciseQuery.isBlank() ||
                    it.name.contains(exerciseQuery, ignoreCase = true) || it.muscle.contains(exerciseQuery, ignoreCase = true) ||
                    it.equipment.contains(exerciseQuery, ignoreCase = true) }
                val matches = JSONArray(exercises.map { exerciseJson(it, includeInstructions = exerciseQuery.isNotBlank()) })
                if (exerciseOnly) JSONObject().put("exerciseMatches", matches).toString()
                else JSONObject().put("plans", plansJson(plans, snapshot.exercises))
                    .put("activeWorkout", snapshot.activeWorkout?.let(::workoutJson) ?: JSONObject.NULL)
                    .put("unfinishedWorkouts", JSONArray(snapshot.inactiveWorkouts.filter { date.isBlank() || it.calendarDate == date }.map(::workoutJson)))
                    .put("workouts", if (includeWorkouts) JSONArray(snapshot.workouts.sortedByDescending { it.startedAt }
                        .map(::workoutJson)) else JSONArray())
                    .put("exerciseMatches", matches)
                    .toString()
            }
            "manage_training_plan", PLAN_BATCH_TOOL -> executeChanges(call, ::applyPlanChange)
            EXERCISE_CHANGE_TOOL, EXERCISE_BATCH_TOOL -> executeChanges(call, ::applyExerciseChange)
            MEMORY_CHANGE_TOOL -> executeMemoryChanges(call)
            "search_coach_memory" -> {
                val snapshot = repository.snapshots.first()
                val query = call.arguments.optString("query")
                val notes = CoachContextBuilder.rankedMemory(snapshot.memory, query, matchesOnly = true)
                val offset = call.arguments.optInt("offset").coerceIn(0, notes.size)
                val page = notes.drop(offset).take(8)
                JSONObject().put("total", notes.size).put("results", JSONArray(page.map { note ->
                    JSONObject().put("key", note.key.ifBlank { note.id }).put("kind", note.kind).put("content", note.content)
                })).toString()
            }
            "search_previous_conversations" -> JSONObject().put("results", JSONArray(
                repository.searchMessages(call.arguments.getString("query"), call.arguments.optInt("limit", 8)),
            )).toString()
            else -> error("未注册的助手工具：${call.name}")
    }

    private data class AppliedChange(val snapshot: StoreSnapshot, val result: JSONObject)

    internal suspend fun executeMemoryChanges(call: ToolCall): String {
        val operations = call.arguments.getJSONArray("operations")
        repository.update { state -> applyMemoryChanges(state, operations) }
        return JSONObject().put("status", "success").put("count", operations.length()).toString()
    }

    private fun applyMemoryChanges(before: StoreSnapshot, operations: JSONArray): StoreSnapshot {
        require(operations.length() > 0) { "请提供要保存的记忆" }
        var state = before
        repeat(operations.length()) { index ->
            val operation = operations.getJSONObject(index)
            val key = operation.getString("key").trim()
            require(key.isNotBlank()) { "记忆名称不能为空" }
            val existing = state.memory.find { it.key.ifBlank { it.id }.equals(key, ignoreCase = true) }
            val kind = operation.optString("kind", existing?.kind.orEmpty()).trim()
            when (operation.getString("action")) {
                "UPSERT" -> {
                    val content = operation.getString("content").trim()
                    require(content.isNotBlank() && content.length <= 2000) { "记忆内容应为 1–2000 字" }
                    val note = MemoryNote(existing?.id ?: newId(), content, System.currentTimeMillis(), kind, existing?.key ?: key)
                    state = state.copy(memory = state.memory.filterNot { it.id == note.id } + note)
                }
                "DELETE" -> if (existing != null) state = state.copy(memory = state.memory - existing)
                else -> error("未知的记忆操作")
            }
        }
        return state
    }

    private suspend fun executeChanges(
        call: ToolCall,
        applyChange: (StoreSnapshot, JSONObject) -> AppliedChange,
    ): String {
        val batch = call.name == PLAN_BATCH_TOOL || call.name == EXERCISE_BATCH_TOOL
        val operations = if (batch) call.arguments.getJSONArray("operations") else JSONArray().put(call.arguments)
        require(operations.length() > 0) { "请提供至少一项变更" }

        val results = JSONArray()
        repository.update { before ->
            var staged = before
            for (index in 0 until operations.length()) {
                val change = try {
                    applyChange(staged, operations.getJSONObject(index))
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    if (!batch) throw e
                    throw IllegalArgumentException("批量变更第 ${index + 1} 项失败：${e.message ?: "工具执行失败"}", e)
                }
                staged = change.snapshot
                results.put(change.result)
            }
            staged
        }
        val result = if (batch) JSONObject().put("count", results.length()).put("results", results)
            else results.getJSONObject(0)
        return result.put("status", "success").toString()
    }

    private fun applyPlanChange(state: StoreSnapshot, arguments: JSONObject): AppliedChange {
        val kind = PlanChangeKind.valueOf(arguments.getString("kind"))
        val original = if (kind == PlanChangeKind.CREATE) null else {
            val id = arguments.optString("plan_id").trim()
            require(id.isNotBlank()) { "修改或删除计划需要提供计划 ID" }
            state.plans.find { it.id == id } ?: error("找不到该训练计划，请重新查询")
        }
        val plan = if (kind == PlanChangeKind.DELETE) checkNotNull(original) else {
            parsePlan(arguments, state, original).also {
                require(it.scheduledDate.isNotBlank()) { "训练计划需要明确日期" }
                require(kind != PlanChangeKind.CREATE || it.exercises.isNotEmpty()) { "创建计划至少需要一个训练动作" }
            }
        }
        val next = when (kind) {
            PlanChangeKind.CREATE, PlanChangeKind.UPDATE -> CalendarEngine.savePlan(state, plan)
            PlanChangeKind.DELETE -> CalendarEngine.deletePlan(state, plan.id)
        }
        val result = when (kind) {
            PlanChangeKind.CREATE -> "已创建「${plan.name}」训练计划。"
            PlanChangeKind.UPDATE -> "已更新「${plan.name}」训练计划。"
            PlanChangeKind.DELETE -> "已删除「${plan.name}」训练计划。"
        }
        return AppliedChange(next, JSONObject().put("result", result).put("kind", kind.name)
            .put("plan", plansJson(listOf(plan), state.exercises)))
    }

    private fun applyExerciseChange(state: StoreSnapshot, arguments: JSONObject): AppliedChange {
        val kind = ExerciseChangeKind.valueOf(arguments.getString("kind"))
        val original = if (kind == ExerciseChangeKind.CREATE) null else {
            val id = arguments.optString("exercise_id").trim()
            require(id.isNotBlank()) { "请先查询要修改或删除的动作 ID" }
            state.exercises.find { it.id == id } ?: error("找不到该动作，请重新查询动作库")
        }
        fun field(key: String, fallback: String): String = if (arguments.has(key)) {
            (arguments.opt(key) as? String ?: error("$key 必须是文本")).trim()
        } else fallback
        val exercise = if (kind == ExerciseChangeKind.DELETE) checkNotNull(original) else {
            val base = original ?: Exercise(newId(), "", "", "", "", custom = true)
            val proposed = base.copy(
                name = field("name", base.name),
                muscle = field("muscle", base.muscle),
                equipment = field("equipment", base.equipment),
                instructions = field("instructions", base.instructions),
                trackingType = TrackingType.valueOf(field("tracking_type", base.trackingType.name)),
            )
            if (kind == ExerciseChangeKind.CREATE) {
                require(proposed.muscle.isNotBlank()) { "请填写目标肌群" }
                require(proposed.equipment.isNotBlank()) { "请填写器械，无需器械时填写自重" }
            }
            require(proposed != original) { "该动作没有需要保存的变更" }
            proposed
        }
        val next = when (kind) {
            ExerciseChangeKind.CREATE -> ExerciseLibraryEngine.add(state, exercise)
            ExerciseChangeKind.UPDATE -> ExerciseLibraryEngine.update(state, exercise)
            ExerciseChangeKind.DELETE -> ExerciseLibraryEngine.delete(state, exercise.id)
        }
        val result = when (kind) {
            ExerciseChangeKind.CREATE -> "已将「${exercise.name}」加入动作库。"
            ExerciseChangeKind.UPDATE -> "已更新动作库中的「${exercise.name}」。"
            ExerciseChangeKind.DELETE -> "已从动作库删除「${exercise.name}」。"
        }
        return AppliedChange(next, JSONObject().put("result", result).put("kind", kind.name)
            .put("exercise", exerciseJson(exercise)))
    }

    suspend fun confirmChange(id: String, confirm: Boolean): String {
        var result = ""
        repository.update { state ->
            val exerciseChange = state.pendingExerciseChanges.find { it.id == id }
            if (exerciseChange != null) {
                val next = if (confirm) ExerciseLibraryEngine.applyChange(state, exerciseChange) else state
                val name = exerciseChange.exercise.name
                result = if (!confirm) "已取消「${name}」的动作库变更。" else when (exerciseChange.kind) {
                    ExerciseChangeKind.CREATE -> "已将「${name}」加入动作库。"
                    ExerciseChangeKind.UPDATE -> "已更新动作库中的「${name}」。"
                    ExerciseChangeKind.DELETE -> "已从动作库删除「${name}」。"
                }
                return@update next.copy(pendingExerciseChanges = next.pendingExerciseChanges - exerciseChange,
                    messages = next.messages + ChatMessage(role = ChatRole.ASSISTANT, content = result))
            }
            val change = state.pendingPlanChanges.find { it.id == id } ?: error("找不到待确认的变更")
            if (!confirm) {
                result = "已取消「${change.plan.name}」的计划变更。"
                state.copy(pendingPlanChanges = state.pendingPlanChanges - change,
                    messages = state.messages + ChatMessage(role = ChatRole.ASSISTANT, content = result))
            } else {
                val latest = state.plans.find { it.id == change.plan.id }
                when (change.kind) {
                    PlanChangeKind.CREATE -> {
                        require(latest == null) { "相同计划已存在，请重新确认" }
                    }
                    PlanChangeKind.UPDATE, PlanChangeKind.DELETE -> {
                        require(latest != null) { "计划已不存在，请重新查询" }
                        require(latest.updatedAt == change.expectedUpdatedAt) { "计划在预览后已更新，请重新确认最新内容" }
                    }
                }
                val next = when (change.kind) {
                    PlanChangeKind.CREATE, PlanChangeKind.UPDATE -> CalendarEngine.savePlan(state, change.plan)
                    PlanChangeKind.DELETE -> CalendarEngine.deletePlan(state, change.plan.id)
                }
                result = when (change.kind) {
                    PlanChangeKind.CREATE -> "已创建「${change.plan.name}」训练计划。"
                    PlanChangeKind.UPDATE -> "已更新「${change.plan.name}」训练计划。"
                    PlanChangeKind.DELETE -> "已删除「${change.plan.name}」训练计划。"
                }
                next.copy(pendingPlanChanges = next.pendingPlanChanges - change,
                    messages = next.messages + ChatMessage(role = ChatRole.ASSISTANT, content = result))
            }
        }
        return result
    }

    private fun parsePlan(arguments: JSONObject, snapshot: StoreSnapshot, original: TrainingPlan?): TrainingPlan {
        val items = arguments.optJSONArray("exercises")
        val exercises = if (items == null) original?.exercises.orEmpty() else (0 until items.length()).map { index ->
            val value = items.getJSONObject(index)
            val exerciseId = value.getString("exercise_id")
            require(snapshot.exercises.any { it.id == exerciseId }) { "动作不在当前动作库中" }
            val targets = value.optJSONArray("targets")?.let { rows -> List(rows.length()) { i ->
                val row = rows.getJSONObject(i)
                PlanSet(row.optDouble("weight_kg", value.optDouble("weight_kg", 0.0)), row.optInt("reps", value.getInt("reps")),
                    row.optInt("seconds", value.optInt("seconds", 30)), if (row.isNull("rpe")) null else row.getDouble("rpe"))
            } }.orEmpty()
            require(targets.isEmpty() || targets.size == value.getInt("sets")) { "逐组目标数量与组数不一致" }
            PlanExercise(exerciseId = exerciseId, sets = value.getInt("sets"), reps = value.getInt("reps"), targets = targets,
                weightKg = value.optDouble("weight_kg", 0.0), seconds = value.optInt("seconds", 30),
                restSeconds = value.optInt("rest_seconds", 90))
        }
        return TrainingPlan(id = original?.id ?: newId(), name = arguments.optString("name").ifBlank { original?.name ?: "训练计划" },
            notes = arguments.optString("notes", original?.notes ?: ""), exercises = exercises,
            scheduledDate = arguments.optString("date").ifBlank { original?.scheduledDate ?: "" },
            updatedAt = original?.updatedAt ?: System.currentTimeMillis())
    }

    private suspend fun refreshMemory(flushBeforeCompress: Boolean = false) {
        val snapshot = repository.snapshots.first()
        val start = snapshot.messages.indexOfFirst { it.id == snapshot.coachMemoryThroughMessageId } + 1
        val pending = snapshot.messages.drop(start).take(24)
        if (pending.isEmpty()) return
        val previous = snapshot.messages.take(start).takeLast(4)
        fun transcript(messages: List<ChatMessage>) = messages.joinToString("\n") { message ->
            "${message.role}: ${message.content}" + message.attachments.filter { it.sendToModel }
                .mapNotNull { it.markdownText }.joinToString("") { "\n附件：${it.take(2000)}" }
        }
        val text = transcript(pending)
        val stageHint = if (flushBeforeCompress) "【压缩前记忆冲洗】即将对早期对话做上下文摘要，请务必抢在压缩前提取其中值得长期保留的用户规则、事实与可复用经验。\n" else ""
        val result = gateway.nextTurn(CoachRequest(
            "${stageHint}整理新增对话中的全局记忆与沉淀经验。1) 用户长期规则与事实：保存未来有用且用户明确表达、发送规则文档或采纳的信息、决定及其适用条件；结合前文理解‘照这个办’等确认。2) 沉淀经验：若本轮验证了有效的问题解决路径、工具调用规律或用户认可的协作流程，可用 kind=\"experience\" 沉淀为简练经验。已保存内容无需重复，修订沿用原 key。用 manage_coach_memory 提交变更，无变更时只回复 NO_MEMORY_CHANGE。\n前文仅用于理解：\n${transcript(previous)}\n新增对话：\n$text",
            CoachContextBuilder.build(snapshot, text).copy(recentMessages = emptyList(), trainingFacts = "", conversationSummary = ""),
            memoryMaintenance = true), emptyList())
        if (result.toolCalls.isEmpty() && result.text.trim() != "NO_MEMORY_CHANGE") return
        if (result.toolCalls.any { it.name != MEMORY_CHANGE_TOOL }) return
        repository.update { current ->
            if (current.coachMemoryThroughMessageId != snapshot.coachMemoryThroughMessageId ||
                current.memory != snapshot.memory || pending.last().id !in current.messages.map { it.id }) return@update current
            result.toolCalls.fold(current) { state, call -> applyMemoryChanges(state, call.arguments.getJSONArray("operations")) }
                .copy(coachMemoryThroughMessageId = pending.last().id)
        }
    }

    internal fun needsSummaryCompaction(snapshot: StoreSnapshot): Boolean {
        val messages = snapshot.messages.sortedBy { it.createdAt }
        val unsummarized = messages.filter { it.createdAt > snapshot.summaryThrough }
        if (unsummarized.size <= 16 && unsummarized.sumOf { it.content.length } < 12000) return false
        return unsummarized.dropLast(8).isNotEmpty()
    }

    internal fun microCompactPrior(
        prior: List<JSONObject>,
        keepRecentToolMessages: Int = 2,
        maxToolChars: Int = 800,
        previewChars: Int = 350,
    ): List<JSONObject> {
        val toolIndices = prior.indices.filter { prior[it].optString("role") == "tool" }
        if (toolIndices.size <= keepRecentToolMessages) return prior
        val compactBefore = toolIndices.dropLast(keepRecentToolMessages).toSet()
        return prior.mapIndexed { index, item ->
            if (index !in compactBefore) return@mapIndexed item
            val content = item.optString("content")
            if (content.length <= maxToolChars) return@mapIndexed item
            JSONObject(item.toString()).put(
                "content",
                content.take(previewChars) + "\n...[早期工具输出已微压缩，原长 ${content.length} 字符，如需完整内容可重新调用工具]",
            )
        }
    }

    private suspend fun refreshSummary(snapshot: StoreSnapshot) {
        val messages = snapshot.messages.sortedBy { it.createdAt }
        val unsummarized = messages.filter { it.createdAt > snapshot.summaryThrough }
        if (unsummarized.size <= 16 && unsummarized.sumOf { it.content.length } < 12000) return
        val oldMessages = unsummarized.dropLast(8)
        if (oldMessages.isEmpty()) return
        val through = oldMessages.last().createdAt
        val transcript = oldMessages.joinToString("\n") { "${it.role}: ${it.content.take(2000)}" }
        val context = CoachContextBuilder.build(snapshot, transcript).copy(recentMessages = emptyList())
        val summary = gateway.nextTurn(CoachRequest(
            "更新持续对话摘要。摘要保留对话主题、未完成请求和有用背景，不负责替代本机结构化训练事实与长期记忆。不得改动现有的用户训练规则。只输出新摘要。\n已有摘要：${snapshot.conversationSummary}\n需要整理的对话：\n$transcript",
            context, toolsEnabled = false), emptyList()).text.trim()
        if (summary.isNotBlank()) repository.update { current ->
            if (current.summaryThrough == snapshot.summaryThrough)
                current.copy(conversationSummary = summary, summaryThrough = through)
            else current
        }
    }

    private fun plansJson(plans: List<TrainingPlan>, catalog: List<Exercise>) = JSONArray(plans.map { plan ->
        JSONObject().put("id", plan.id).put("name", plan.name).put("date", plan.scheduledDate).put("notes", plan.notes)
            .put("exercises", JSONArray(plan.exercises.map { item -> JSONObject().put("exerciseId", item.exerciseId)
                .put("name", catalog.find { it.id == item.exerciseId }?.name ?: "未知动作")
                .put("sets", item.sets).put("reps", item.reps).put("weightKg", item.weightKg)
                .put("seconds", item.seconds).put("restSeconds", item.restSeconds).apply {
                    if (item.targets.isNotEmpty()) put("targets", JSONArray(item.targets.map { target -> JSONObject()
                        .put("weight_kg", target.weightKg).put("reps", target.reps).put("seconds", target.seconds).put("rpe", target.rpe ?: JSONObject.NULL) }))
                } }))
    })

    private fun exerciseJson(exercise: Exercise, includeInstructions: Boolean = true) = JSONObject()
        .put("id", exercise.id).put("name", exercise.name).put("muscle", exercise.muscle)
        .put("equipment", exercise.equipment).put("trackingType", exercise.trackingType.name)
        .put("custom", exercise.custom).apply {
            if (includeInstructions) put("instructions", exercise.instructions)
        }

    private fun workoutJson(workout: WorkoutSession) = JSONObject().put("id", workout.id).put("name", workout.name)
        .put("date", workout.calendarDate).put("startedAt", workout.startedAt).put("finishedAt", workout.finishedAt ?: JSONObject.NULL)
        .put("notes", workout.notes).put("exercises", JSONArray(workout.exercises.map { exercise ->
            JSONObject().put("name", exercise.name).put("trackingType", exercise.trackingType.name)
                .put("sets", JSONArray(exercise.sets.map { set -> JSONObject().put("weightKg", set.weightKg)
                    .put("reps", set.reps).put("seconds", set.seconds).put("completed", set.completed).put("rpe", set.rpe ?: JSONObject.NULL) }))
        }))
}

private val mutationToolNames = setOf(PLAN_CHANGE_TOOL, PLAN_BATCH_TOOL, EXERCISE_CHANGE_TOOL, EXERCISE_BATCH_TOOL, MEMORY_CHANGE_TOOL)
