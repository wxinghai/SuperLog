package com.xinghai.starlog.data

import com.xinghai.starlog.domain.*
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.DateTimeException
import java.time.ZoneId

/** A rejected backup never changes the database. Safe to display [message] to the user. */
class BackupValidationException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

/** Version 10 stores typed assistant memories and indexed chat history. */
internal object BackupCodec {
    const val VERSION = 11
    const val MAX_DOCUMENT_CHARS = 64 * 1024 * 1024
    private val json = Json { isLenient = false; allowSpecialFloatingPointValues = false }

    fun encode(snapshot: StoreSnapshot): String {
        validate(snapshot)
        val result = obj("format" to "superlog", "version" to VERSION, "data" to snapshot).toString()
        requireValid(result.length <= MAX_DOCUMENT_CHARS, "备份超过 64 Mi 字符限制")
        return result
    }

    fun decode(document: String): StoreSnapshot = decodeDocument(document).first

    /** Decodes the journal and returns its optional model block from the same parse. */
    fun decodeDocument(document: String): Pair<StoreSnapshot, JsonObject?> {
        try {
            requireValid(document.length <= MAX_DOCUMENT_CHARS, "备份超过 64 Mi 字符限制")
            val element = parseDocument(document, "备份")
            val fields = if (element is JsonObject && "model" in element) arrayOf("format", "version", "data", "model") else arrayOf("format", "version", "data")
            val root = Node(element, "backup", *fields)
            requireValid(root.string("format") in setOf("superlog", "starlog"), "无法识别训练日志备份")
            val version = root.int("version")
            requireValid(version in 1..VERSION, "不支持此备份版本")
            val snapshot = readSnapshot(root.value("data"), version)
            validateSnapshot(snapshot, checkPlanLinks = version >= 2)
            val validated = (if (version == 1) LegacyV1Migration.unlinkLegacyPlans(snapshot) else snapshot).also(::validate)
            return validated to ((element as? JsonObject)?.get("model") as? JsonObject)
        } catch (error: BackupValidationException) {
            throw error
        } catch (error: IllegalArgumentException) {
            throw BackupValidationException("备份格式无效：${error.message?.take(180)}", error)
        }
    }

    fun validate(s: StoreSnapshot) = validateSnapshot(s, checkPlanLinks = true)

