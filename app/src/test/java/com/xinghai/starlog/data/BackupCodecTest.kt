package com.xinghai.starlog.data

import com.xinghai.starlog.domain.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone

class BackupCodecTest {
    private fun fixture(): StoreSnapshot {
        val seed = StoreSnapshot(exercises = listOf(Exercise("builtin-squat", "深蹲", "腿部", "自重", "")))
        return seed.copy(
            exercises = seed.exercises + Exercise("custom-1", "自定动作 🌟", "核心", "弹力带", "保持呼吸。\n控制回程。",
                TrackingType.TIME, "content://local/image/1", true),
            plans = listOf(TrainingPlan(id = "dated-plan", name = "未来训练", notes = "原始目标",
                exercises = listOf(PlanExercise("plan-ex", "builtin-squat", 4, 12, 15.5, 40, 60)),
                scheduledDate = "2040-02-29", updatedAt = 1234)),
            workouts = listOf(WorkoutSession(id = "history", planId = "deleted-plan", name = "历史训练", startedAt = 100,
                finishedAt = 500, calendarDate = "2025-12-31", pausedDurationMs = 20, notes = "已完成", exercises = listOf(
                    WorkoutExercise(id = "history-ex", exerciseId = "deleted-exercise", name = "原动作名称",
                        sets = listOf(WorkoutSet("history-set", 12.5, 8, 30, true, 450))),
                ))),
            activeWorkout = WorkoutSession(id = "active", planId = "dated-plan", name = "进行中的训练", startedAt = 600,
                calendarDate = "2040-02-29", pausedAt = 800, pausedDurationMs = 50, restEndsAt = 900, notes = "继续", exercises = listOf(
                    WorkoutExercise("active-ex", "custom-1", "自定动作 🌟", TrackingType.TIME, 45,
                        listOf(WorkoutSet("active-set", 0.0, 0, 45, false, null), WorkoutSet("active-set-2", 0.0, 0, 20, true, 750))),
                )),
            settings = UserSettings(45, false, false),
            memory = listOf(MemoryNote("memory-1", "周末更方便训练", 300)),
            messages = listOf(ChatMessage("chat-1", ChatRole.USER, "今天练什么？", 400),
                ChatMessage("chat-2", ChatRole.ASSISTANT, "可先查看计划。", 401)),
        )
    }

    @Test fun roundTripPreservesEveryFieldAndOrdering() {
        val action = Exercise("new-exercise", "绳索面拉", "肩部", "绳索", "手肘向外", custom = true)
        val original = fixture().copy(coachMemoryThroughMessageId = "chat-2", pendingExerciseChanges = listOf(PendingExerciseChange(
            kind = ExerciseChangeKind.CREATE, exercise = action)))
        val encoded = BackupCodec.encode(original)
        assertEquals(original, BackupCodec.decode(encoded))
        assertEquals(encoded, BackupCodec.encode(BackupCodec.decode(encoded)))
    }

    @Test fun chatAttachmentsAreBackedUpAndOlderMessagesRemainReadable() {
        val attachment = ChatAttachment("计划.md", "text/markdown", markdownText = "周一练胸")
        val localOnlyImage = ChatAttachment("动作姿势.jpg", "image/jpeg", imageBase64 = "aGVsbG8=",
            serviceName = "DeepSeek 不支持图片，本条消息没有发送图片。", sendToModel = false)
        val original = fixture().copy(messages = listOf(ChatMessage("attachment-message", ChatRole.USER,
            "看一下这个计划", 500, listOf(attachment, localOnlyImage))))
        assertEquals(original, BackupCodec.decode(BackupCodec.encode(original)))
        val root = Json.parseToJsonElement(BackupCodec.encode(original)).jsonObject
        val data = root.getValue("data").jsonObject
        val messages = JsonArray(data.getValue("messages").jsonArray.map { JsonObject(it.jsonObject - "attachments") })
        val oldMessage = JsonObject(root + ("data" to JsonObject(data + ("messages" to messages)))).toString()
        assertTrue(BackupCodec.decode(oldMessage).messages.single().attachments.isEmpty())
    }

