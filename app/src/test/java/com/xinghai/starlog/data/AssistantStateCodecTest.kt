package com.xinghai.starlog.data

import com.xinghai.starlog.domain.*
import org.junit.Assert.assertEquals
import org.junit.Test

class AssistantStateCodecTest {
    @Test fun pendingChangeKeepsOriginalAndProposedPlan() {
        val original = TrainingPlan(id = "plan", name = "腿部", scheduledDate = "2026-12-01",
            exercises = listOf(PlanExercise(id = "entry", exerciseId = "squat", sets = 4)))
        val proposed = original.copy(exercises = listOf(original.exercises.single().copy(sets = 3)))
        val change = PendingPlanChange(kind = PlanChangeKind.UPDATE, plan = proposed,
            previousPlan = original, expectedUpdatedAt = original.updatedAt)
        val changes = AssistantStateCodec.PendingChanges(plans = listOf(change))
        assertEquals(changes, AssistantStateCodec.decode(AssistantStateCodec.encode(changes)))
    }

    @Test fun pendingExerciseChangeRoundTripsAlongsideLegacyPlanChanges() {
        val plan = PendingPlanChange(kind = PlanChangeKind.CREATE,
            plan = TrainingPlan(name = "推举", scheduledDate = "2026-12-01"))
        val previous = Exercise("custom", "哑铃推举", "肩部", "哑铃", "旧说明", custom = true)
        val changed = previous.copy(instructions = "控制下放")
        val exercise = PendingExerciseChange(kind = ExerciseChangeKind.UPDATE,
            exercise = changed, previousExercise = previous)
        val expected = AssistantStateCodec.PendingChanges(listOf(plan), listOf(exercise))
        assertEquals(expected, AssistantStateCodec.decode(AssistantStateCodec.encode(expected)))
    }

    @Test fun oldPlanOnlyStorageRemainsReadable() {
        val plan = TrainingPlan(name = "推举", scheduledDate = "2026-12-01")
        val change = PendingPlanChange(kind = PlanChangeKind.CREATE, plan = plan)
        assertEquals(AssistantStateCodec.PendingChanges(plans = listOf(change)),
            AssistantStateCodec.decode(AssistantStateCodec.encode(AssistantStateCodec.PendingChanges(plans = listOf(change)))))
    }

    @Test fun chatAttachmentsPersistInLocalAssistantState() {
        val attachments = listOf(
            ChatAttachment("训练规则.md", "text/markdown", markdownText = "每周训练三次"),
            ChatAttachment("动作姿势.jpg", "image/jpeg", imageBase64 = "aGVsbG8=",
                serviceName = "DeepSeek 不支持图片", sendToModel = false),
        )
        assertEquals(attachments, AssistantStateCodec.decodeAttachments(AssistantStateCodec.encodeAttachments(attachments)))
    }
}