    private fun validateSnapshot(s: StoreSnapshot, checkPlanLinks: Boolean) {
        unique(s.exercises.map { it.id }, "动作")
        unique(s.plans.map { it.id }, "计划")
        unique(s.plans.flatMap { it.exercises }.map { it.id }, "计划动作")
        val sessions = s.workouts + s.inactiveWorkouts + listOfNotNull(s.activeWorkout)
        requireValid(s.inactiveWorkouts.all { it.finishedAt == null && (!it.hasStarted || it.pausedAt != null) }, "未打开的训练必须处于待训练或暂停状态")
        unique(sessions.map { it.id }, "训练")
        if (checkPlanLinks) {
            val linkedPlans = sessions.mapNotNull { it.planId }
            requireValid(linkedPlans.size == linkedPlans.toSet().size, "一个日期计划只能关联一次训练")
        }
        unique(sessions.flatMap { it.exercises }.map { it.id }, "训练动作")
        unique(sessions.flatMap { it.exercises }.flatMap { it.sets }.map { it.id }, "训练组")
        unique(s.memory.map { it.id }, "记忆")
        unique(s.messages.map { it.id }, "消息")
        unique(s.pendingPlanChanges.map { it.id } + s.pendingExerciseChanges.map { it.id }, "待确认操作")
        val exerciseIds = s.exercises.map { it.id }.toSet()
        val plansById = s.plans.associateBy { it.id }
        s.exercises.forEach(::validateExercise)
        s.plans.forEach { plan ->
            text(plan.name, "计划名称", required = true); text(plan.notes, "计划备注")
            time(plan.updatedAt, "计划更新时间")
            date(plan.scheduledDate, "计划日期")
            plan.exercises.forEach {
                requireValid(it.exerciseId in exerciseIds, "计划引用了不存在的动作：${it.exerciseId}")
                requireValid(it.sets in 0..10_000, "计划组数须在 0 至 10000 之间")
                measures(it.weightKg, it.reps, it.seconds); rest(it.restSeconds)
                requireValid(it.targets.isEmpty() || it.targets.size == it.sets, "计划组数与逐组目标不一致")
                it.targets.forEach { target ->
                    measures(target.weightKg, target.reps, target.seconds)
                    target.rpe?.let { rpe -> requireValid(rpe in 0.0..10.0, "RPE 须在 0 至 10 之间") }
                }
            }
        }
        requireValid(s.activeWorkout?.finishedAt == null, "进行中的训练不能有结束时间")
        requireValid(s.workouts.all { it.finishedAt != null }, "历史训练必须有结束时间")
        sessions.forEach { session ->
            text(session.name, "训练名称", required = true); text(session.notes, "训练备注")
            session.planId?.let { id(it, "训练计划 ID") }
            date(session.calendarDate, "训练日期")
            if (checkPlanLinks) {
                plansById[session.planId]?.let { plan ->
                    requireValid(!session.hasStarted || session.calendarDate == plan.scheduledDate, "训练日期必须与关联计划日期一致")
                }
            }
            time(session.startedAt, "训练开始时间"); time(session.pausedDurationMs, "累计暂停时间")
            session.finishedAt?.let {
                time(it, "训练结束时间")
                requireValid(it >= session.startedAt, "训练结束时间早于开始时间")
            }
            session.pausedAt?.let {
                time(it, "暂停时间"); requireValid(it >= session.startedAt, "暂停时间早于开始时间")
            }
            session.restEndsAt?.let { time(it, "休息结束时间") }
            session.restPausedAt?.let {
                time(it, "休息暂停时间")
                requireValid(it >= session.startedAt, "休息暂停时间早于开始时间")
                requireValid(session.restEndsAt != null && session.finishedAt == null, "休息暂停必须属于进行中的休息")
            }
            // Historical names and tracking types are snapshots. Deleted catalog items and plans
            // intentionally remain valid references here so deleting a plan preserves history.
            session.exercises.forEach { exercise ->
                id(exercise.exerciseId, "训练动作引用"); text(exercise.name, "训练动作名称", required = true)
                rest(exercise.restSeconds)
                exercise.sets.forEach {
                    measures(it.weightKg, it.reps, it.seconds)
                    it.rpe?.let { rpe -> requireValid(rpe.isFinite() && rpe in 0.0..10.0, "RPE 须在 0 至 10 之间") }
                    it.completedAt?.let { timestamp -> time(timestamp, "组完成时间") }
                }
            }
        }
        rest(s.settings.defaultRestSeconds)
        s.memory.forEach {
            text(it.content, "记忆内容")
            time(it.updatedAt, "记忆更新时间")
            text(it.key, "记忆键")
        }
        s.messages.forEach { message ->
            text(message.content, "消息内容")
            time(message.createdAt, "消息时间")
            requireValid(message.attachments.size <= 4, "每条消息最多保存 4 个附件")
            message.attachments.forEach { attachment ->
                text(attachment.name, "附件名称", required = true)
                text(attachment.mimeType, "附件类型", required = true)
                val hasMarkdown = attachment.markdownText != null
                val hasImage = attachment.imageBase64 != null
                val hasProviderNotice = attachment.serviceName != null
                requireValid((hasMarkdown.xor(hasImage)) || (hasProviderNotice && !hasImage && !hasMarkdown), "附件内容格式无效")
                if (hasMarkdown) {
                    requireValid(attachment.mimeType == "text/markdown", "Markdown 附件类型无效")
                    requireValid(attachment.markdownText!!.length <= 120_000, "文本附件超过大小限制")
                } else {
                    if (hasImage) {
                        val pdf = attachment.mimeType == "application/pdf"
                        requireValid(pdf || attachment.mimeType == "image/jpeg", "附件类型无效")
                        requireValid(attachment.imageBase64!!.length <= (if (pdf) 5_592_408 else 3_000_000), "附件超过大小限制")
                    }
                }
            }
        }
        text(s.coachMemory, "AI 长期记忆")
        text(s.conversationSummary, "对话摘要")
        time(s.summaryThrough, "摘要消息时间")
        s.pendingPlanChanges.forEach { change ->
            text(change.plan.name, "待确认计划名称", required = true)
            text(change.plan.notes, "待确认计划备注")
            date(change.plan.scheduledDate, "待确认计划日期")
            time(change.createdAt, "待确认操作时间")
            change.expectedUpdatedAt?.let { time(it, "待确认计划版本") }
            change.plan.exercises.forEach { exercise ->
                requireValid(exercise.exerciseId in exerciseIds, "待确认计划引用了不存在的动作：${exercise.exerciseId}")
                requireValid(exercise.sets in 1..10_000, "待确认计划组数无效")
                measures(exercise.weightKg, exercise.reps, exercise.seconds)
                rest(exercise.restSeconds)
            }
            change.previousPlan?.let { previous ->
                text(previous.name, "原计划名称", required = true)
                date(previous.scheduledDate, "原计划日期")
                previous.exercises.forEach { exercise ->
                    requireValid(exercise.exerciseId in exerciseIds, "原计划引用了不存在的动作")
                    measures(exercise.weightKg, exercise.reps, exercise.seconds)
                    rest(exercise.restSeconds)
                }
            }
        }
        s.pendingExerciseChanges.forEach { change ->
            id(change.exercise.id, "待确认动作 ID")
            time(change.createdAt, "待确认操作时间")
            validateExercise(change.exercise)
            val previous = change.previousExercise
            previous?.let(::validateExercise)
            when (change.kind) {
                ExerciseChangeKind.CREATE -> requireValid(previous == null && change.exercise.custom && change.exercise.imageUri == null,
                    "待新增动作格式无效")
                ExerciseChangeKind.UPDATE -> requireValid(previous != null && previous.id == change.exercise.id &&
                    previous.custom == change.exercise.custom && previous.imageUri == change.exercise.imageUri,
                    "待修改动作与原动作不匹配")
                ExerciseChangeKind.DELETE -> requireValid(previous != null && previous.custom && previous == change.exercise,
                    "待删除动作与原动作不匹配")
            }
        }
    }