    @Test fun independentRestPauseRoundTripsAndLegacyV2DefaultsToNull() {
        val original = fixture()
        val paused = original.copy(activeWorkout = original.activeWorkout!!.copy(restPausedAt = 775))
        assertEquals(paused, BackupCodec.decode(BackupCodec.encode(paused)))
        val root = Json.parseToJsonElement(BackupCodec.encode(original)).jsonObject
        val data = root.getValue("data").jsonObject
        fun stripV3AndV4(workoutElement: JsonElement): JsonObject {
            val obj = workoutElement.jsonObject
            val exercises = JsonArray(obj.getValue("exercises").jsonArray.map { ex ->
                val exObj = ex.jsonObject
                val sets = JsonArray(exObj.getValue("sets").jsonArray.map { JsonObject(it.jsonObject - "rpe") })
                JsonObject((exObj - "weightUnit") + ("sets" to sets))
            })
            return JsonObject((obj - "restPausedAt" - "hasStarted") + ("exercises" to exercises))
        }
        val legacyData = JsonObject((data - "coachMemoryThroughMessageId" - "coachMemory" - "conversationSummary" - "summaryThrough" - "pendingPlanChanges" - "pendingExerciseChanges") + mapOf(
            "memory" to JsonArray(data.getValue("memory").jsonArray.map { JsonObject(it.jsonObject - "kind" - "key") }),
            "activeWorkout" to stripV3AndV4(data.getValue("activeWorkout")),
            "workouts" to JsonArray(data.getValue("workouts").jsonArray.map(::stripV3AndV4)),
        ))
        val legacy = JsonObject(root + mapOf("version" to JsonPrimitive(2), "data" to JsonObject(legacyData - "coachMemory" - "conversationSummary" - "summaryThrough" - "pendingPlanChanges" - "pendingExerciseChanges"))).toString()
        assertEquals(original, BackupCodec.decode(legacy))
        assertEquals(original, BackupCodec.decode(BackupCodec.encode(BackupCodec.decode(legacy))))
    }

    @Test fun everyFinishEntryPointClearsIndependentPauseAndProducesRoundTrippableHistory() {
        val original = fixture()
        for (pausedAt in listOf<Long?>(null, 800L)) {
            val active = original.activeWorkout!!.copy(pausedAt = pausedAt, restPausedAt = 775)
            val directlyFinished = WorkoutEngine.finish(active, 1_000)
            assertNull(directlyFinished.restPausedAt)
            assertNull(directlyFinished.restEndsAt)
            val direct = original.copy(activeWorkout = null, workouts = original.workouts + directlyFinished)
            assertEquals(direct, BackupCodec.decode(BackupCodec.encode(direct)))
            val throughCalendar = CalendarEngine.finish(original.copy(activeWorkout = active), 1_000)
            assertEquals(direct, throughCalendar)
            assertEquals(throughCalendar, BackupCodec.decode(BackupCodec.encode(throughCalendar)))
        }
    }

    @Test fun invalidRestPauseIsRejectedBeforeImport() {
        val original = fixture()
        for (paused in listOf(-1L, 599L)) {
            rejected { BackupCodec.encode(original.copy(activeWorkout = original.activeWorkout!!.copy(restPausedAt = paused))) }
        }
        rejected { BackupCodec.encode(original.copy(activeWorkout = original.activeWorkout!!.copy(restEndsAt = null, restPausedAt = 775))) }
        rejected { BackupCodec.encode(original.copy(workouts = original.workouts.map { it.copy(restEndsAt = 900, restPausedAt = 200) })) }
        val encoded = BackupCodec.encode(original)
        rejected { BackupCodec.decode(encoded.replace("\"restPausedAt\":null", "\"restPausedAt\":\"775\"")) }
        rejected { BackupCodec.decode(encoded.replace(",\"restPausedAt\":null", "")) }
    }

    @Test fun emptyStoreRoundTripsWithoutAddingSeeds() {
        assertEquals(StoreSnapshot(), BackupCodec.decode(BackupCodec.encode(StoreSnapshot())))
    }

    @Test fun seedsAreStableAndOptional() {
        val first = StarterData.snapshot()
        assertEquals(first, StarterData.snapshot())
        assertTrue(first.exercises.isEmpty())
        assertTrue(first.plans.isEmpty())
        BackupCodec.validate(first)
    }