    private fun validateExercise(exercise: Exercise) {
        text(exercise.name, "动作名称", required = true)
        text(exercise.muscle, "肌群")
        text(exercise.equipment, "器械")
        text(exercise.instructions, "动作说明")
        exercise.imageUri?.let { text(it, "图片地址") }
    }

    private fun date(value: String, field: String) {
        val parsed = try { LocalDate.parse(value) } catch (_: DateTimeException) {
            throw BackupValidationException("$field 必须是有效的 ISO 日期")
        }
        requireValid(parsed.toString() == value, "$field 必须是标准 ISO 日期")
    }

    private fun measures(weight: Double, reps: Int, seconds: Int) {
        requireValid(weight in storedWeightKgRange, "重量必须是有效的非负数")
        requireValid(reps in storedRepRange, "次数须在 0 至 1000000 之间")
        requireValid(seconds in storedSecondsRange, "时长超出有效范围")
    }
    private fun rest(value: Int) = requireValid(value in 0..86_400, "休息时间须在 0 至 86400 秒之间")
    private fun time(value: Long, field: String) = requireValid(value >= 0, "$field 不能为负数")
    private fun id(value: String, field: String) =
        requireValid(value.isNotBlank() && value.length <= 200 && value.none { it.isISOControl() }, "$field 无效")
    private fun text(value: String, field: String, required: Boolean = false) =
        requireValid(value.length <= 100_000 && (!required || value.isNotBlank()), "$field 为空或过长")
    private fun unique(values: List<String>, field: String) {
        requireValid(values.size <= 200_000, "$field 数量超出限制")
        values.forEach { id(it, "$field ID") }
        requireValid(values.size == values.toSet().size, "$field ID 重复")
    }
    private fun requireValid(condition: Boolean, message: String) {
        if (!condition) throw BackupValidationException(message)
    }

    // Bound nesting before invoking the parser and reject duplicate object keys (including
    // escaped equivalents). Otherwise a malformed document could silently overwrite fields.
    internal fun parseDocument(document: String, label: String): JsonElement {
        data class Container(val objectKeys: MutableSet<String>?, var expectsKey: Boolean = true)
        val stack = ArrayDeque<Container>()
        var cursor = 0
        while (cursor < document.length) {
            when (document[cursor]) {
                '{', '[' -> {
                    stack.addLast(Container(if (document[cursor] == '{') mutableSetOf() else null))
                    requireValid(stack.size <= 32, "${label}嵌套层级过深")
                }
                '}', ']' -> {
                    requireValid(stack.isNotEmpty(), "${label}括号不匹配")
                    stack.removeLast()
                }
                ',' -> stack.lastOrNull()?.expectsKey = true
                '"' -> {
                    val start = cursor++
                    while (cursor < document.length && document[cursor] != '"') {
                        if (document[cursor] == '\\') cursor++
                        cursor++
                    }
                    requireValid(cursor < document.length, "${label}字符串未结束")
                    val container = stack.lastOrNull()
                    if (container?.objectKeys != null && container.expectsKey) {
                        val key = json.parseToJsonElement(document.substring(start, cursor + 1)).jsonPrimitive.content
                        requireValid(container.objectKeys.add(key), "${label}字段重复：$key")
                        container.expectsKey = false
                    }
                }
            }
            cursor++
        }
        requireValid(stack.isEmpty(), "${label}括号不匹配")
        return json.parseToJsonElement(document)
    }