    @Test fun rejectsFutureVersionAndWrongFormat() {
        val encoded = BackupCodec.encode(fixture())
        rejected { BackupCodec.decode(encoded.replace("\"version\":11", "\"version\":12")) }
        assertEquals(fixture(), BackupCodec.decode(encoded.replace("\"format\":\"superlog\"", "\"format\":\"starlog\"")))
        rejected { BackupCodec.decode(encoded.replace("\"format\":\"superlog\"", "\"format\":\"other\"")) }
    }

    @Test fun rejectsMissingAndUnknownFields() {
        rejected { BackupCodec.decode(editData { it - "settings" }) }
        rejected { BackupCodec.decode(editData { it + ("setting" to JsonObject(emptyMap())) }) }
    }

    @Test fun rejectsDuplicateKeysIncludingEscapedKeys() {
        val encoded = BackupCodec.encode(fixture())
        rejected { BackupCodec.decode(encoded.replace("\"version\":11", "\"version\":11,\"version\":11")) }
        rejected { BackupCodec.decode(encoded.replace("\"version\":11", "\"version\":11,\"\\u0076ersion\":11")) }
    }

    @Test fun rejectsTruncationTrailingContentAndNonObjects() {
        val encoded = BackupCodec.encode(fixture())
        listOf(encoded.dropLast(1), "$encoded{}", "[]", "null", "", "{bad}").forEach {
            rejected { BackupCodec.decode(it) }
        }
    }

    @Test fun rejectsWrongPrimitiveTypesAndUnknownEnums() {
        val encoded = BackupCodec.encode(fixture())
        listOf(
            encoded.replace("\"restSound\":false", "\"restSound\":\"false\""),
            encoded.replace("\"defaultRestSeconds\":45", "\"defaultRestSeconds\":45.5"),
            encoded.replace("\"defaultRestSeconds\":45", "\"defaultRestSeconds\":\"45\""),
            encoded.replace("\"defaultRestSeconds\":45", "\"defaultRestSeconds\":2147483648"),
            encoded.replace("\"trackingType\":\"TIME\"", "\"trackingType\":\"DISTANCE\""),
            encoded.replace("\"role\":\"USER\"", "\"role\":\"SYSTEM\""),
            encoded.replace("\"name\":\"历史训练\"", "\"name\":null"),
            encoded.replace("\"weightKg\":12.5", "\"weightKg\":1e999"),
        ).forEach { rejected { BackupCodec.decode(it) } }
    }

    @Test fun rejectsDuplicateEntityIdsAcrossParents() {
        val s = fixture()
        rejected { BackupCodec.validate(s.copy(exercises = s.exercises + s.exercises.first())) }
        rejected { BackupCodec.validate(s.copy(plans = s.plans + s.plans.first().copy(id = "another-plan"))) }
        rejected { BackupCodec.validate(s.copy(activeWorkout = s.workouts.first().copy(finishedAt = null))) }
        rejected { BackupCodec.validate(s.copy(activeWorkout = s.activeWorkout!!.copy(exercises = s.workouts.first().exercises))) }
        val active = s.activeWorkout!!
        val duplicateSet = active.exercises.first().copy(id = "other-ex", sets = active.exercises.first().sets)
        rejected { BackupCodec.validate(s.copy(activeWorkout = active.copy(exercises = active.exercises + duplicateSet))) }
        rejected { BackupCodec.validate(s.copy(memory = s.memory + s.memory.first())) }
        rejected { BackupCodec.validate(s.copy(messages = s.messages + s.messages.first())) }
    }

    @Test fun rejectsDanglingPlanReferencesButAllowsHistoricalReferences() {
        val s = fixture()
        BackupCodec.validate(s) // History deliberately references deleted templates and catalog items.
        rejected { BackupCodec.validate(s.copy(exercises = emptyList())) }
    }

    @Test fun datesMustBeCanonicalRealIsoDatesAndMayBeInTheFuture() {
        val s = fixture()
        listOf("", "2026-2-01", "2026-02-1", "2025-02-29", "2026-04-31", "2026-13-01",
            " 2026-01-01", "2026-01-01 ", "2026-01-01T00:00:00", "+02026-01-01").forEach { invalid ->
            rejected { BackupCodec.validate(s.copy(plans = listOf(s.plans.first().copy(scheduledDate = invalid)))) }
            rejected { BackupCodec.validate(s.copy(activeWorkout = s.activeWorkout!!.copy(calendarDate = invalid))) }
            rejected { BackupCodec.decode(BackupCodec.encode(s).replace("2040-02-29", invalid)) }
        }
        assertEquals(s, BackupCodec.decode(BackupCodec.encode(s)))
    }