    private fun obj(vararg pairs: Pair<String, Any?>): JsonObject =
        JsonObject(pairs.associate { it.first to element(it.second) })
    private fun element(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is String -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Enum<*> -> JsonPrimitive(value.name)
        is Iterable<*> -> JsonArray(value.map(::element))
        is StoreSnapshot -> obj("exercises" to value.exercises, "plans" to value.plans,
            "workouts" to value.workouts, "activeWorkout" to value.activeWorkout,
            "settings" to value.settings, "memory" to value.memory, "messages" to value.messages,
            "coachMemory" to value.coachMemory, "conversationSummary" to value.conversationSummary,
            "summaryThrough" to value.summaryThrough, "pendingPlanChanges" to value.pendingPlanChanges,
            "pendingExerciseChanges" to value.pendingExerciseChanges,
            "coachMemoryThroughMessageId" to value.coachMemoryThroughMessageId).let { data ->
                if (value.inactiveWorkouts.isEmpty()) data else JsonObject(data + ("inactiveWorkouts" to element(value.inactiveWorkouts)))
            }
        is PendingPlanChange -> obj("id" to value.id, "kind" to value.kind,
            "plan" to value.plan, "previousPlan" to value.previousPlan, "expectedUpdatedAt" to value.expectedUpdatedAt, "createdAt" to value.createdAt)
        is PendingExerciseChange -> encodeExerciseChange(value)
        is Exercise -> obj("id" to value.id, "name" to value.name, "muscle" to value.muscle,
            "equipment" to value.equipment, "instructions" to value.instructions,
            "trackingType" to value.trackingType, "imageUri" to value.imageUri, "custom" to value.custom)
        is TrainingPlan -> obj("id" to value.id, "name" to value.name, "notes" to value.notes,
            "exercises" to value.exercises, "scheduledDate" to value.scheduledDate, "updatedAt" to value.updatedAt)
        is PlanExercise -> obj("id" to value.id, "exerciseId" to value.exerciseId, "sets" to value.sets,
            "reps" to value.reps, "weightKg" to value.weightKg, "seconds" to value.seconds,
            "restSeconds" to value.restSeconds).let { slot ->
                if (value.targets.isEmpty() && value.weightUnit == WeightUnit.KG) slot else JsonObject(slot + mapOf(
                    "targets" to element(value.targets), "weightUnit" to element(value.weightUnit)))
            }
        is PlanSet -> obj("weightKg" to value.weightKg, "reps" to value.reps, "seconds" to value.seconds, "rpe" to value.rpe)
        is WorkoutSession -> obj("id" to value.id, "planId" to value.planId, "name" to value.name,
            "startedAt" to value.startedAt, "finishedAt" to value.finishedAt, "pausedAt" to value.pausedAt,
            "pausedDurationMs" to value.pausedDurationMs, "restEndsAt" to value.restEndsAt,
            "restPausedAt" to value.restPausedAt,
            "notes" to value.notes, "exercises" to value.exercises, "calendarDate" to value.calendarDate,
            "hasStarted" to value.hasStarted)
        is WorkoutExercise -> obj("id" to value.id, "exerciseId" to value.exerciseId, "name" to value.name,
            "trackingType" to value.trackingType, "restSeconds" to value.restSeconds, "sets" to value.sets,
            "weightUnit" to value.weightUnit)
        is WorkoutSet -> obj("id" to value.id, "weightKg" to value.weightKg, "reps" to value.reps,
            "seconds" to value.seconds, "completed" to value.completed, "completedAt" to value.completedAt,
            "rpe" to value.rpe)
        is UserSettings -> obj("defaultRestSeconds" to value.defaultRestSeconds,
            "restSound" to value.restSound, "restVibration" to value.restVibration)
        is MemoryNote -> obj("id" to value.id, "content" to value.content, "updatedAt" to value.updatedAt,
            "kind" to value.kind, "key" to value.key)
        is ChatMessage -> obj("id" to value.id, "role" to value.role, "content" to value.content,
            "createdAt" to value.createdAt, "attachments" to value.attachments)
        is ChatAttachment -> obj("name" to value.name, "mimeType" to value.mimeType,
            "markdownText" to value.markdownText, "imageBase64" to value.imageBase64,
            "serviceName" to value.serviceName, "sendToModel" to value.sendToModel)
        else -> error("Unsupported backup value: ${value::class}")
    }

    private class Node(element: JsonElement, private val path: String, vararg fields: String) {
        private val fieldsMap = element as? JsonObject
            ?: throw BackupValidationException("$path 必须是对象")
        init { requireValid(fieldsMap.keys == fields.toSet(), "$path 字段缺失或包含未知字段") }
        fun value(key: String): JsonElement = fieldsMap.getValue(key)
        private fun primitive(key: String): JsonPrimitive = value(key) as? JsonPrimitive
            ?: throw BackupValidationException("$path.$key 类型错误")
        fun string(key: String): String = primitive(key).let {
            requireValid(it.isString, "$path.$key 必须是字符串"); it.content
        }
        fun nullableString(key: String): String? = if (value(key) == JsonNull) null else string(key)
        fun long(key: String): Long = primitive(key).let {
            requireValid(!it.isString, "$path.$key 必须是整数")
            it.longOrNull ?: throw BackupValidationException("$path.$key 必须是整数")
        }
        fun nullableLong(key: String): Long? = if (value(key) == JsonNull) null else long(key)
        fun int(key: String): Int = long(key).let {
            requireValid(it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong(), "$path.$key 整数溢出"); it.toInt()
        }
        fun double(key: String): Double = primitive(key).let {
            requireValid(!it.isString, "$path.$key 必须是数值")
            it.doubleOrNull ?: throw BackupValidationException("$path.$key 必须是数值")
        }
        fun nullableDouble(key: String): Double? = if (value(key) == JsonNull) null else double(key)
        fun bool(key: String): Boolean = primitive(key).let {
            requireValid(!it.isString, "$path.$key 必须是布尔值")
            it.booleanOrNull ?: throw BackupValidationException("$path.$key 必须是布尔值")
        }
        fun <T> list(key: String, read: (JsonElement) -> T): List<T> {
            val array = value(key) as? JsonArray ?: throw BackupValidationException("$path.$key 必须是数组")
            return array.map(read)
        }
    }

    private fun readSnapshot(e: JsonElement, version: Int): StoreSnapshot {
        val zone = ZoneId.systemDefault()
        val baseFields = arrayOf("exercises", "plans", "workouts", "activeWorkout", "settings", "memory", "messages")
        val assistantFields = arrayOf("coachMemory", "conversationSummary", "summaryThrough", "pendingPlanChanges")
        val fields = when {
            version >= 10 -> baseFields + assistantFields + "pendingExerciseChanges" + "coachMemoryThroughMessageId"
            version >= 6 -> baseFields + assistantFields + "pendingExerciseChanges"
            version >= 5 -> baseFields + assistantFields
            else -> baseFields
        }
        val hasInactive = version >= 11 && e is JsonObject && "inactiveWorkouts" in e
        val n = Node(e, "data", *(if (hasInactive) fields + "inactiveWorkouts" else fields))
        return StoreSnapshot(n.list("exercises", ::readExercise), n.list("plans") { readPlan(it, version, zone) },
            n.list("workouts") { readWorkout(it, version, zone) }, n.value("activeWorkout").let { if (it == JsonNull) null else readWorkout(it, version, zone) },
            readSettings(n.value("settings")), n.list("memory") { readMemory(it, version) }, n.list("messages", ::readMessage),
            coachMemory = if (version >= 5) n.string("coachMemory") else "",
            inactiveWorkouts = if (hasInactive) n.list("inactiveWorkouts") { readWorkout(it, version, zone) } else emptyList(),
            coachMemoryThroughMessageId = if (version >= 10) n.nullableString("coachMemoryThroughMessageId") else null,
            conversationSummary = if (version >= 5) n.string("conversationSummary") else "",
            summaryThrough = if (version >= 5) n.long("summaryThrough") else 0L,
            pendingPlanChanges = if (version >= 5) n.list("pendingPlanChanges", ::readPlanChange) else emptyList(),
            pendingExerciseChanges = if (version >= 6) n.list("pendingExerciseChanges", ::readExerciseChange) else emptyList())
    }
    internal fun encodeExerciseChange(value: PendingExerciseChange): JsonObject = obj(
        "id" to value.id, "kind" to value.kind, "exercise" to value.exercise,
        "previousExercise" to value.previousExercise, "createdAt" to value.createdAt,
    )

    internal fun readExerciseChange(e: JsonElement): PendingExerciseChange {
        val n = Node(e, "exerciseChange", "id", "kind", "exercise", "previousExercise", "createdAt")
        return PendingExerciseChange(n.string("id"), ExerciseChangeKind.valueOf(n.string("kind")),
            readExercise(n.value("exercise")), n.value("previousExercise").takeUnless { it == JsonNull }?.let(::readExercise),
            n.long("createdAt"))
    }