    @Test fun currentVersionRequiresDatesAndRejectsWeekdays() {
        val encoded = BackupCodec.encode(fixture())
        assertTrue(encoded.contains("\"version\":11"))
        assertFalse(encoded.contains("weekdays"))
        rejected { BackupCodec.decode(encoded.replace(",\"scheduledDate\":\"2040-02-29\"", "")) }
        rejected { BackupCodec.decode(encoded.replace(",\"calendarDate\":\"2040-02-29\"", "")) }
        rejected { BackupCodec.decode(encoded.replace("\"scheduledDate\":\"2040-02-29\"", "\"weekdays\":[1]")) }
    }

    @Test fun oneDatedPlanCannotHaveBothActiveAndCompletedOrTwoCompletedWorkouts() {
        val s = fixture()
        val history = s.workouts.single().copy(planId = "dated-plan")
        rejected { BackupCodec.validate(s.copy(workouts = listOf(history))) }
        val second = history.copy(id = "second-history", exercises = emptyList())
        rejected { BackupCodec.validate(s.copy(activeWorkout = null, workouts = listOf(history, second))) }
        // Dangling plan references are still legal, but cannot be linked more than once either.
        BackupCodec.validate(s.copy(activeWorkout = null, workouts = listOf(history.copy(planId = "deleted"))))
        val invalid = BackupCodec.encode(s).replace("deleted-plan", "dated-plan")
        rejected { BackupCodec.decode(invalid) }
    }

    @Test fun linkedWorkoutDateMustMatchItsExistingPlanForActiveAndCompletedEntries() {
        val s = fixture()
        val mismatch = s.activeWorkout!!.copy(calendarDate = "2040-03-01")
        rejected { BackupCodec.validate(s.copy(activeWorkout = mismatch)) }
        rejected { BackupCodec.validate(s.copy(activeWorkout = null,
            workouts = listOf(mismatch.copy(finishedAt = 1000)))) }
        val encoded = BackupCodec.encode(s)
        rejected { BackupCodec.decode(encoded.replace("\"calendarDate\":\"2040-02-29\"", "\"calendarDate\":\"2040-03-01\"")) }
        // With the target deleted there is no target date to compare against.
        BackupCodec.validate(s.copy(plans = emptyList(), activeWorkout = mismatch))
    }

    @Test fun versionOneMigratesRepeatedHistoryAndActiveLinksWithoutChangingTargetsOrTimers() {
        withTimeZone("America/Los_Angeles") {
            val start = Instant.parse("2026-11-28T01:30:00Z").toEpochMilli()
            val s = fixture()
            val plan = s.plans.single().copy(updatedAt = start)
            val first = s.workouts.single().copy(startedAt = start, finishedAt = start + 1000)
            val second = first.copy(id = "second-history", planId = "other-deleted-plan", startedAt = start + 86_400_000,
                finishedAt = start + 86_401_000, exercises = emptyList())
            val original = s.copy(plans = listOf(plan), workouts = listOf(first, second),
                activeWorkout = s.activeWorkout!!.copy(startedAt = start, pausedAt = start + 2000, restEndsAt = start + 3000))
            // A real v1 document can contain repeated template links, so inject these after v2 encoding.
            val legacy = legacyDocument(original).replace("\"planId\":\"deleted-plan\"", "\"planId\":\"dated-plan\"")
            val migrated = BackupCodec.decode(legacy.replace("other-deleted-plan", "dated-plan"))
            assertEquals(listOf("2026-11-27", "2026-11-28"), migrated.workouts.map { it.calendarDate })
            assertEquals("2026-11-27", migrated.activeWorkout!!.calendarDate)
            assertEquals(listOf(plan.copy(scheduledDate = "2026-11-27")), migrated.plans)
            assertEquals(original.workouts.map { it.copy(planId = null,
                calendarDate = Instant.ofEpochMilli(it.startedAt).atZone(ZoneId.systemDefault()).toLocalDate().toString()) }, migrated.workouts)
            assertEquals(original.activeWorkout!!.copy(planId = null, calendarDate = "2026-11-27"), migrated.activeWorkout)
            assertEquals(original.exercises, migrated.exercises)
            assertEquals(original.settings, migrated.settings)
            assertEquals(original.memory, migrated.memory)
            assertEquals(original.messages, migrated.messages)
            assertEquals(migrated, BackupCodec.decode(BackupCodec.encode(migrated)))
        }
    }