    private fun readPlanChange(e: JsonElement): PendingPlanChange {
        val fields = if ((e as? JsonObject)?.containsKey("previousPlan") == true)
            arrayOf("id", "kind", "plan", "previousPlan", "expectedUpdatedAt", "createdAt")
        else arrayOf("id", "kind", "plan", "expectedUpdatedAt", "createdAt")
        val n = Node(e, "planChange", *fields)
        val planNode = n.value("plan")
        val plan = readPlan(planNode, VERSION, ZoneId.systemDefault())
        val previousPlan = if (fields.size == 6 && n.value("previousPlan") != JsonNull)
            readPlan(n.value("previousPlan"), VERSION, ZoneId.systemDefault()) else null
        return PendingPlanChange(n.string("id"), PlanChangeKind.valueOf(n.string("kind")), plan,
            previousPlan, n.nullableLong("expectedUpdatedAt"), n.long("createdAt"))
    }
    private fun readExercise(e: JsonElement): Exercise {
        val n = Node(e, "exercise", "id", "name", "muscle", "equipment", "instructions", "trackingType", "imageUri", "custom")
        return Exercise(n.string("id"), n.string("name"), n.string("muscle"), n.string("equipment"),
            n.string("instructions"), TrackingType.valueOf(n.string("trackingType")), n.nullableString("imageUri"), n.bool("custom"))
    }
    private fun readPlan(e: JsonElement, version: Int, zone: ZoneId): TrainingPlan {
        val dateKey = if (version == 1) "weekdays" else "scheduledDate"
        val n = Node(e, "plan", "id", "name", "notes", "exercises", dateKey, "updatedAt")
        if (version == 1) {
            val weekdays = n.list("weekdays") {
                val p = it as? JsonPrimitive
                requireValid(p != null && !p.isString && p.intOrNull != null, "训练日必须是整数")
                p!!.int
            }
            requireValid(weekdays.size == weekdays.toSet().size, "训练日重复")
            requireValid(weekdays.all { it in 1..7 }, "训练日必须在 1 至 7 之间")
        }
        val updatedAt = n.long("updatedAt")
        return TrainingPlan(n.string("id"), n.string("name"), n.string("notes"),
            n.list("exercises", ::readPlanExercise),
            if (version == 1) LegacyV1Migration.localDate(updatedAt, zone) else n.string("scheduledDate"), updatedAt)
    }
    private fun readPlanExercise(e: JsonElement): PlanExercise {
        val detailed = e is JsonObject && "targets" in e
        val fields = arrayOf("id", "exerciseId", "sets", "reps", "weightKg", "seconds", "restSeconds")
        val n = Node(e, "planExercise", *(if (detailed) fields + arrayOf("targets", "weightUnit") else fields))
        return PlanExercise(n.string("id"), n.string("exerciseId"), n.int("sets"), n.int("reps"),
            n.double("weightKg"), n.int("seconds"), n.int("restSeconds"),
            if (detailed) n.list("targets", ::readTarget) else emptyList(),
            if (detailed) WeightUnit.valueOf(n.string("weightUnit")) else WeightUnit.KG)
    }
    private fun readTarget(e: JsonElement): PlanSet = Node(e, "target", "weightKg", "reps", "seconds", "rpe").let {
        PlanSet(it.double("weightKg"), it.int("reps"), it.int("seconds"), it.nullableDouble("rpe"))
    }
    internal fun encodeTargets(targets: List<PlanSet>) = element(targets).toString()
    internal fun decodeTargets(text: String) = json.parseToJsonElement(text).jsonArray.map(::readTarget)
    private fun readWorkout(e: JsonElement, version: Int, zone: ZoneId): WorkoutSession {
        val fields = arrayOf("id", "planId", "name", "startedAt", "finishedAt", "pausedAt", "pausedDurationMs", "restEndsAt", "notes", "exercises")
        val datedFields = if (version == 1) fields else fields + "calendarDate"
        val n = Node(e, "workout", *(when {
            version >= 7 -> datedFields + "restPausedAt" + "hasStarted"
            version >= 3 -> datedFields + "restPausedAt"
            else -> datedFields
        }))
        return WorkoutSession(n.string("id"), n.nullableString("planId"), n.string("name"), n.long("startedAt"),
            n.nullableLong("finishedAt"), n.nullableLong("pausedAt"), n.long("pausedDurationMs"),
            n.nullableLong("restEndsAt"), n.string("notes"), n.list("exercises") { readWorkoutExercise(it, version) },
            if (version == 1) LegacyV1Migration.localDate(n.long("startedAt"), zone) else n.string("calendarDate"),
            restPausedAt = if (version >= 3) n.nullableLong("restPausedAt") else null,
            hasStarted = if (version >= 7) n.bool("hasStarted") else true)
    }
    private fun readWorkoutExercise(e: JsonElement, version: Int): WorkoutExercise {
        val fields = arrayOf("id", "exerciseId", "name", "trackingType", "restSeconds", "sets")
        val n = Node(e, "workoutExercise", *(if (version >= 4) fields + "weightUnit" else fields))
        return WorkoutExercise(n.string("id"), n.string("exerciseId"), n.string("name"),
            TrackingType.valueOf(n.string("trackingType")), n.int("restSeconds"),
            n.list("sets") { readSet(it, version) },
            weightUnit = if (version >= 4) WeightUnit.valueOf(n.string("weightUnit")) else WeightUnit.KG)
    }
    private fun readSet(e: JsonElement, version: Int): WorkoutSet {
        val fields = arrayOf("id", "weightKg", "reps", "seconds", "completed", "completedAt")
        val n = Node(e, "set", *(if (version >= 4) fields + "rpe" else fields))
        return WorkoutSet(n.string("id"), n.double("weightKg"), n.int("reps"), n.int("seconds"),
            n.bool("completed"), n.nullableLong("completedAt"),
            rpe = if (version >= 4) n.nullableDouble("rpe") else null)
    }
    private fun readSettings(e: JsonElement): UserSettings {
        val n = Node(e, "settings", "defaultRestSeconds", "restSound", "restVibration")
        return UserSettings(n.int("defaultRestSeconds"), n.bool("restSound"), n.bool("restVibration"))
    }
    private fun readMemory(e: JsonElement, version: Int): MemoryNote {
        val fields = if (version >= 10) arrayOf("id", "content", "updatedAt", "kind", "key")
            else arrayOf("id", "content", "updatedAt")
        val n = Node(e, "memory", *fields)
        return MemoryNote(
            id = n.string("id"),
            content = n.string("content"),
            updatedAt = n.long("updatedAt"),
            kind = if (version >= 10) n.string("kind") else "",
            key = if (version >= 10) n.string("key") else "",
        )
    }
    private fun readMessage(e: JsonElement): ChatMessage {
        val fields = if ((e as? JsonObject)?.containsKey("attachments") == true)
            arrayOf("id", "role", "content", "createdAt", "attachments")
        else arrayOf("id", "role", "content", "createdAt")
        val n = Node(e, "message", *fields)
        val attachments = if (fields.size == 5) n.list("attachments", ::readAttachment) else emptyList()
        return ChatMessage(n.string("id"), ChatRole.valueOf(n.string("role")), n.string("content"), n.long("createdAt"), attachments)
    }

    private fun readAttachment(e: JsonElement): ChatAttachment {
        val fields = when {
            (e as? JsonObject)?.containsKey("sendToModel") == true -> arrayOf("name", "mimeType", "markdownText", "imageBase64", "serviceName", "sendToModel")
            (e as? JsonObject)?.containsKey("serviceName") == true -> arrayOf("name", "mimeType", "markdownText", "imageBase64", "serviceName")
            else -> arrayOf("name", "mimeType", "markdownText", "imageBase64")
        }
        val n = Node(e, "attachment", *fields)
        return ChatAttachment(n.string("name"), n.string("mimeType"), n.nullableString("markdownText"),
            n.nullableString("imageBase64"), if (fields.size >= 5) n.nullableString("serviceName") else null,
            if (fields.size == 6) n.bool("sendToModel") else true)
    }
}