    @Test fun versionOneRemovesUntouchedExamplesAfterUnlinkingIncludingActiveButKeepsEditedExamples() {
        val s = fixture()
        val untouched = TrainingPlan(id = "starter-bodyweight-v1", name = "旧示例", scheduledDate = "2040-02-29", updatedAt = 0)
        val untouchedOther = untouched.copy(id = "starter-dumbbell-v1")
        val original = s.copy(plans = s.plans + untouched + untouchedOther,
            workouts = listOf(s.workouts.single().copy(planId = untouched.id)),
            activeWorkout = s.activeWorkout!!.copy(planId = untouchedOther.id))
        val migrated = BackupCodec.decode(legacyDocument(original))
        assertEquals(listOf("dated-plan"), migrated.plans.map { it.id })
        assertTrue(migrated.workouts.all { it.planId == null })
        assertNull(migrated.activeWorkout!!.planId)
        val edited = BackupCodec.decode(legacyDocument(original.copy(plans = original.plans.map {
            if (it.id == untouched.id) it.copy(updatedAt = 100) else it
        })))
        assertEquals(listOf("dated-plan", untouched.id), edited.plans.map { it.id })
    }

    @Test fun versionOneStillValidatesLegacyFieldsBeforeDiscardingThem() {
        val original = fixture()
        val legacy = legacyDocument(original)
        listOf("[1,1]", "[0,8]", "[\"1\"]", "[1.5]").forEach { weekdays ->
            rejected { BackupCodec.decode(legacy.replace("\"weekdays\":[1,3,7]", "\"weekdays\":$weekdays")) }
        }
        rejected { BackupCodec.decode(legacy.replace("\"planId\":\"dated-plan\"", "\"planId\":\"\"")) }
        val starter = original.plans.single().copy(id = "starter-bodyweight-v1", updatedAt = 0)
        val starterBackup = legacyDocument(original.copy(plans = listOf(starter)))
        rejected { BackupCodec.decode(starterBackup.replace("\"name\":\"未来训练\"", "\"name\":\"\"")) }
    }

    /** Convert a valid v2 fixture to the exact v1 wire shape, without using migration code. */
    private fun legacyDocument(snapshot: StoreSnapshot): String {
        val root = Json.parseToJsonElement(BackupCodec.encode(snapshot.copy(
            workouts = snapshot.workouts.map { it.copy(planId = null) },
            activeWorkout = snapshot.activeWorkout?.copy(planId = null),
        ))).jsonObject
        val data = root.getValue("data").jsonObject - "coachMemoryThroughMessageId" - "coachMemory" - "conversationSummary" - "summaryThrough" - "pendingPlanChanges" - "pendingExerciseChanges"
        val links = (snapshot.workouts + listOfNotNull(snapshot.activeWorkout)).associate { it.id to it.planId }
        fun workout(element: JsonElement): JsonElement = if (element == JsonNull) JsonNull else {
            val obj = element.jsonObject
            val exercises = JsonArray(obj.getValue("exercises").jsonArray.map { ex ->
                val exObj = ex.jsonObject
                val sets = JsonArray(exObj.getValue("sets").jsonArray.map { JsonObject(it.jsonObject - "rpe") })
                JsonObject((exObj - "weightUnit") + ("sets" to sets))
            })
            JsonObject((obj - "calendarDate" - "restPausedAt" - "hasStarted") + mapOf(
                "planId" to JsonPrimitive(links[obj.getValue("id").jsonPrimitive.content]),
                "exercises" to exercises,
            ))
        }
        val legacy = JsonObject((data - "coachMemory" - "conversationSummary" - "summaryThrough" - "pendingPlanChanges" - "pendingExerciseChanges") + mapOf(
            "memory" to JsonArray(data.getValue("memory").jsonArray.map { JsonObject(it.jsonObject - "kind" - "key") }),
            "plans" to JsonArray(data.getValue("plans").jsonArray.map {
                JsonObject((it.jsonObject - "scheduledDate") + ("weekdays" to JsonArray(listOf(1, 3, 7).map(::JsonPrimitive))))
            }),
            "workouts" to JsonArray(data.getValue("workouts").jsonArray.map(::workout)),
            "activeWorkout" to workout(data.getValue("activeWorkout")),
        ))
        return JsonObject(root + mapOf("version" to JsonPrimitive(1), "data" to legacy)).toString()
    }

    private fun withTimeZone(id: String, block: () -> Unit) {
        val original = TimeZone.getDefault()
        try { TimeZone.setDefault(TimeZone.getTimeZone(id)); block() }
        finally { TimeZone.setDefault(original) }
    }

    @Test fun historicalWorkoutsRequireFinishedAt() {
        val s = fixture()
        rejected { BackupCodec.validate(s.copy(workouts = listOf(s.workouts.first().copy(finishedAt = null)))) }
        val encoded = BackupCodec.encode(s)
        rejected { BackupCodec.decode(encoded.replace("\"finishedAt\":500", "\"finishedAt\":null")) }
    }

    @Test fun rejectsNegativeValuesNonFiniteWeightsAndInvalidTimestamps() {
        val s = fixture()
        val plan = s.plans.first()
        val entry = plan.exercises.first()
        listOf(entry.copy(weightKg = Double.NaN), entry.copy(weightKg = Double.POSITIVE_INFINITY),
            entry.copy(weightKg = -1.0), entry.copy(sets = -1), entry.copy(reps = -1), entry.copy(seconds = -1),
            entry.copy(restSeconds = -1)).forEach { invalid ->
            rejected { BackupCodec.validate(s.copy(plans = listOf(plan.copy(exercises = listOf(invalid))))) }
        }
        rejected { BackupCodec.validate(s.copy(settings = UserSettings(-1))) }
        rejected { BackupCodec.validate(s.copy(activeWorkout = s.activeWorkout!!.copy(finishedAt = 1000))) }
        rejected { BackupCodec.validate(s.copy(workouts = listOf(s.workouts.first().copy(finishedAt = 99)))) }
        rejected { BackupCodec.validate(s.copy(memory = listOf(s.memory.first().copy(updatedAt = -1)))) }
    }

    @Test fun exerciseWithNoRemainingSetsReopensWithoutInventingASet() {
        val s = fixture()
        val p = s.plans.first().copy(exercises = listOf(s.plans.first().exercises.first().copy(sets = 0)))
        val state = StoreSnapshot(exercises = s.exercises, plans = listOf(p))
        val draft = CalendarEngine.start(BackupCodec.decode(BackupCodec.encode(state)), p.id)
        assertTrue(draft.activeWorkout!!.exercises.single().sets.isEmpty())
        val saved = CalendarEngine.saveAndReturn(draft, draft.activeWorkout!!)
        assertEquals(0, saved.plans.single().exercises.single().sets)
    }

    @Test fun rejectsExcessiveInputAndNestingBeforeParsing() {
        rejected { BackupCodec.decode(" ".repeat(BackupCodec.MAX_DOCUMENT_CHARS + 1)) }
        rejected { BackupCodec.decode("[".repeat(33) + "0" + "]".repeat(33)) }
    }

    @Test fun escapedBracesQuotesAndCommasInContentAreNotStructure() {
        val s = fixture().copy(memory = listOf(MemoryNote("escape", "{\"version\":1}, [\\] 😀\n\t", 0)))
        assertEquals(s, BackupCodec.decode(BackupCodec.encode(s)))
    }

    private fun editData(edit: (JsonObject) -> Map<String, JsonElement>): String {
        val root = Json.parseToJsonElement(BackupCodec.encode(fixture())).jsonObject
        return JsonObject(root + ("data" to JsonObject(edit(root.getValue("data").jsonObject)))).toString()
    }

    private fun rejected(block: () -> Unit) {
        try { block(); fail("Invalid backup was accepted") }
        catch (_: BackupValidationException) { /* expected */ }
    }
}
